"""Real-media, CPU-only end-to-end check of the exported Android tensor contract.

Uses an upstream public example, never a user's files. This is not an Android
benchmark and does not establish perceptual lip-sync quality.
"""
import argparse, hashlib, json, pathlib, subprocess, time
import cv2
import numpy as np
import onnxruntime as ort

FPS = 25

def command(*args):
    subprocess.run(args, check=True)

def mel_features(pcm, filters):
    padded = np.zeros(480000, np.float32)
    padded[:min(len(pcm), len(padded))] = pcm[:len(padded)]
    frames = np.lib.stride_tricks.sliding_window_view(np.pad(padded, 200, mode="reflect"), 400)[::160][:3000]
    hann = (0.5 - 0.5*np.cos(2*np.pi*np.arange(400)/400)).astype(np.float32)
    spec = np.abs(np.fft.rfft(frames * hann, axis=-1))**2
    mel = np.log10(np.maximum(1e-10, spec @ filters)).T
    return ((np.maximum(mel, mel.max()-8)+4)/4).astype(np.float32)[None]

def open_model(path):
    opt = ort.SessionOptions()
    opt.intra_op_num_threads = 4
    opt.inter_op_num_threads = 1
    opt.graph_optimization_level = ort.GraphOptimizationLevel.ORT_ENABLE_BASIC
    return ort.InferenceSession(str(path), opt, providers=["CPUExecutionProvider"])

def run(s, inputs):
    result = s.run(None, inputs)[0]
    if not np.isfinite(result).all():
        raise ValueError("Non-finite neural output")
    return result

def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--model", type=pathlib.Path, required=True)
    p.add_argument("--video", type=pathlib.Path, required=True)
    p.add_argument("--audio", type=pathlib.Path, required=True)
    p.add_argument("--output", type=pathlib.Path, required=True)
    p.add_argument("--seconds", type=int, choices=[3,5,10,15], default=3)
    a = p.parse_args()
    a.output.mkdir(parents=True, exist_ok=False)
    model = a.model
    manifest=json.loads((model/"manifest.json").read_text())
    for name, digest in manifest["files"].items():
        with (model/name).open("rb") as f:
            if hashlib.file_digest(f,"sha256").hexdigest()!=digest:
                raise ValueError("Invalid model member "+name)
    audio=a.output/"speech.f32"
    command("ffmpeg","-v","error","-i",str(a.audio),"-t",str(a.seconds),"-ac","1","-ar","16000","-f","f32le",str(audio))
    pcm=np.fromfile(audio,dtype="<f4")
    if len(pcm)<a.seconds*16000: raise ValueError("Source audio too short")
    t0=time.perf_counter()
    whisper=open_model(model/"audio.onnx")
    hidden=run(whisper,{"mel":mel_features(pcm,np.fromfile(model/"mel.bin",dtype="<f4").reshape(201,80))})
    if hidden.shape!=(1,1500,5,384): raise ValueError("Invalid Whisper contract")
    del whisper
    encode,predict,decode=[open_model(model/(n+".onnx")) for n in ("encode","predict","decode")]
    source=a.output/"source.mp4"
    command("ffmpeg","-v","error","-i",str(a.video),"-t",str(a.seconds),"-vf","fps=25","-an","-c:v","libx264","-pix_fmt","yuv420p",str(source))
    cap=cv2.VideoCapture(str(source))
    w,h=int(cap.get(3)),int(cap.get(4))
    if min(w,h)<64: raise ValueError("Invalid source dimensions")
    raw=a.output/"render.mp4"
    writer=cv2.VideoWriter(str(raw),cv2.VideoWriter_fourcc(*"mp4v"),FPS,(w,h))
    if not writer.isOpened(): raise RuntimeError("Video encoder unavailable")
    detector=cv2.CascadeClassifier(cv2.data.haarcascades+"haarcascade_frontalface_default.xml")
    yy,xx=np.mgrid[:256,:256]
    edge=np.minimum(np.minimum(xx,255-xx),255-yy)
    alpha=np.clip(np.minimum(edge/24,(yy-104)/32),0,1).astype(np.float32)[...,None]
    old=None
    metrics=[]
    try:
        for i in range(a.seconds*FPS):
            ok,frame=cap.read()
            if not ok: raise ValueError("Source video too short")
            faces=detector.detectMultiScale(cv2.cvtColor(frame,cv2.COLOR_BGR2GRAY),1.1,5,minSize=(64,64))
            if len(faces)==0: raise ValueError(f"No frontal face at frame {i}")
            x,y,bw,bh=max(faces,key=lambda r:r[2]*r[3])
            margin=round(bw*.06)
            box=np.array([max(0,x-margin),max(0,y),min(w,x+bw+margin),min(h,y+bh+round(bh*.08))])
            if old is not None and min(old[2],box[2])>max(old[0],box[0]) and min(old[3],box[3])>max(old[1],box[1]):
                box=(old+2*box)//3
            old=box
            l,t,r,b=box
            crop=cv2.resize(cv2.cvtColor(frame[t:b,l:r],cv2.COLOR_BGR2RGB),(256,256))
            img=(crop.astype(np.float32)/127.5-1).transpose(2,0,1)[None].copy()
            prompt=np.zeros((1,10,5,384),np.float32)
            for j in range(10):
                at=2*i-4+j
                if 0<=at<a.seconds*50: prompt[0,j]=hidden[0,at]
            start=time.perf_counter()
            lat=run(encode,{"image":img})
            pred=run(predict,{"latent":lat,"prompt":prompt.reshape(1,50,384)})
            rgb=run(decode,{"latent":pred})[0].transpose(1,2,0)
            if rgb.shape!=(256,256,3): raise ValueError("Invalid decoded face shape")
            generated=np.clip(rgb*255,0,255)
            blended=(alpha*generated+(1-alpha)*crop).astype(np.uint8)
            frame[t:b,l:r]=cv2.cvtColor(cv2.resize(blended,(r-l,b-t)),cv2.COLOR_RGB2BGR)
            writer.write(frame)
            metrics.append({"frame":i,"seconds":time.perf_counter()-start,
                            "lower_face_mean_abs_change":float(np.abs(generated[140:]-crop[140:].astype(np.float32)).mean())})
            if i%10==0: print("Neural frames",i+1,"/",a.seconds*FPS,flush=True)
    finally:
        cap.release()
        writer.release()
    if len(metrics)!=a.seconds*FPS or np.mean([m["lower_face_mean_abs_change"] for m in metrics])<0.1:
        raise RuntimeError("No measurable neural face change")
    final=a.output/"sync30-real-media.mp4"
    command("ffmpeg","-v","error","-i",str(raw),"-i",str(a.audio),"-t",str(a.seconds),"-c:v","libx264","-pix_fmt","yuv420p","-c:a","aac","-movflags","+faststart",str(final))
    probe=json.loads(subprocess.check_output(["ffprobe","-v","error","-show_streams","-show_format","-of","json",str(final)]))
    codecs={s["codec_name"] for s in probe["streams"]}
    if not {"h264","aac"}.issubset(codecs) or abs(float(probe["format"]["duration"])-a.seconds)>.15:
        raise ValueError("Invalid final MP4")
    report={"model":manifest["version"],"precision":manifest["precision"],"frames":len(metrics),
            "elapsed_seconds":time.perf_counter()-t0,"mean_neural_seconds":float(np.mean([m["seconds"] for m in metrics])),
            "mean_lower_face_change":float(np.mean([m["lower_face_mean_abs_change"] for m in metrics])),
            "device":"Linux CPU, not Android","limitations":"Haar face detector differs from Android ML Kit. Pixel change does not prove lip-sync accuracy.",
            "video":probe,"frame_metrics":metrics}
    (a.output/"report.json").write_text(json.dumps(report,indent=2))
    print(json.dumps({k:v for k,v in report.items() if k not in ("video","frame_metrics")}),flush=True)

if __name__=="__main__": main()

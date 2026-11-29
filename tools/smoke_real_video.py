"""Exercise actual exported MuseTalk weights on upstream demo media.
This desktop test is NOT an Android benchmark or perceptual quality certification.
No face/audio data leaves the runner; only numerical measurements are retained.
"""
import argparse, hashlib, json, pathlib, subprocess, time, zipfile
import numpy as np
import cv2
import onnxruntime as ort
from scipy.signal import resample_poly
from scipy.io import wavfile
import math

def unpack(archive, target):
    with zipfile.ZipFile(archive) as z:
        names=z.namelist()
        allowed={"manifest.json","mel.bin","audio.onnx","encode.onnx","predict.onnx","decode.onnx"}
        allowed.update({s+".data" for s in list(allowed) if s.endswith(".onnx")})
        if len(names)!=len(set(names)) or any(n not in allowed for n in names):
            raise ValueError("Unexpected archive member")
        z.extractall(target)
    m=json.loads((target/"manifest.json").read_text())
    if m["engine"]!="musetalk15": raise ValueError("Wrong engine")
    for n,h in m["files"].items():
        with (target/n).open("rb") as f: actual=hashlib.file_digest(f,"sha256").hexdigest()
        if actual!=h: raise ValueError("Integrity failure: "+n)

def mel(samples,filters):
    # Mirrors the Android implementation and Whisper's log-mel convention.
    samples=np.pad(samples[:480000],(0,max(0,480000-len(samples))))
    padded=np.pad(samples,(200,200),mode="reflect")
    window=(0.5-0.5*np.cos(2*np.pi*np.arange(400)/400)).astype(np.float32)
    frames=np.lib.stride_tricks.sliding_window_view(padded,400)[::160][:3000]
    power=np.abs(np.fft.rfft(frames*window,axis=1))**2
    log=np.log10(np.maximum(power@filters,1e-10))
    return ((np.maximum(log,log.max()-8)+4)/4).T[None].astype(np.float32)

def session(path):
    opts=ort.SessionOptions()
    opts.intra_op_num_threads=4
    opts.inter_op_num_threads=1
    opts.graph_optimization_level=ort.GraphOptimizationLevel.ORT_ENABLE_BASIC
    return ort.InferenceSession(str(path),sess_options=opts,providers=["CPUExecutionProvider"])

def infer(s,**inputs):
    out=s.run(None,inputs)[0]
    if not np.isfinite(out).all(): raise ValueError("Nonfinite network output")
    return out

def prompt(hidden,i,frames):
    out=np.zeros((1,10,5,384),np.float32)
    for j,t in enumerate(range(i*2-4,i*2+6)):
        if 0<=t<2*frames: out[:,j]=hidden[:,t]
    return out.reshape(1,50,384)

def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--pack",type=pathlib.Path,required=True)
    p.add_argument("--video",type=pathlib.Path,required=True)
    p.add_argument("--audio",type=pathlib.Path,required=True)
    p.add_argument("--out",type=pathlib.Path,required=True)
    p.add_argument("--seconds",type=int,choices=[5,10,15],default=5)
    a=p.parse_args()
    a.out.mkdir(parents=True,exist_ok=True)
    pack=a.out/"model";pack.mkdir()
    unpack(a.pack,pack)
    rate,samples=wavfile.read(a.audio)
    if samples.dtype.kind=="i": samples=samples.astype(np.float32)/max(abs(np.iinfo(samples.dtype).min),np.iinfo(samples.dtype).max)
    elif samples.dtype.kind=="u": samples=(samples.astype(np.float32)-128)/128
    else: samples=samples.astype(np.float32)
    if samples.ndim>1: samples=samples.mean(axis=1)
    gcd=math.gcd(rate,16000)
    pcm=resample_poly(samples,16000//gcd,rate//gcd).astype(np.float32)
    pcm=pcm[:a.seconds*16000]
    if len(pcm)!=a.seconds*16000: raise ValueError("Audio fixture shorter than selection")
    filters=np.fromfile(pack/"mel.bin",dtype="<f4").reshape(201,80)
    start=time.monotonic()
    enc=session(pack/"audio.onnx")
    hidden=infer(enc,mel=mel(pcm,filters))
    silent=infer(enc,mel=mel(np.zeros_like(pcm),filters))
    del enc
    encoder=session(pack/"encode.onnx")
    predict=session(pack/"predict.onnx")
    decode=session(pack/"decode.onnx")
    cap=cv2.VideoCapture(str(a.video))
    if not cap.isOpened(): raise ValueError("Cannot decode video fixture")
    detector=cv2.CascadeClassifier(cv2.data.haarcascades+"haarcascade_frontalface_default.xml")
    total=a.seconds*25
    writer=None
    old=None; diffs=[]; audio_effect=[]; count=0
    for i in range(total):
        cap.set(cv2.CAP_PROP_POS_MSEC,i*40.0)
        ok,frame=cap.read()
        if not ok: raise ValueError("Missing source frame")
        h,w=frame.shape[:2]
        if writer is None:
            writer=cv2.VideoWriter(str(a.out/"silent.mp4"),cv2.VideoWriter_fourcc(*"mp4v"),25,(w,h))
            if not writer.isOpened(): raise ValueError("Video writer unavailable")
        faces=detector.detectMultiScale(cv2.cvtColor(frame,cv2.COLOR_BGR2GRAY),1.1,4,minSize=(64,64))
        if len(faces):
            x,y,fw,fh=map(int,max(faces,key=lambda f:int(f[2])*int(f[3])))
            box=np.array([max(0,x-int(fw*.06)),max(0,y),min(w,x+fw+int(fw*.06)),min(h,y+fh+int(fh*.08))])
            old=box if old is None else ((old+2*box)//3)
        if old is None: raise ValueError("No visible face in first frame")
        x,y,x2,y2=old.tolist()
        cut=frame[y:y2,x:x2].copy()
        crop=cv2.resize(cut,(256,256))[:,:,::-1]
        image=(crop.transpose(2,0,1)[None].astype(np.float32)/127.5-1)
        latent=infer(encoder,image=image)
        pred=infer(predict,latent=latent,prompt=prompt(hidden,i,total))
        rgb=infer(decode,latent=pred)[0].transpose(1,2,0)
        if i in {0,total//2,total-1}:
            alt=infer(predict,latent=latent,prompt=prompt(silent,i,total))
            audio_effect.append(float(np.mean(np.abs(pred-alt))))
        generated=np.clip(rgb[:,:,::-1]*255,0,255).astype(np.uint8)
        xx,yy=np.meshgrid(np.arange(256),np.arange(256))
        alpha=np.clip(np.minimum(np.minimum(np.minimum(xx,255-xx),255-yy)/24,(yy-104)/32),0,1)
        alpha=cv2.resize(alpha.astype(np.float32),(x2-x,y2-y))[...,None]
        gen=cv2.resize(generated,(x2-x,y2-y))
        mixed=np.round(cut*(1-alpha)+gen*alpha).astype(np.uint8)
        diffs.append(float(np.mean(np.abs(mixed.astype(np.float32)-cut))))
        frame[y:y2,x:x2]=mixed
        writer.write(frame);count+=1
        if count%25==0: print("Actual neural frames:",count,flush=True)
    cap.release();writer.release()
    result=a.out/"result.mp4"
    subprocess.run(["ffmpeg","-v","error","-y","-i",str(a.out/"silent.mp4"),"-i",str(a.audio),"-t",str(a.seconds),"-c:v","libx264","-pix_fmt","yuv420p","-c:a","aac","-movflags","+faststart",str(result)],check=True)
    meta=json.loads(subprocess.check_output(["ffprobe","-v","error","-show_streams","-show_format","-of","json",str(result)]))
    video=next(s for s in meta["streams"] if s["codec_type"]=="video")
    sound=next(s for s in meta["streams"] if s["codec_type"]=="audio")
    if count!=total or int(video["nb_frames"])!=total or abs(float(meta["format"]["duration"])-a.seconds)>.06:
        raise ValueError("Output duration/frame count mismatch")
    if max(audio_effect)<=1e-5 or np.mean(diffs)<=0.01: raise ValueError("Neural generation did not measurably respond to audio")
    report={"platform":"Linux CPU, not Android","seconds":a.seconds,"neural_frames":count,"duration":float(meta["format"]["duration"]),"video_codec":video["codec_name"],"audio_codec":sound["codec_name"],"audio_conditioning_mean_abs_delta":audio_effect,"mean_pixel_change_in_face_crop":float(np.mean(diffs)),"elapsed_seconds":time.monotonic()-start,"quality_assessed":False}
    (a.out/"report.json").write_text(json.dumps(report,indent=2))
    print(json.dumps(report,indent=2),flush=True)
if __name__=="__main__":main()

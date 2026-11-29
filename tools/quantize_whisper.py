"""Evaluate INT8 dynamic quantization of Whisper on actual speech.

This experiment does not modify the installed model or publish a release.
CPU timings are Linux evidence only, not Snapdragon timings.
"""
import argparse, json, pathlib, statistics, subprocess, time
import numpy as np
import onnxruntime as ort
from onnxruntime.quantization import quantize_dynamic, QuantType
from test_real_media import mel_features, open_model

def measure(session, feed):
    session.run(None, feed)
    times=[]
    result=None
    for _ in range(3):
        start=time.perf_counter()
        result=session.run(None, feed)[0]
        times.append(time.perf_counter()-start)
    if not np.isfinite(result).all():
        raise ValueError("Nonfinite result")
    return result,statistics.median(times)

def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--model",type=pathlib.Path,required=True)
    p.add_argument("--audio",type=pathlib.Path,required=True)
    p.add_argument("--output",type=pathlib.Path,required=True)
    a=p.parse_args()
    a.output.mkdir(parents=True,exist_ok=False)
    src=a.model/"audio.onnx"
    dst=a.output/"audio-int8.onnx"
    quantize_dynamic(str(src),str(dst),weight_type=QuantType.QInt8,per_channel=True,
                     op_types_to_quantize=["MatMul"],extra_options={"MatMulConstBOnly":True})
    ref=open_model(src)
    candidate=open_model(dst)
    filters=np.fromfile(a.model/"mel.bin",dtype="<f4").reshape(201,80)
    reports=[]
    for seconds in (5,10,15):
        pcm=subprocess.check_output(["ffmpeg","-v","error","-i",str(a.audio),"-t",str(seconds),
                                     "-ac","1","-ar","16000","-f","f32le","-"])
        samples=np.frombuffer(pcm,dtype="<f4")
        if len(samples)<seconds*16000:
            raise ValueError(f"Voice sample shorter than {seconds} seconds")
        feed={"mel":mel_features(samples,filters)}
        expected,ref_s=measure(ref,feed)
        actual,cand_s=measure(candidate,feed)
        if actual.shape!=expected.shape or actual.shape!=(1,1500,5,384):
            raise ValueError("Unexpected hidden state shape")
        # Compare the actual spoken interval, excluding the zero-padded context.
        x=expected[:,:seconds*50].astype(np.float64).ravel()
        y=actual[:,:seconds*50].astype(np.float64).ravel()
        nrmse=float(np.linalg.norm(x-y)/max(np.linalg.norm(x),1e-12))
        cosine=float(np.dot(x,y)/max(np.linalg.norm(x)*np.linalg.norm(y),1e-12))
        reports.append(dict(seconds=seconds,nrmse=nrmse,cosine=cosine,
                            reference_cpu_s=ref_s,candidate_cpu_s=cand_s))
    src_bytes,dst_bytes=src.stat().st_size,dst.stat().st_size
    quality=all(r["nrmse"]<=.05 and r["cosine"]>=.995 for r in reports)
    smaller=dst_bytes<=src_bytes*.85
    faster=statistics.median(r["candidate_cpu_s"]/r["reference_cpu_s"] for r in reports)<=.95
    # Keep the candidate out of a distributable model until all gates pass.
    passed=quality and smaller and faster
    report={"precision":"INT8 dynamic MatMul weights, FP32 input/output","reference_bytes":src_bytes,
            "candidate_bytes":dst_bytes,"quality_gate":quality,"size_gate":smaller,
            "linux_speed_gate":faster,"component_gate_passed":passed,
            "cases":reports,"limitations":"Not a full lip-sync or Android performance validation."}
    (a.output/"report.json").write_text(json.dumps(report,indent=2,allow_nan=False))
    print(json.dumps(report,indent=2),flush=True)
    if not passed:
        dst.unlink()
        raise SystemExit(1)

if __name__=="__main__": main()

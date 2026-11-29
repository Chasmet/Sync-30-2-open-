"""Whisper weight-only INT8 experiment on public speech, never published automatically.
Avoids dynamic activation quantization, which failed the original quality gate.
"""
import argparse,json,pathlib,statistics,subprocess,time
import numpy as np
import onnx
from onnx import helper,numpy_helper,TensorProto
from test_real_media import mel_features,open_model

def quantize(src,dst,scope):
    model=onnx.load(str(src))
    graph=model.graph
    init={x.name:x for x in graph.initializer}
    consumers={}
    for node in graph.node:
        for name in node.input:
            consumers.setdefault(name,[]).append(node)
    added=[]
    removed=set()
    replacements=[]
    for node in list(graph.node):
        if node.op_type!="MatMul" or len(node.input)!=2:continue
        name=node.input[1]
        if name in removed or name not in init or len(consumers[name])!=1:continue
        if scope=="mlp" and not any(t in node.name.lower() for t in ("fc1","fc2")):continue
        w=numpy_helper.to_array(init[name])
        if w.ndim!=2 or w.dtype!=np.float32 or w.size<65536:continue
        # Symmetric per-output-channel INT8 weights, float32 activations.
        scale=np.maximum(np.max(np.abs(w),axis=0)/127,np.finfo(np.float32).tiny).astype(np.float32)
        q=np.clip(np.rint(w/scale),-127,127).astype(np.int8)
        qname,sname,zname=[name+"__"+x for x in ("int8","scale","zero")]
        added.extend([numpy_helper.from_array(q,qname),numpy_helper.from_array(scale,sname),
                      numpy_helper.from_array(np.zeros(scale.shape,np.int8),zname)])
        replacements.append(helper.make_node("DequantizeLinear",[qname,sname,zname],[name],
                                            name=name+"__dq",axis=1))
        removed.add(name)
    if not removed: raise ValueError("No matching constant MatMul weights: "+scope)
    keep=[x for x in graph.initializer if x.name not in removed]
    nodes=list(graph.node)
    del graph.initializer[:]
    graph.initializer.extend(keep+added)
    del graph.node[:]
    graph.node.extend(replacements+nodes)
    onnx.checker.check_model(model)
    onnx.save(model,str(dst))
    return len(removed)

def measure(session,feed):
    session.run(None,feed)
    times=[]
    for _ in range(3):
        start=time.perf_counter()
        result=session.run(None,feed)[0]
        times.append(time.perf_counter()-start)
    if not np.isfinite(result).all():raise ValueError("Nonfinite result")
    return result,statistics.median(times)

def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--model",type=pathlib.Path,required=True)
    p.add_argument("--audio",type=pathlib.Path,required=True)
    p.add_argument("--output",type=pathlib.Path,required=True)
    a=p.parse_args()
    a.output.mkdir(parents=True,exist_ok=False)
    src=a.model/"audio.onnx"
    ref=open_model(src)
    filters=np.fromfile(a.model/"mel.bin",dtype="<f4").reshape(201,80)
    fixtures=[]
    for seconds in (5,10,15):
        pcm=subprocess.check_output(["ffmpeg","-v","error","-i",str(a.audio),"-t",str(seconds),
                                     "-ac","1","-ar","16000","-f","f32le","-"])
        samples=np.frombuffer(pcm,dtype="<f4")
        if len(samples)<seconds*16000:raise ValueError("Voice fixture too short")
        feed={"mel":mel_features(samples,filters)}
        expected,elapsed=measure(ref,feed)
        fixtures.append((seconds,feed,expected,elapsed))
    results=[]
    for scope in ("mlp","all"):
        dst=a.output/("audio-"+scope+"-int8.onnx")
        try:
            count=quantize(src,dst,scope)
            cand=open_model(dst)
            cases=[]
            for seconds,feed,expected,ref_s in fixtures:
                actual,cand_s=measure(cand,feed)
                if actual.shape!=expected.shape or actual.shape!=(1,1500,5,384):raise ValueError("Invalid hidden shape")
                x=expected[:,:seconds*50].astype(np.float64).ravel()
                y=actual[:,:seconds*50].astype(np.float64).ravel()
                nrmse=float(np.linalg.norm(x-y)/max(np.linalg.norm(x),1e-12))
                cosine=float(np.dot(x,y)/max(np.linalg.norm(x)*np.linalg.norm(y),1e-12))
                cases.append(dict(seconds=seconds,nrmse=nrmse,cosine=cosine,reference_cpu_s=ref_s,candidate_cpu_s=cand_s))
            del cand
            size=dst.stat().st_size
            quality=all(c["nrmse"]<=.05 and c["cosine"]>=.995 for c in cases)
            smaller=size<=src.stat().st_size*.85
            # Allow at most a 5% slowdown for a meaningful size reduction.
            speed=statistics.median(c["candidate_cpu_s"]/c["reference_cpu_s"] for c in cases)<=1.05
            passed=quality and smaller and speed
            results.append(dict(scope=scope,quantized_weights=count,bytes=size,quality_gate=quality,size_gate=smaller,
                                linux_speed_gate=speed,component_gate_passed=passed,cases=cases))
            if not passed:dst.unlink()
        except Exception as exc:
            dst.unlink(missing_ok=True)
            results.append(dict(scope=scope,component_gate_passed=False,error=str(exc)))
        print(json.dumps(results[-1]),flush=True)
    report=dict(precision="INT8 weights, FP32 activations via DequantizeLinear",reference_bytes=src.stat().st_size,
                candidates=results,limitations="Linux CPU only; DQ may expand weights in RAM. Android quality and performance not validated.")
    (a.output/"report.json").write_text(json.dumps(report,indent=2,allow_nan=False))
    if not any(x["component_gate_passed"] for x in results):raise SystemExit(1)

if __name__=="__main__":main()

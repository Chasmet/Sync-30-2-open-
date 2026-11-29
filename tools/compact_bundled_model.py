"""Compact an actual MuseTalk pack for offline APK delivery.
FP16 stored weights, FP32 math; no accelerator or RAM/speed improvement claimed.
Fail closed on numerical drift, oversized files, or missing graph contracts.
"""
import argparse,gc,hashlib,json,pathlib,shutil
import numpy as np
import onnx
from onnx import helper,numpy_helper,TensorProto
import onnxruntime as ort

def digest(path):
    with path.open("rb") as f:return hashlib.file_digest(f,"sha256").hexdigest()

def compact(src,dst):
    model=onnx.load(str(src),load_external_data=False)
    graph=model.graph
    casts=[]
    for i,tensor in enumerate(graph.initializer):
        if tensor.data_type!=TensorProto.FLOAT or np.prod(tensor.dims)<4096:continue
        weights=numpy_helper.to_array(tensor,base_dir=str(src.parent))
        if not np.isfinite(weights).all() or np.max(np.abs(weights))>65504:continue
        name=tensor.name
        new_name=name+"__storage_fp16"
        tensor.CopyFrom(numpy_helper.from_array(weights.astype(np.float16),new_name))
        casts.append(helper.make_node("Cast",[new_name],[name],to=TensorProto.FLOAT,name="storage_cast_"+str(i)))
        del weights
    # Load unchanged external tensors too, so the compact file is self-contained.
    onnx.external_data_helper.load_external_data_for_model(model,str(src.parent))
    nodes=list(graph.node)
    del graph.node[:]
    graph.node.extend(casts+nodes)
    onnx.save_model(model,str(dst),save_as_external_data=True,all_tensors_to_one_file=True,
                    location=dst.name+".data",size_threshold=1024)
    del nodes,casts,model
    gc.collect()
    onnx.checker.check_model(str(dst))

def evaluate(path,feeds):
    opt=ort.SessionOptions()
    opt.intra_op_num_threads=3
    opt.inter_op_num_threads=1
    opt.graph_optimization_level=ort.GraphOptimizationLevel.ORT_ENABLE_BASIC
    s=ort.InferenceSession(str(path),opt,providers=["CPUExecutionProvider"])
    result=[s.run(None,feed)[0] for feed in feeds]
    del s
    gc.collect()
    return result

def main():
    p=argparse.ArgumentParser()
    p.add_argument("--source",type=pathlib.Path,required=True)
    p.add_argument("--output",type=pathlib.Path,required=True)
    a=p.parse_args()
    a.output.mkdir(parents=True,exist_ok=False)
    manifest=json.loads((a.source/"manifest.json").read_text())
    for name,sha in manifest["files"].items():
        if digest(a.source/name)!=sha:raise ValueError("Source integrity: "+name)
    rng=np.random.default_rng(30)
    shapes={"audio":{"mel":(1,80,3000)},"encode":{"image":(1,3,256,256)},
            "predict":{"latent":(1,8,32,32),"prompt":(1,50,384)},"decode":{"latent":(1,4,32,32)}}
    report=[]
    for name,inputs in shapes.items():
        src=a.source/(name+".onnx")
        dst=a.output/src.name
        compact(src,dst)
        feeds=[{k:rng.normal(0,scale,size=shape).astype(np.float32) for k,shape in inputs.items()} for scale in (.2,.65)]
        ref=evaluate(src,feeds)
        result=evaluate(dst,feeds)
        cases=[]
        for x,y in zip(ref,result):
            if x.shape!=y.shape or not np.isfinite(y).all():raise ValueError("Invalid output "+name)
            x,y=x.astype(np.float64).ravel(),y.astype(np.float64).ravel()
            nrmse=float(np.linalg.norm(x-y)/max(np.linalg.norm(x),1e-12))
            cosine=float(np.dot(x,y)/max(np.linalg.norm(x)*np.linalg.norm(y),1e-12))
            cases.append(dict(nrmse=nrmse,cosine=cosine))
            if nrmse>.02 or cosine<.999:raise ValueError("Precision gate "+name+" "+str(cases))
        report.append(dict(component=name,checks=cases))
        print(json.dumps(report[-1]),flush=True)
        del ref,result
    shutil.copyfile(a.source/"mel.bin",a.output/"mel.bin")
    files={x.name:digest(x) for x in a.output.iterdir() if x.is_file()}
    sizes={x.name:x.stat().st_size for x in a.output.iterdir() if x.is_file()}
    total=sum(sizes.values())
    if total>1_950_000_000 or max(sizes.values())>=2**31:raise ValueError("Too large for single APK delivery")
    (a.output/"manifest.json").write_text(json.dumps(dict(schema=1,engine="musetalk15",version="0.2.0",
        precision="FP16-storage-FP32-compute",files=files,sizes=sizes),indent=2))
    (a.output.parent/"bundle-report.json").write_text(json.dumps(dict(bytes=total,checks=report,
        limitations="Synthetic numerical parity only; mobile performance and real video validation still required."),indent=2))
    print("Bundled weight bytes",total,flush=True)

if __name__=="__main__":main()

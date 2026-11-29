"""Export the real MuseTalk 1.5 components to an installable experimental Sync30 pack.
Requires original licensed weights downloaded locally; run on a workstation.
No weights are bundled in this repository. FP16 candidate with FP32 input/output and numerical smoke checks.
Suggested environment: torch 2.5.1, transformers 4.48.3, diffusers 0.32.2,
onnx 1.17.0, onnxruntime 1.20.1, numpy 1.26.4, safetensors.
"""
import argparse, hashlib, json, pathlib, zipfile, gc, time
import onnxruntime as ort
from diffusers.models.attention_processor import AttnProcessor
import numpy as np
import torch
from torch import nn
from diffusers import AutoencoderKL, UNet2DConditionModel
from transformers import WhisperModel, WhisperFeatureExtractor

class Audio(nn.Module):
    def __init__(self, enc):
        super().__init__()
        self.enc = enc
    def forward(self, mel):
        return torch.stack(self.enc(mel, output_hidden_states=True, return_dict=True).hidden_states, dim=2)

class Encode(nn.Module):
    def __init__(self, vae):
        super().__init__()
        self.vae = vae
        mask = torch.zeros(1,1,256,256)
        mask[:,:,:128,:] = 1
        self.register_buffer("mask",mask)
    def forward(self, image):
        # Use posterior mean rather than random draws for temporal determinism.
        masked = (image + 1) * self.mask - 1
        a = self.vae.encode(masked).latent_dist.mode()
        b = self.vae.encode(image).latent_dist.mode()
        return torch.cat((a,b),dim=1) * self.vae.config.scaling_factor

class Predict(nn.Module):
    def __init__(self, unet):
        super().__init__()
        self.unet = unet
        pos = torch.arange(50,dtype=torch.float32)[:,None]
        div = torch.exp(torch.arange(0,384,2,dtype=torch.float32)*(-np.log(10000.0)/384))
        pe = torch.zeros(1,50,384)
        pe[0,:,0::2] = torch.sin(pos*div)
        pe[0,:,1::2] = torch.cos(pos*div)
        self.register_buffer("pe",pe)
        self.register_buffer("step",torch.zeros(1,dtype=torch.long))
    def forward(self, latent, prompt):
        return self.unet(latent,self.step,encoder_hidden_states=prompt+self.pe,return_dict=False)[0]

class Decode(nn.Module):
    def __init__(self, vae):
        super().__init__()
        self.vae = vae
    def forward(self, latent):
        return (self.vae.decode(latent/self.vae.config.scaling_factor,return_dict=False)[0]/2+0.5).clamp(0,1)

class HalfIO(nn.Module):
    """Retain the Java FP32 tensor contract with compressed FP16 weights."""
    def __init__(self, model):
        super().__init__()
        self.model = model.half()
    def forward(self, *inputs):
        return self.model(*(x.half() for x in inputs)).float()

def export(module, inputs, path, names, output):
    module.eval()
    with torch.inference_mode():
        reference = module(*inputs).float().numpy().copy()
        model = HalfIO(module).eval()
        torch.onnx.export(model, inputs, str(path), input_names=names, output_names=[output],
                          opset_version=17, do_constant_folding=False, dynamo=False)
    import onnx
    onnx.checker.check_model(str(path))
    if path.stat().st_size >= 2**31:
        raise RuntimeError("Component exceeds Android single-file ONNX size budget")
    return reference

def verify(path, names, inputs, reference):
    opts = ort.SessionOptions()
    opts.intra_op_num_threads = 2
    opts.inter_op_num_threads = 1
    opts.graph_optimization_level = ort.GraphOptimizationLevel.ORT_ENABLE_BASIC
    session = ort.InferenceSession(str(path), opts, providers=["CPUExecutionProvider"])
    start=time.perf_counter()
    actual=session.run(None,{n:x.numpy() for n,x in zip(names,inputs)})[0]
    elapsed=time.perf_counter()-start
    if actual.shape!=reference.shape or not np.isfinite(actual).all():
        raise RuntimeError("Invalid ONNX output: "+path.name)
    a,b=actual.astype(np.float64).ravel(),reference.astype(np.float64).ravel()
    err=float(np.linalg.norm(a-b)/max(np.linalg.norm(b),1e-12))
    cosine=float(np.dot(a,b)/max(np.linalg.norm(a)*np.linalg.norm(b),1e-12))
    result=dict(component=path.name,nrmse=err,cosine=cosine,cpu_seconds=elapsed,bytes=path.stat().st_size)
    print(json.dumps(result),flush=True)
    if err>0.12 or cosine<0.99:
        raise RuntimeError("FP16 numerical smoke threshold failed: "+path.name)
    return result

def sha(path):
    with path.open("rb") as f:
        return hashlib.file_digest(f,"sha256").hexdigest()

def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--models",type=pathlib.Path,required=True,help="Original MuseTalk models directory")
    p.add_argument("--output",type=pathlib.Path,required=True,help="New empty output directory")
    p.add_argument("--version",required=True)
    args=p.parse_args()
    out=args.output
    out.mkdir(parents=True,exist_ok=False)
    m=args.models
    torch.set_num_threads(4)
    torch.manual_seed(30)
    checks=[]
    w=WhisperModel.from_pretrained(m/"whisper",local_files_only=True,attn_implementation="eager").eval()
    fe=WhisperFeatureExtractor.from_pretrained(m/"whisper",local_files_only=True)
    filters=np.asarray(fe.mel_filters,dtype="<f4")
    assert filters.shape==(201,80),filters.shape
    filters.tofile(out/"mel.bin")
    audio_input=(torch.randn(1,80,3000)*0.2,)
    ref=export(Audio(w.encoder),audio_input,out/"audio.onnx",["mel"],"hidden")
    del w
    gc.collect()
    checks.append(verify(out/"audio.onnx",["mel"],audio_input,ref))
    prompt=torch.from_numpy(ref[:,0:10,:,:].reshape(1,50,384).copy())
    del ref
    v=AutoencoderKL.from_pretrained(m/"sd-vae-ft-mse",local_files_only=True).eval()
    v.set_attn_processor(AttnProcessor())
    image_input=(torch.rand(1,3,256,256)*2-1,)
    ref=export(Encode(v),image_input,out/"encode.onnx",["image"],"latent")
    latent=torch.from_numpy(ref.copy())
    checks.append(verify(out/"encode.onnx",["image"],image_input,ref))
    del ref
    # Restore the original precision for the decoder reference.
    del v
    gc.collect()
    v=AutoencoderKL.from_pretrained(m/"sd-vae-ft-mse",local_files_only=True).eval()
    v.set_attn_processor(AttnProcessor())
    decode_input=(latent[:,4:,:,:].contiguous(),)
    ref=export(Decode(v),decode_input,out/"decode.onnx",["latent"],"rgb")
    del v
    gc.collect()
    checks.append(verify(out/"decode.onnx",["latent"],decode_input,ref))
    del ref
    with (m/"musetalkV15"/"musetalk.json").open() as f:
        config=json.load(f)
    with torch.device("meta"):
        unet=UNet2DConditionModel(**config)
    weights=torch.load(m/"musetalkV15"/"unet.pth",map_location="cpu",weights_only=True,mmap=True)
    unet.load_state_dict(weights,assign=True)
    del weights
    unet.set_attn_processor(AttnProcessor())
    ref=export(Predict(unet),(latent,prompt),out/"predict.onnx",["latent","prompt"],"prediction")
    del unet
    gc.collect()
    checks.append(verify(out/"predict.onnx",["latent","prompt"],(latent,prompt),ref))
    report={"test":"deterministic synthetic tensor numerical smoke test; not video quality or Android validation","checks":checks}
    out.with_suffix(".report.json").write_text(json.dumps(report,indent=2),encoding="utf-8")
    members={f.name:sha(f) for f in out.iterdir() if f.is_file()}
    manifest={"schema":1,"engine":"musetalk15","version":args.version,
              "precision":"FP16-weights-FP32-IO","files":members}
    (out/"manifest.json").write_text(json.dumps(manifest,indent=2),encoding="utf-8")
    print('Candidate total bytes:',sum(f.stat().st_size for f in out.iterdir()))
    print("Exported candidate pack; device and real-video quality still need validation.")

if __name__=="__main__":
    main()

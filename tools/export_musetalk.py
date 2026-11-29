"""Export the real MuseTalk 1.5 components to an installable experimental Sync30 pack.
Requires original licensed weights downloaded locally; run on a workstation.
No weights are bundled in this repository. FP32 reference, no claimed compression.
Suggested environment: torch 2.5.1, transformers 4.48.3, diffusers 0.32.2,
onnx 1.17.0, onnxruntime 1.20.1, numpy 1.26.4, safetensors.
"""
import argparse, hashlib, json, pathlib, zipfile, shutil, tempfile, subprocess, sys, gc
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

def export(module, inputs, path, names, output, fixtures):
    import onnx
    from onnx.external_data_helper import _get_all_tensors
    module.eval()
    # Deterministic nonzero tensors check conversion parity, not audiovisual quality.
    gen = torch.Generator().manual_seed(30)
    inputs = tuple(torch.rand(x.shape, generator=gen, dtype=x.dtype) * 2 - 1 for x in inputs)
    with torch.inference_mode():
        expected = module(*inputs).detach().cpu().numpy()
        np.savez(fixtures / (path.stem + ".npz"), expected=expected,
                 **{name: x.numpy() for name, x in zip(names, inputs)})
        with tempfile.TemporaryDirectory(dir=path.parent) as work:
            tmp = pathlib.Path(work)
            graph = tmp / path.name
            torch.onnx.export(module, inputs, str(graph), input_names=names, output_names=[output],
                              opset_version=17, do_constant_folding=True, dynamo=False)
            proto = onnx.load(str(graph), load_external_data=False)
            external = [t for t in _get_all_tensors(proto)
                        if t.data_location == onnx.TensorProto.EXTERNAL]
            # Normalize external data into a single Android-allowlisted sidecar.
            if external:
                sidecar = path.with_name(path.name + ".data")
                with sidecar.open("wb") as dest:
                    for tensor in external:
                        meta = {item.key: item.value for item in tensor.external_data}
                        source = (tmp / meta["location"]).resolve()
                        if not source.is_relative_to(tmp.resolve()):
                            raise ValueError("Invalid external tensor path")
                        offset = int(meta.get("offset", "0"))
                        remaining = int(meta.get("length", str(source.stat().st_size-offset)))
                        if offset < 0 or remaining <= 0 or offset+remaining > source.stat().st_size:
                            raise ValueError("Invalid external tensor range")
                        target_offset, length = dest.tell(), remaining
                        with source.open("rb") as src:
                            src.seek(offset)
                            while remaining:
                                block = src.read(min(1024*1024, remaining))
                                if not block:
                                    raise IOError("Truncated external tensor")
                                dest.write(block)
                                remaining -= len(block)
                        del tensor.external_data[:]
                        for key, val in (("location", sidecar.name), ("offset", str(target_offset)), ("length", str(length))):
                            entry = tensor.external_data.add()
                            entry.key, entry.value = key, val
                onnx.save_model(proto, str(path))
            else:
                shutil.move(graph, path)
    onnx.checker.check_model(str(path))
    print("Exported", path, flush=True)

def verify(path, fixtures):
    # Separate process avoids retaining PyTorch and ORT model weights simultaneously.
    code = """
import sys, numpy as np, onnxruntime as ort
path, fixture = sys.argv[1:3]
options = ort.SessionOptions()
options.intra_op_num_threads = 4
options.inter_op_num_threads = 1
options.graph_optimization_level = ort.GraphOptimizationLevel.ORT_ENABLE_BASIC
session = ort.InferenceSession(path, sess_options=options, providers=['CPUExecutionProvider'])
with np.load(fixture, allow_pickle=False) as data:
    actual = session.run(None, {i.name: data[i.name] for i in session.get_inputs()})[0]
    expected = data['expected']
    if actual.shape != expected.shape or not np.isfinite(actual).all() or not np.isfinite(expected).all():
        raise ValueError('Invalid ONNX output')
    delta = actual.astype(np.float64) - expected
    nrmse = np.linalg.norm(delta.ravel()) / max(np.linalg.norm(expected.astype(np.float64).ravel()), 1e-12)
    print(path, 'NRMSE', float(nrmse), flush=True)
    if not nrmse <= 0.001:
        raise ValueError('ONNX numerical parity failed')
"""
    subprocess.run([sys.executable, "-c", code, str(path), str(fixtures / (path.stem + ".npz"))], check=True)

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
    fixtures=out.with_name(out.name+"-fixtures")
    fixtures.mkdir(exist_ok=False)
    torch.set_num_threads(4)
    w=WhisperModel.from_pretrained(m/"whisper",local_files_only=True,attn_implementation="eager").eval()
    fe=WhisperFeatureExtractor.from_pretrained(m/"whisper",local_files_only=True)
    filters=np.asarray(fe.mel_filters,dtype="<f4")
    assert filters.shape==(201,80),filters.shape
    filters.tofile(out/"mel.bin")
    export(Audio(w.encoder),(torch.zeros(1,80,3000),),out/"audio.onnx",["mel"],"hidden",fixtures)
    del w
    v=AutoencoderKL.from_pretrained(m/"sd-vae-ft-mse",local_files_only=True).eval()
    export(Encode(v),(torch.zeros(1,3,256,256),),out/"encode.onnx",["image"],"latent",fixtures)
    export(Decode(v),(torch.zeros(1,4,32,32),),out/"decode.onnx",["latent"],"rgb",fixtures)
    del v
    with (m/"musetalkV15"/"musetalk.json").open() as f:
        config=json.load(f)
    unet=UNet2DConditionModel(**config)
    unet.load_state_dict(torch.load(m/"musetalkV15"/"unet.pth",map_location="cpu",weights_only=True,mmap=True),assign=True)
    export(Predict(unet),(torch.zeros(1,8,32,32),torch.zeros(1,50,384)),
           out/"predict.onnx",["latent","prompt"],"prediction",fixtures)
    del unet
    gc.collect()
    for path in sorted(out.glob("*.onnx")):
        verify(path, fixtures)
    shutil.rmtree(fixtures)
    members={f.name:sha(f) for f in out.iterdir() if f.is_file()}
    manifest={"schema":1,"engine":"musetalk15","version":args.version,
              "precision":"FP32","files":members}
    (out/"manifest.json").write_text(json.dumps(manifest,indent=2),encoding="utf-8")
    archive=out.with_suffix(".zip")
    with zipfile.ZipFile(archive,"w",compression=zipfile.ZIP_STORED,allowZip64=True) as z:
        for f in out.iterdir(): z.write(f,f.name)
    print(archive,sha(archive))
    print("Exported reference pack; validate numerical parity and Android quality before distributing.")

if __name__=="__main__":
    main()

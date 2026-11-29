"""Download original public weights with recorded immutable HF revisions."""
import argparse, json, pathlib
from huggingface_hub import HfApi, hf_hub_download
def main():
    p=argparse.ArgumentParser()
    p.add_argument("directory",type=pathlib.Path)
    a=p.parse_args()
    specs=[
      ("TMElyralab/MuseTalk","",["musetalkV15/musetalk.json","musetalkV15/unet.pth"]),
      ("stabilityai/sd-vae-ft-mse","sd-vae-ft-mse",["config.json","diffusion_pytorch_model.safetensors"]),
      ("openai/whisper-tiny","whisper",["config.json","preprocessor_config.json","model.safetensors"])
    ]
    api=HfApi()
    provenance=[]
    for repo,folder,files in specs:
        info=api.model_info(repo)
        revision=info.sha
        print(repo,revision,flush=True)
        for name in files:
            hf_hub_download(repo_id=repo,filename=name,revision=revision,local_dir=a.directory/folder)
        provenance.append({"repository":repo,"revision":revision,"files":files})
    (a.directory/"provenance.json").write_text(json.dumps(provenance,indent=2))
if __name__=="__main__":
    main()

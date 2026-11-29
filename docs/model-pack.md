# Experimental model-pack format

Only MuseTalk 1.5 has an implemented local ONNX inference path in this branch. The original checkpoints are not distributed in the APK. NanoAvatar is disabled until an actual compatible runtime and model pack exist. The published upstream QNN graph is not a validated SM7550 graph.

Use a development machine with the original MuseTalk weights and their licenses. The exporter in tools/export_musetalk.py expects models/whisper, models/sd-vae-ft-mse and models/musetalkV15/{musetalk.json,unet.pth}. If upstream filenames differ, identify the correct v1.5 config before exporting (do not substitute v1.0). Install the dependencies in the script docstring and run:

python tools/export_musetalk.py --models /path/to/models --output /path/to/sync-musetalk-1 --version 1.0.0

The resulting ZIP is imported from the application's Models tab. The ZIP's manifest contains individual SHA-256 hashes; the original download's provenance and license must also be verified. This is an FP32 reference export, not a compressed model. The app checks model names, hashes and ONNX session initialization. No claim of quality or mobile performance until end-to-end tests with actual weights. The export uses deterministic VAE posterior means and a feathered lower-face mask instead of the upstream face parser, so perceptual parity must be measured.

Future model releases must use independently versioned assets and hashes, not the main APK. Existing packs are stored in private app files and are not redownloaded by an APK update. No model asset is currently published. 

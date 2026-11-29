# Mobile optimization: HONOR 200 / SM7550

Target: Snapdragon 7 Gen 3, Adreno 720, arm64. Detect actual SoC and free RAM at runtime; do not assume a fixed RAM configuration. NanoAvatar upstream Android QNN package targets Snapdragon 8 Gen 3 HTP v75, not a validated SM7550 binary. Never advertise the existing binary as compatible without device tests.

## NanoAvatar
- Evaluate Lite and full checkpoints independently. Inspect upstream audio encoder language limitations; test French speech and rap.
- Obtain portable model graphs from original weights before attempting a QNN compile for this SoC. Check target-specific backend and supported operations; use a portable CPU execution path only if it passes resource tests.
- Preserve upstream weight license and attribution (noncommercial restrictions). Do not bundle restricted weights as a commercial engine.

## MuseTalk 1.5
- Export audio feature encoder, latent generator and VAE components separately with upstream preprocessing and fixed batch-one shapes. Compare outputs against upstream using actual captured input fixtures.
- Evaluate FP16 first, then selective INT8 for eligible layers with calibration; keep sensitive layers at higher precision when required. Do not assume Apple MLX weights are Android-compatible.
- Benchmark QNN where supported, otherwise ONNX Runtime CPU/XNNPACK or compatible NNAPI backend; CPU fallback still performs neural inference, not geometric mouth animation.
- Validate each dependency license before distribution. Use commercial-compatible weights for monetized output.

## Shared runtime
- One engine loaded at a time. Bounded frame queue, reusable buffers, face tracking with periodic redetection and scene cut reset, precomputed audio features per segment, source-frame timestamp alignment, local blending and video encoding.
- Preserve source resolution outside the generated face crop; do not claim native HD facial generation from a 256-pixel neural crop.
- Preview 3–5 seconds with the selected actual model; pause/resume at safe boundaries when thermal or memory limits are reached. No silent replacement of a failed engine.
- Keep one installed active version per module, with temporary staging for atomic verified updates. Keep prior version until activation succeeds, then remove it unless user chooses rollback retention. Independent manifests and download hashes; unchanged modules not downloaded during APK update.
- Prefer vocal-only conditioning for rap, with original full mix in the exported soundtrack; validate timing after decoding and resampling.

## Acceptance
- Measure each original and candidate checkpoint's total disk size, numerical parity with tools/compare_onnx.py, peak RAM, sustained FPS, temperature, battery and end-to-end export time on actual target.
- Compare full video quality with original model: lip-sync confidence/distance, identity preservation, jitter and blind review (French speech, rapid rap, head turns, teeth, beard, occlusions). Accept compression only if quality is within an agreed tolerance and total engine size is no larger than baseline.
- Test airplane mode, long export, cancellation, independent model update and APK update preserving projects/models. No claim of model optimization or Android compatibility before measured results.
- Current status: design and comparison utility only; no converted checkpoints, Android benchmark, APK or verified release yet.

Sources: https://www.honor.com/fr/phones/honor-200/spec/ ; https://huggingface.co/wpydcr/NanoAvatar ; https://github.com/TMElyralab/MuseTalk ; https://onnxruntime.ai/docs/tutorials/mobile/

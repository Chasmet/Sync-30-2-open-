# Android development status

Native Java Android project, minSdk 21, compile/target 34, ARM64. Cyan/violet UI is an implementation of the design direction, not pixel-identical to the generated mockup. Icon is a lightweight vector approximation. Imported media stays local. Duration choices: 5, 10, 15 seconds; 3-second preview; 25 FPS.

Implemented source: MuseTalk ONNX export tool, local audio features, per-frame ONNX inference, local face detection and feathered compositing, H.264/AAC encoding, ZIP model installation with hashes, persisted files, gallery export, update check, download and same-certificate installation. No model weights are included, no Android benchmark or neural render has been verified. CPU reference path only; no proven FP16/INT8 performance or QNN acceleration. NanoAvatar is explicitly unavailable pending a real compatible model and runtime.

The model catalog has no published entries. No dummy model, fake MP4, or fake APK. The workflow builds a debug artifact but stable release is gated on documented device validation, both engines, and permanent signing secrets. The available SkillMajAuto PDF is a reconstructed reference, not the official installed skill. Required permanent CI secrets: SYNC_KEYSTORE_BASE64, SYNC_STORE_PASSWORD, SYNC_KEY_ALIAS, SYNC_KEY_PASSWORD. No credentials are stored in the app or repo. The original main branch is retained in backup-before-android.

Verification needed: CI compilation, actual weights conversion, device render quality/speed/thermal test with French rap, NanoAvatar Snapdragon 7 Gen 3 port, independent model update with trusted published hashes, install/update preservation, stable signature configuration. Until then this branch is not a production release.

## Validation evidence — 2026-11-29

- Reference MuseTalk conversion succeeded in Actions 46243505875. All four FP32 networks passed synthetic numerical parity. The experimental components release is published separately from the APK; it is not a stable app release.
- Linux real video tests: five seconds / 125 neural frames (46244387151); 10 seconds / 250 frames and 15 seconds / 375 frames on French music fixtures (46245416067). These are computational checks, not a perceptual synchronization score.
- Selective Whisper INT8 MLP weight quantization passed the component gate (46246137996), NRMSE 1.35–1.49%, 18,749,834 bytes. Full MatMul quantization failed the quality gate. Do not enable the candidate in production until end-to-end and Android tests pass.
- Android airplane-mode test 46245581602 reached audio export after the neural frame loop, then failed due to signed integer overflow in PCM.resample. Fixed by widening multiplication before division (53f8afc), with regression tests for supported durations and sample rates (703f548). Complete offline test rerun required; no Android MP4 success claimed yet.
- FP16 conversion run 46243520013 was cancelled. No measured Snapdragon acceleration or HONOR 200 thermal/performance results. No stable APK release yet.

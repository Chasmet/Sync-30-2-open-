# Android development status

Native Java Android project, minSdk 21, compile/target 34, ARM64. Cyan/violet UI is an implementation of the design direction, not pixel-identical to the generated mockup. Icon is a lightweight vector approximation. Imported media stays local. Duration choices: 5, 10, 15 seconds; 3-second preview; 25 FPS.

Implemented source: MuseTalk ONNX export tool, local audio features, per-frame ONNX inference, local face detection and feathered compositing, H.264/AAC encoding, ZIP model installation with hashes, persisted files, gallery export, update check, download and same-certificate installation. No model weights are included, no Android benchmark or neural render has been verified. CPU reference path only; no proven FP16/INT8 performance or QNN acceleration. NanoAvatar is explicitly unavailable pending a real compatible model and runtime.

The model catalog has no published entries. No dummy model, fake MP4, or fake APK. The workflow builds a debug artifact but stable release is gated on documented device validation, both engines, and permanent signing secrets. The available SkillMajAuto PDF is a reconstructed reference, not the official installed skill. Required permanent CI secrets: SYNC_KEYSTORE_BASE64, SYNC_STORE_PASSWORD, SYNC_KEY_ALIAS, SYNC_KEY_PASSWORD. No credentials are stored in the app or repo. The original main branch is retained in backup-before-android.

Verification needed: CI compilation, actual weights conversion, device render quality/speed/thermal test with French rap, NanoAvatar Snapdragon 7 Gen 3 port, independent model update with trusted published hashes, install/update preservation, stable signature configuration. Until then this branch is not a production release.

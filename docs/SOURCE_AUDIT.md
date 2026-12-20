# DEADSHOT AI — Source Audit

Reviewed source: `Monirul12080/DEADSHOT-AI`, branch `main`, tree `c10bcaeb898e0c4b6e186af4b97cc3641ec914c0` (2026-12-20).

## Repository inventory

The recursive Git tree contains 226 entries: 175 files and directory entries. File inventory includes 111 Kotlin files, 16 Python files, 12 Markdown documents, 9 JSON files, 7 XML files, 3 Gradle Kotlin scripts, 1 C++ source, 1 C/C++ header, 1 workflow YAML, 4 ZIP archives, 2 JPG assets, 4 base64 archive fragments, and supporting text/properties files.

## Important repository-layout finding

The old repository is an archive-plus-overlay build system:
- The base Android Gradle project is stored in one of the root ZIP archives.
- `source-overlay.b64.1` through `source-overlay.b64.4` are concatenated and decoded into a ZIP by `tools/ci/universal_project.py`.
- Files under `source-overlay/` are applied over the extracted base project.
- CI then validates and builds the prepared project.

Therefore, moving `source-overlay/settings.gradle.kts` or `source-overlay/app/build.gradle.kts` directly to the repository root would be incorrect. They are overlays, not proof that the repository root was the Android project.

## Confirmed subsystems in source and documentation

- Kotlin / Jetpack Compose Android UI.
- Local Qwen3.5-2B through a pinned llama.cpp integration; model weights are intended to be downloaded on demand and hash-verified.
- Optional Gemini provider with Android Keystore-backed key storage and personal-data opt-in.
- sherpa-onnx / Whisper Tiny offline speech recognition and wake-word integration.
- Android platform TTS fallback; native Tiny-Swara/Mithi Tiny adapters are not yet complete.
- One-shot screen capture via MediaProjection consent and local image-analysis routing.
- No-root AccessibilityService navigation commands with an allowlist.
- Backend professional skill profiles and workflow orchestration.
- Encrypted Creator History with bounded project/version storage and lifecycle operations.
- Scholarly metadata research connector (Crossref / Europe PMC).
- CI helper scripts for model asset packaging, keyword generation, APK checks and Android project discovery.

## Known implementation gaps explicitly recorded by the source

- Full animated Creator Studio renderer, preview pipeline and MP4 export are not implemented in the reviewed status snapshot.
- Specialist text/planning adapters are not equivalent to real research, sound-design, editing, rendering, publishing or analytics engines.
- Audio wake-word false-accept/false-reject performance is not established on the target phone.
- Native offline TTS adapters are incomplete; Android system TTS remains the active fallback.
- Screen capture and local vision need physical-device validation.
- Android 11 / Infinix HOT 11S performance, thermal behavior, RAM headroom and OEM accessibility compatibility remain unverified.

## Safety and product constraints to retain

- Single Master Brain; specialist capabilities stay in backend.
- Chat, History, Studio and Security are the only primary destinations.
- No root.
- Approval required for sensitive or destructive actions.
- Screen inspection is owner-triggered and one-shot.
- Confidential data must not be routed to cloud.
- No automatic large-model download or load.
- Do not claim a feature is complete based only on a catalogue entry, UI label, plan or CI structural check.

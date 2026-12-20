# DEADSHOT AI Runtime and Safety Contract

## Master Brain

### Qwen3.5-2B Q4_K_M
- Role: the only selected on-device Master Brain for Bengali-first multilingual text reasoning.
- Source: \`gguf/Qwen3.5-2B-GGUF@19bb3a8fe3d2976d563e3c61e69c75e61806f2bc\`.
- File: \`qwen3.5-2b-Q4_K_M.gguf\`.
- SHA-256: \`9a3d0aa6c920f096441139b6a254542da855223fdad06855ea00c6c087fd713d\`.
- License: Apache-2.0.
- The GGUF weights are **not embedded in the APK**. The owner starts a one-time download from Security. The download supports HTTP Range resume, is stored in app-private storage, checks the GGUF header and verifies the pinned SHA-256 before selection.
- The model card's 262,144-token context is not enabled in the mobile build. The app uses a conservative 2,048-token context profile.
- The runtime checks available storage and RAM before model installation/loading. Keep at least 1 GiB of free storage.

## APK payload policy

- The APK embeds no Qwen or LFM3 GGUF payloads. This keeps the installer small and avoids forcing a multi-gigabyte download into every install.
- The APK bundles the compact tiny-swara and Mithi Tiny TTS assets (approximately 31.8 MB in the verified source snapshot), including their source revisions, SHA-256 manifest and licence notices.
- The APK includes the sherpa-onnx Android runtime for offline ASR. The Whisper Tiny model weights are downloaded on owner request (approximately 99 MiB) and verified file-by-file before use.
- The CI source-audit artifact is separate from the APK and is not a release package.
- LFM3-Omni is not bundled or exposed in the current lean build. It may be reconsidered only after a separate device, license, memory and multimodal-runtime review.

## Multimodal vision boundary

- Local image understanding uses the selected Qwen3.5-2B GGUF plus a separate Q8_0 mmproj file pinned to revision `dc8eebd31d8ca65eacc57fd94f1e9828fa7946b8`, SHA-256 `3dc9c77a3323342e6a08b85cf715bf8d8d20704fb50723ba2458487703cb9c24`. The projector is downloaded on demand, resumed and hash-verified; it is not embedded in the APK.
- A screen capture requires Android's MediaProjection consent for each one-shot capture. A captured JPEG is bounded to 2 MiB, held in memory for preview, and discarded unless the owner explicitly chooses local analysis or a separate cloud action.
- AUTO image routing is local-only. Local-only requests never fall back to cloud. Cloud image analysis requires a separate CLOUD_ONLY action and an explicit personal-data transfer opt-in. Confidential data can never route to cloud.
- Qwen Cloud is optional and requires an Alibaba Cloud Model Studio API key, workspace ID, supported region and model ID. The key is encrypted using Android Keystore. Cloud use may incur charges; this project does not promise free hosted inference.
- The online Qwen provider is not the local Qwen3.5-2B model; it is a separately hosted Qwen-family endpoint. Basic offline reasoning remains on-device.
- Screen capture, local image inference and remote image inference still require end-to-end runtime and Android-device testing. A successful CI build does not prove camera/screen permission behavior, model memory fit or vision accuracy on the target phone.

## Offline speech recognition

### sherpa-onnx + Whisper Tiny multilingual INT8
- Runtime: sherpa-onnx Android/JNI v1.13.5, CPU provider, two inference threads.
- Source: \`csukuangfj/sherpa-onnx-whisper-tiny@65176e2deb88badc814a94058666cadccc29b61c\`.
- Files: \`tiny-encoder.int8.onnx\`, \`tiny-decoder.int8.onnx\`, \`tiny-tokens.txt\`.
- SHA-256 values are pinned in \`OfflineAsrRuntime.kt\`; each file is verified before being installed.
- The multilingual Whisper model auto-detects the spoken language. Bengali and English are both intended to use this single model.
- The owner downloads the model once from Security. Once downloaded, recording and transcription run locally without internet.
- The microphone captures one short utterance (up to 15 seconds) and stops after a silence tail. This is utterance-based, not live streaming transcription.
- If the ASR model is not installed, the MIC control falls back to the Android speech-recognition service selected on the phone. Offline availability of that fallback depends on the installed Android service and language packs.

## Offline speech generation

### tiny-swara INT8
- Bengali-only TTS with fixed BF/BM voices.
- Apache-2.0 model/code metadata; 8.24 MiB ONNX model.
- Requires Bengali phonemization with eSpeak NG and an ONNX Runtime adapter.
- The APK contains the model, frontend source and vocabulary data, but the native Android eSpeak/ONNX inference adapter is not yet implemented or device-tested.

### Mithi Tiny
- Eleven-language TTS including Bengali and English; fixed Satvik/Charvi voices.
- Apache-2.0.
- The APK contains model weights, metadata and published ONNX demo assets. Upstream .gz payloads are stored byte-for-byte under the AAPT-safe .gzasset suffix; the native adapter must GZIP-decode them before ONNX inference. The published ONNX directory is browser-demo material; native Android preprocessing and inference are not implemented or device-tested.
- Until either native TTS adapter passes validation, speech output uses the Android TextToSpeech service selected on the phone. Offline playback depends on an installed offline voice.

## Android inference and target-device safeguards

The target device is an Android 11 Infinix HOT 11S with 6 GB RAM, Helio G88 and Mali-G52 MC2. Full compatibility is not established without physical-device testing.

- Qwen uses the pinned llama.cpp Android JNI runtime. CPU is the safe baseline; GPU acceleration remains disabled until independently validated on Mali-G52.
- ASR uses sherpa-onnx CPU inference with a bounded microphone capture and two threads.
- Only one large LLM is intended to be loaded at a time. ASR is a short-lived separate inference operation and should release native resources after each utterance.
- No model downloads or loads automatically. The owner must start each download and load action.
- Interrupted model downloads retain partial files for resume. A completed model is not accepted until its expected size/hash checks pass.
- If native model loading or inference fails, surface a recoverable error and release resources. Never retry in an OOM loop.
- Do not infer GPU support, thermal stability, sustained generation speed or 2,048-token performance from desktop/server benchmarks.

## Master Brain and skill execution

- Qwen3.5 is the only local provider allowed to mark the Master Brain as ready.
- The runtime exposes a backend-only catalogue of fifteen professional specialist profiles, including Sound Designer and Professional Video Editor. Registered model-assisted specialist adapters can produce bounded text/planning artefacts only; they are not real media-production engines. The read-only local capability-catalogue lookup and the separately implemented Crossref/Europe PMC scholarly metadata connector have their own limited data contracts.
- Each profile declares required engines, output contracts and blocking evidence gates. SkillQualityEvaluator rejects missing required evidence, failures, unknown checks, duplicate checks and model-only self-ratings.
- No device action, file modification, messaging, payment, publishing or channel management is performed by an LLM response alone. Owner approval and an independently registered tool adapter are required.
- Adding or improving skills does not retrain model weights. Any future fine-tuning is a separate training task requiring a suitable dataset, compute budget and evaluation.

## Remaining release gates

1. Current-head CI: Gradle dependency resolution, Kotlin compilation, unit tests, C++ compilation and debug APK assembly.
2. Inspect the generated APK and verify that no Qwen/LFM3 GGUF weights are embedded, while the two TTS asset folders and their manifest are present with expected hashes.
3. Install the APK on Android 11 / 6 GB Infinix HOT 11S and verify installation, storage usage and permission behavior.
4. Download Qwen from Security, interrupt/resume a download, verify SHA-256, load/unload it, and test Bengali/English prompts, memory pressure and OOM recovery.
5. Download Whisper Tiny, verify all three hashes, test microphone permission grant/denial, Bengali/English transcription, silence handling and CPU/RAM/thermal behavior.
6. Test tiny-swara and Mithi Tiny native Android adapters after implementation. Until then, do not label either bundled asset set as an active local TTS engine.
7. Test the Android TextToSpeech fallback and offline voice availability.
8. Perform sustained foreground/background and thermal tests on the physical target phone.

Passing CI is not proof of target-phone compatibility. Do not claim full offline speech generation or device compatibility until the corresponding native adapters and physical-device tests pass.

# Third-party model/runtime notices

## Offline speech recognition
- Runtime: sherpa-onnx Android v1.13.5, Apache-2.0. See `SHERPA-ONNX-APACHE-2.0-LICENSE.txt`.
- Model: multilingual Whisper Tiny INT8 ONNX, sourced from `csukuangfj/sherpa-onnx-whisper-tiny` at revision `65176e2deb88badc814a94058666cadccc29b61c`.
- Original Whisper model project: OpenAI Whisper, MIT. See `OPENAI-WHISPER-MIT-LICENSE.txt`.
- Model files are downloaded by the owner on demand; they are not embedded in the APK. SHA-256 pins are in `OfflineAsrRuntime.kt`.

## Master Brain
- Qwen3.5-2B Q4_K_M is downloaded by the owner on demand from its pinned Hugging Face revision.
- Model licence: Apache-2.0. The model weights are not redistributed in this APK.

## Bengali / multilingual TTS assets
- tiny-swara and Mithi Tiny model assets include their upstream Apache-2.0 licence notices in `assets/tts`.
- Their native Android inference adapters are not yet active; the app does not claim these assets are working offline voices.

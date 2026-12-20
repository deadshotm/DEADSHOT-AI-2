# DEADSHOT Native TTS Adapter Preparation

This is an isolated preparation package, not production app code. It is deliberately outside `app/src/main`, has no Gradle dependency changes, adds no APK assets, and cannot be selected by DEADSHOT at runtime.

## Included

- A shared adapter contract, health states, validated request type and mono PCM output contract.
- Tiny-Swara adapter boundary for Bengali BF/BM.
- Mithi Tiny adapter boundary for 11 advertised languages and Satvik/Charvi.
- Explicit runtime-missing behavior: no fabricated audio and no silent fallback.

## What is not claimed

Neither adapter is operational. The backend interface has no native implementation yet. This package does not add ONNX Runtime, eSpeak-NG, PyTorch, JNI binaries, or model weights to the APK. It does not modify the production TTS engine.

## Integration gate

Only after Run #89 and an explicit decision:
1. Inspect and pin all upstream model files, licenses and SHA-256 values.
2. Implement the Tiny-Swara frontend and ONNX tensor contract; verify phoneme/token parity against upstream Python reference vectors.
3. Implement Mithi's Android preprocessing and execution route; audit the browser ONNX graph contract or convert/port the upstream model with numerical parity tests.
4. Add bounded thread/memory controls for the 6 GB Android device, cancellation, PCM validation, model unload and storage cleanup.
5. Add deterministic Bengali and multilingual golden tests, then run device audio tests.
6. Integrate behind a feature flag only after parity and performance gates pass.

No CI run is triggered by this preparation branch.

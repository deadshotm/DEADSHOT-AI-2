# DEADSHOT Local Audio Intelligence

## Architecture
Phone-hosted, offline-first audio processing for Android 11 / ARM64. Sherpa-ONNX 1.13.5 is the only inference runtime. One shared 16 kHz mono AudioRecord source fans out transient PCM frames to local processors.

## Implemented in this branch
- Existing offline Whisper Tiny INT8 model manager and transcription path retained.
- `OfflineAsrRuntime.transcribeSamples()` accepts captured utterances and does not open a second microphone.
- `DeadshotAudioCaptureService`: explicit owner-started microphone foreground service, persistent notification, 100 ms frames, no raw-audio files and no network calls.
- `AudioCaptureController` and Security-screen Start/Stop controls with runtime RECORD_AUDIO permission request.
- `AudioFrameBus`: one-microphone in-process fan-out.
- `SherpaWakeWordProcessor`: streaming Sherpa KWS adapter configured with inline phrase "deadshot".
- `SherpaSileroVadProcessor`: optional Silero VAD adapter.
- `WakeWordCommandTranscriber`: VAD utterances go to offline Whisper through the shared stream.
- `SherpaEnvironmentalSoundProcessor`: bounded rolling-window AudioSet tagging, background inference executor and per-label cooldown.
- `SherpaWhisperLanguageIdentifier`: optional local language identification using installed Whisper encoder/decoder.
- `AudioContextAnalyzer`: local signal-level context (RMS, peak, zero-crossing and clipping indicators); it does not infer emotion or identity.
- `AudioIntelligenceCoordinator`: resident KWS routing, post-wake command gating and opt-in environmental monitoring.
- Unit tests for shared frame fan-out and energy gate.

## Model provisioning is deliberately separate
The adapters require verified local model files. The repository does not yet ship or automatically install these model packs:
- KWS: Sherpa-ONNX GigaSpeech English mobile Zipformer KWS model (phrase "deadshot").
- Environmental tagging: Sherpa-ONNX Zipformer Small Audio Tagging model and AudioSet labels.
- VAD: Sherpa-ONNX Silero VAD model.
- ASR: existing Whisper Tiny INT8 pack.

Do not download model archives into the APK. Before enabling automatic download, pin the exact upstream release/revision, per-file sizes and SHA-256 values; download resumably into app-private storage, validate archive paths against traversal, verify every extracted file, and retain a minimum free-space reserve. The upstream release API did not expose asset digests for every required archive during this implementation, so no unverifiable hash or download manifest is fabricated.

## Runtime wiring still required
- Construct KWS/VAD/tagging processors from the verified model registry and register the coordinator when the owner enables Audio Mode.
- Wire KWS callback to `coordinator.onWakeWordDetected()`; wire command completion to `coordinator.finishCommand()`.
- Route completed transcripts into the Master Brain with an explicit command/session boundary.
- Route tagged sound events to an owner-configurable local notification/event policy.
- Persist only event metadata if the owner enables Audio History; never persist raw PCM by default.
- Add optional speaker diarization only after selecting and verifying a model pack. Speaker identity enrollment must be explicit opt-in and stored locally.
- Add TTS output/audio playback integration separately; this branch does not claim TTS inference is complete.

## Device and release gates
- CI compile, unit tests, Android lint and APK packaging must pass.
- Install and test on Infinix HOT 11S / Android 11 / 6 GB RAM.
- Measure wake-word false accepts/rejects in quiet, normal and noisy rooms.
- Measure event precision/recall for alarm, knock, dog bark, car horn, siren and glass break on a labeled test set.
- Measure screen-off behavior, OEM battery restrictions, thermal load, CPU and RAM.
- Test microphone permission revocation, incoming calls/audio focus, service stop, process death and device reboot.
- Never claim always-on reliability until physical-device soak testing is complete.

## Resource policy
- Keep only the small KWS model resident during wake-word mode.
- Load ASR on wake; release it after the command.
- Environmental monitoring is explicit opt-in and duty-cycled.
- Do not run Whisper, KWS, Audio Tagging and Qwen concurrently by default.
- Keep PCM transient in RAM; do not upload audio.
- No microphone auto-start at boot and no hidden/background capture.

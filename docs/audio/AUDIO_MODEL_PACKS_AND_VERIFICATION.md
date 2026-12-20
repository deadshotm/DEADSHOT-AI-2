# DEADSHOT Audio Runtime and Model Pack Verification

This document records the code-level runtime state, pinned model provenance and release gates. APK bundling or a green CI job is not proof of real microphone, speech or TTS quality on the target phone.

## Runtime status at a glance

| Component | Model / runtime | Current implementation status |
|---|---|---|
| Wake Word | Sherpa-ONNX streaming KeywordSpotter, English "Deadshot" | Runtime adapter integrated; target-device accuracy and screen-off reliability still need measurement. |
| Speech recognition | Multilingual Whisper Tiny via sherpa-onnx OfflineRecognizer | Runtime adapter integrated; Bangla, English and mixed-language quality still needs target-device evaluation. |
| Voice activity detection | Sherpa-ONNX Silero VAD, 16 kHz | Runtime adapter integrated on a bounded worker; an energy/silence fallback is retained if installation or native VAD fails. |
| TinySwara | Bengali ONNX TTS, BF/BM | Model and frontend files are bundled, but there is no native Android phonemizer/inference adapter yet. It is not a usable TTS engine in DEADSHOT. |
| Mithi Tiny | Multilingual TTS with Satvik/Charvi voices | Model files and browser-demo ONNX assets are bundled, but the Android preprocessing/inference adapter is not integrated. It is not a usable TTS engine in DEADSHOT. |
| Current narration output | Android platform TextToSpeech | Generates WAV only when an exact offline voice is installed and locked for the channel. This does not use TinySwara or Mithi. |

## 1. Wake Word: "Deadshot"

- Runtime: sherpa-onnx 1.13.5 KeywordSpotter, CPU, one thread.
- Upstream model: sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01.
- Language: English only. The trigger phrase is English "Deadshot"; a Bengali wake phrase is not claimed.
- Upstream release asset:
  https://github.com/k2-fsa/sherpa-onnx/releases/download/kws-models/sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01.tar.bz2
- Archive size: 17,626,723 bytes.
- SHA-256: f170013b4716e41b62b9bfd809687c207cef798ef9bc6534d524e17af9b6561a.
- The BPE keyword file is generated in CI from this exact archive's SentencePiece bpe.model using pinned SentencePiece tooling. The output contains only space-separated BPE pieces; its manifest records the original phrase, piece sequence, model archive hash and token-file hash.
- The APK includes the Wake Word model files and generated keyword asset. First activation copies them into app-private storage and verifies the pinned integrity data before constructing the native recognizer.
- Runtime uses the validated keyword file through Sherpa KeywordSpotter.createStream(). Do not pass raw "deadshot" as an inline keyword override; inline keywords also require the model's tokenized format.
- AudioRecord publishes mono 16 kHz frames in 100 ms blocks. Wake inference runs on a dedicated serial worker with a fixed six-frame queue. If the worker falls behind, the oldest pending frame is dropped and the KWS stream is reset before decoding across the gap. Audio capture does not wait for native inference.
- The adapter's threshold is a starting configuration, not a measured accuracy result. Do not claim a reliable wake phrase until positive/negative phrase and target-device tests have passed.

## 2. Whisper Tiny ASR

- Runtime: sherpa-onnx 1.13.5 OfflineRecognizer, CPU, two threads, multilingual Whisper Tiny.
- Immutable upstream revision: 65176e2deb88badc814a94058666cadccc29b61c.
- Model files and pinned integrity:
  - tiny-encoder.int8.onnx: 12,937,772 bytes; SHA-256 d24fb083ae3b1041fc24e97971d60e280c9342201fbb67b0ab428a8b4a51a434.
  - tiny-decoder.int8.onnx: 89,855,401 bytes; SHA-256 d2fece8dd42771f1df975c6c0445770d0c292bf7547c2cae04a6c0cc57540925.
  - tiny-tokens.txt: 816,730 bytes; SHA-256 b34b360dbb493e781e479794586d661700670d65564001f23024971d1f2fa126.
- The files are included in the APK and copied to app-private storage on first opt-in. Each file is checked against exact size and SHA-256 before the model is advertised as installed or used for inference.
- The always-ready path passes captured samples from the existing shared 16 kHz microphone stream to OfflineAsrRuntime.transcribeSamples(). It does not open a second AudioRecord.
- Accepted utterance length is 0.5–15 seconds. The runtime checks available memory before inference and requires at least 768 MiB of currently available RAM. On lower-memory devices it should fail with a visible error rather than force a likely out-of-memory crash.
- The standalone record-and-transcribe path is separate from the always-ready shared-stream pipeline; do not start both microphone owners at once.
- Model installation and successful Kotlin compilation do not prove recognition quality. Bangla, English and mixed Bangla-English utterances must be evaluated on the target phone.

## 3. Silero Voice Activity Detection

- Runtime: sherpa-onnx Vad with the official Silero VAD model at 16 kHz, CPU, one thread.
- Upstream release asset:
  https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx
- File size: 643,854 bytes.
- SHA-256: 9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6.
- The APK includes the pinned model. The installer copies it into app-private storage, verifies byte count and SHA-256, and rechecks the same data before returning a usable model path.
- VAD processing runs on its own bounded serial worker; AudioRecord is not blocked while native VAD code consumes frames. A queue gap resets VAD state. When a speech segment is emitted, VAD pauses and discards stale queued frames while Whisper processes that segment, then resets before listening for the next command.
- Command capture has a 20-second hard timeout. If no usable segment is emitted, VAD is reset and the wake listener is re-armed.
- If the model cannot be installed, the native VAD cannot initialize, or VAD inference fails during a session, DEADSHOT uses the bounded energy/silence segmenter on the same shared microphone stream. It does not silently claim that Silero is still active.
- The Silero and fallback paths still need target-device tests for silence, short speech, long speech, noise, clipped input and command re-arming.

## 4. TinySwara Bengali TTS — not runtime-ready

- Upstream project: Xeven7/tiny-swara.
- Pinned source revision: 9432a340c46249c8acae4ff4b062d46b9cbd1991.
- Recommended model: onnx/tiny-swara-int8.onnx; two fixed voices are published: BF and BM.
- The ONNX model is not a drop-in Sherpa VITS/Matcha/standard TTS model. Its frontend converts Bengali text to IPA with eSpeak NG, applies the TinySwara inventory/fallback rules and code-mixed lexicon, and emits the exact token sequence expected by its custom graph.
- Current CI bundles the model and source/configuration files, but DEADSHOT has not yet integrated an Android-compatible eSpeak NG Bengali frontend and the matching ONNX input/output adapter. BundledTtsAssets can verify and materialize files; it does not synthesize audio.
- AndroidPlatformNarrationEngine intentionally does not select TinySwara. It uses an installed offline Android TTS voice instead.
- Do not label TinySwara as an available voice until native frontend + ONNX inference + WAV validation + Bangla pronunciation tests are implemented.

## 5. Mithi Tiny TTS — not runtime-ready

- Upstream project: Oomni/mithi-tiny.
- Pinned model/config revision: b56ed156bbcbd059bc70985542c01c16ed1d06ef.
- Pinned browser-demo ONNX revision: 7015ece3e202cac76dfb12e1c73bf8225570666a.
- Published model metadata lists 11 Indic languages, including Bengali, and two fixed voices: Satvik and Charvi.
- The current bundle contains upstream weights and compressed ONNX files used by the browser demo. The ONNX files are not a complete Android TTS adapter: model-specific text normalization, tokenizer/phonemizer, graph input/output orchestration, state handling, audio reconstruction and streaming are still required.
- BundledTtsAssets verifies/materializes the files only. No Android Mithi inference engine is registered in DeadshotRuntime or CreatorVoiceoverSkill.
- AndroidPlatformNarrationEngine intentionally does not select Mithi. It uses an installed offline Android TTS voice instead.
- Do not label Mithi as an available voice until a native Android adapter can run the full pipeline, produce valid WAV output, and pass language/voice-specific playback tests.

## 6. Current Android narration fallback

- CreatorVoiceoverSkill uses AndroidPlatformNarrationEngine.
- The engine selects only an installed offline Android TTS voice. It persists the exact engine package, voice name and locale per channel; missing or changed voices are a hard blocker rather than a silent narrator substitution.
- It writes app-private WAV chunks, validates RIFF/WAVE headers, and records file sizes and SHA-256 hashes in a manifest.
- This fallback depends on the TTS voices installed in Android Settings. A user must confirm Bangla and English offline voices exist before narration is considered available. This is separate from both TinySwara and Mithi.

## 7. Storage, privacy and runtime policy

- The app owns one foreground AudioRecord stream at 16 kHz mono. KWS and post-wake VAD/ASR consume copied PCM frames from the same in-process bus.
- A process-wide exclusive AudioRecordOwnership lease is acquired before either the foreground service or standalone Whisper recorder is constructed. The lease stays held until AudioRecord has actually been released, so rapid Stop/Start and manual ASR cannot open overlapping microphone owners.
- Microphone listening remains owner-started with a visible foreground notification and Android microphone permission. No boot receiver starts it automatically.
- Raw PCM frames are transient and are not uploaded or persisted by this pipeline.
- Environment tagging remains separate opt-in functionality; it is not an alarm detector or a guaranteed emergency service.
- Neural processing uses CPU and bounded queues. If a model or native runtime is unavailable, DEADSHOT must show a failure/fallback state rather than claim the feature is ready.
- The phone target is Android 11 with 6 GB RAM. Actual steady-state memory, CPU, temperature, battery use and OEM screen-off behavior must be measured on the target device.

## 8. Release acceptance gates

- **Wake Word:** at least 20 positive "Deadshot" utterances across distances/noise conditions and at least 60 minutes of negative audio. Record false accepts and missed triggers; tune thresholds from those observations.
- **Whisper Tiny:** test Bangla, English and mixed Bangla-English speech at multiple speaking rates. Record examples and observed transcription errors; do not invent an accuracy percentage.
- **Silero VAD:** test silence, keyboard noise, music, short utterances, commands with pauses, 12–15 second utterances and the 20-second no-speech timeout. Verify one completion callback per wake and no stale audio carried into the next command.
- **Fallback:** force a missing/corrupt model, native initialization error and inference error. Confirm the energy/silence fallback still segments commands from the same mic stream.
- **TTS:** TinySwara and Mithi each require native inference tests, Bengali/English pronunciation corpus tests, valid WAV duration/sample-rate/channel checks, audio playback listening and memory/latency measurement. APK asset presence is not a pass.
- **Lifecycle:** test permission revocation, app backgrounding, screen off, Android 11 OEM battery restrictions, owner Stop, service destruction and process restart.
- **Device QA:** record peak/steady RAM, CPU, temperature, battery drain and microphone stability on the Infinix HOT 11S target. A GitHub unit-test pass is not a substitute.

## 9. Run #91 CI finding

Run #91 completed with 249 passing tests and one failure:
DynamicMultiAgentOrchestratorTest.realStatelessSpecialistAdaptersRunAsSeparateConcurrentAgents.

The test constructed real specialist adapter objects from catalogue profiles whose readiness remained SPECIFIED_ONLY. WorkflowOrchestrator correctly blocks those profiles in preflight, so the test's injected model callback never ran and the expected text-only completion was impossible. The correction is to give the test fixtures MODEL_ASSISTED_TEXT_ONLY readiness, matching DeadshotRuntime.runtimeProfiles(), without weakening the production fail-closed readiness gate.

The audio asset-bundling steps in that run succeeded, but the test task failed before APK assembly. Therefore Run #91 did not produce a verified APK and did not verify on-device audio behavior. No replacement CI run is started as part of this repair branch.

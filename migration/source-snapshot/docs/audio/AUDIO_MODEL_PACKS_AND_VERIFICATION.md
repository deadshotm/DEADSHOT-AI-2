# DEADSHOT Audio Model Pack — pinned acquisition plan

This file is the source-of-truth for model selection. Model weights are downloaded on demand to app-private storage; they are never bundled into the APK.

## 1. Wake word: "Deadshot"

- Runtime: sherpa-onnx 1.13.5 `KeywordSpotter` (CPU, one thread).
- Upstream model: `sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01`.
- Language: English only. The trigger phrase is English "Deadshot"; Bengali wake phrases are not claimed.
- Upstream release asset:
  `https://github.com/k2-fsa/sherpa-onnx/releases/download/kws-models/sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01.tar.bz2`
- Archive size: 17,626,723 bytes.
- SHA-256: `f170013b4716e41b62b9bfd809687c207cef798ef9bc6534d524e17af9b6561a`.
- Provenance: upstream release asset and release checksum, independently recorded by the mirror at
  `https://huggingface.co/ipsilondev/sherpa-onnx-kws-zipformer`.
- Keep only INT8 encoder, standard decoder, INT8 joiner, tokens and BPE support files. Do not retain test WAVs or FP32 duplicates.
- Before shipping the installer, verify the downloaded archive hash, safe-extract into a temporary directory (reject absolute paths, '..', symlinks and unexpected expansion), verify the extracted files against the upstream model manifest, then atomically promote the model directory.
- The keyword phrase is generated during CI from this exact archive's `bpe.model` using pinned SentencePiece tooling; the output contains only space-separated BPE pieces, as required by Sherpa's English BPE mode. The manifest records the original phrase `DEADSHOT` and the exact piece sequence.
- CI bundles only the tiny generated keyword text and a provenance manifest into the APK; the tokenizer model is not bundled. At install time the app verifies that the manifest's archive hash and token-file hash match the downloaded model, then atomically replaces the upstream sample `keywords.txt`.
- Runtime uses the validated keyword file through Sherpa `KeywordSpotter.createStream()`. Do not pass plain "deadshot" as an inline keyword override; inline keywords use the same tokenized text format.
- The KWS adapter remains disabled unless the installed keyword file matches the manifest's `DEADSHOT` phrase and exact BPE piece list, passes token-vocabulary checks, and matches the recorded SHA-256. Generated configuration is not proof of wake-word accuracy; positive/negative phrase tests and target-device false-accept evaluation remain release gates.

## 2. Environmental sound tagging

- Runtime: sherpa-onnx 1.13.5 `AudioTagging`, CPU, one thread.
- Model: `sherpa-onnx-zipformer-small-audio-tagging-2024-04-15/model.int8.onnx`.
- Model size: 27,038,066 bytes.
- Model SHA-256: `69304b8a1b96bbe6b7d16c24079f0732c65faf3568a14cb82a8238c709afe76c`.
- Labels: `class_labels_indices.csv`, 14.7 kB, from the same upstream model repository.
- Model URL:
  `https://huggingface.co/k2-fsa/sherpa-onnx-zipformer-small-audio-tagging-2024-04-15/resolve/c24f9d0fdf7d0b8c0c4f9733aa0cac51fda10c95/model.int8.onnx`
- Labels URL:
  `https://huggingface.co/k2-fsa/sherpa-onnx-zipformer-small-audio-tagging-2024-04-15/resolve/c24f9d0fdf7d0b8c0c4f9733aa0cac51fda10c95/class_labels_indices.csv`
- Pin both files to the same immutable repository commit. Do not use a moving `main` URL.
- Expected event labels include Dog/Bark, Baby cry, Vehicle horn, Siren, Doorbell, Knock, Glass and Breaking. Detection is probabilistic AudioSet tagging, not a guaranteed alarm system.
- Do not enable event alerts until per-device thresholds and false-positive tests have been run.

## 3. Voice activity detection

- Runtime: sherpa-onnx `Vad` with the official Silero VAD model at 16 kHz, CPU, one thread.
- Upstream release asset:
  `https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx`
- File size: 643,854 bytes.
- SHA-256: `9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6`.
- The file and digest are pinned in `AudioModelPackCatalog.sileroVad`. The owner explicitly downloads it from Security; the installer verifies the byte count and SHA-256, stages the file privately, and checks it again before exposing a usable model path.
- When installed and verified, post-wake voice commands are segmented by Silero VAD from the existing shared 16 kHz microphone stream before Whisper transcription. No second microphone or duplicate capture service is created.
- Command capture has a 20-second hard timeout. If no complete speech segment is produced, the VAD is reset and the wake listener is re-armed. If Silero is absent or fails, the bounded energy/silence gate remains the fallback.
- Model installation and CI verification do not prove speech segmentation accuracy. Positive, negative, short-speech, long-speech, noise and silence tests remain mandatory on the target device.

## 4. Storage and runtime policy

- All model downloads are explicit owner actions, resumable where supported, hash-verified and stored under app-private files.
- No model weights in APK; no background or boot-time microphone activation.
- One AudioRecord stream only. Resident KWS is the only always-on neural model; ASR and tagging are loaded on demand.
- Environmental monitoring is a separate opt-in setting.
- No raw PCM persistence or upload by default.
- If memory headroom is low, do not load ASR/tagging; return a clear status and keep the wake listener only if it remains within budget.

## 5. Acceptance criteria

- KWS: verify at least 20 positive "Deadshot" utterances across quiet/noisy distances and at least 60 minutes negative audio; record false accepts and missed triggers. Thresholds are tuned from results, not guessed.
- ASR: test Bangla, English and mixed Bangla-English utterances; report word error observations, not an unsupported accuracy percentage.
- Audio tagging: use labeled samples for alarm, knock, dog bark, horn, siren, doorbell and glass break; report precision/recall per class.
- Lifecycle: test permission revoke, app background, screen-off, Android 11 OEM battery restrictions, stop action and process death.
- Device QA: record peak/steady RAM, CPU, temperature and battery drain on the target Infinix HOT 11S.
- CI success is not equivalent to device validation.

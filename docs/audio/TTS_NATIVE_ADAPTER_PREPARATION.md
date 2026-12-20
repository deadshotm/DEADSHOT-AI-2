# Native TTS Adapter Preparation — Tiny-Swara and Mithi Tiny

Status: preparation only; not wired into the APK and not part of Run #89.

## Why the adapters are separate

The current APK bundles model assets and verifies their manifest, but the active narration implementation is Android platform TextToSpeech. This preparation branch creates a stable adapter boundary without adding a runtime dependency, increasing APK size, or changing the active narrator.

## Tiny-Swara: Bengali-first route

Pinned model revision in the current asset bundler: `Xeven7/tiny-swara@9432a340c46249c8acae4ff4b062d46b9cbd1991`.

Required execution pipeline:

1. Normalize Bengali Unicode and segment text into sentences.
2. Run the Bengali-patched Tiny-Swara frontend, including `espeak-ng -v bn --ipa`; for supported code-mixed English words, use the model lexicon and `en-us` phonemization exactly as the upstream frontend does.
3. Map phonemes, punctuation, BOS/EOS and word separators using the pinned `config.json`, `inventory.json`, `lexicon.json` and fallback rules.
4. Run the pinned INT8 ONNX model with an Android-compatible ONNX Runtime CPU execution provider. Tensor names, ranks, dtypes and dynamic dimensions must be read from the exact pinned graph before coding the JNI boundary.
5. Reproduce the model's source-filter waveform synthesis; do not treat raw ONNX outputs as PCM.
6. Return validated 24 kHz mono PCM for BF or BM; stream sentence-sized chunks and support cancellation/unload.

The model card documents a 4.5M-parameter, approximately 8.24 MiB INT8 graph, 77 phoneme tokens, two Bengali voices and 24 kHz mono output. The published 103 ms graph time is measured on a desktop-class test setup with two CPU threads; it is not a guaranteed Infinix HOT 11S benchmark. Phonemization time is additional.

## Mithi Tiny: multilingual route

Pinned source revisions in the current asset bundler:
- Main model repository: `Oomni/mithi-tiny@b56ed156bbcbd059bc70985542c01c16ed1d06ef`
- Browser ONNX asset revision: `7015ece3e202cac76dfb12e1c73bf8225570666a`

The upstream Python path uses `run.py`, PyTorch and safetensors. The packaged ONNX files are identified upstream as browser-demo assets. They must not be assumed to be a drop-in Android graph.

Required execution pipeline:

1. Inspect `run.py`, model config, character map, sentence normalizer, tokenizer and safetensors layer definitions at the pinned revision.
2. Audit every ONNX graph's inputs, outputs, operators/opset, dynamic shapes, state/cache flow and tokenizer compatibility.
3. Choose one route after audit: (a) port the verified graph pipeline to Android ONNX Runtime, or (b) export/convert the source model to a supported Android graph, or (c) implement a native CPU runtime. Preserve exact preprocessing and numerical parity.
4. Support the advertised language set only where normalization/tokenization is verified: bn, en, hi, gu, kn, ml, mr, or, pa, ta, te.
5. Support Satvik and Charvi voices, sentence-by-sentence generation, cancellation, model unload and validated 24 kHz mono output.

## Device constraints and runtime policy

Target device: Android 11, arm64-v8a, 6 GB RAM. Keep both engines on-demand and mutually exclusive by default. Never load both models or their runtime libraries at once. Start with 1–2 CPU threads, bounded input lengths and sentence-level PCM buffers; measure actual peak PSS, latency and thermals on the target phone before tuning. Release ONNX sessions, native buffers and temporary files after each job. Keep model data in the verified app-private directory. No root, cloud fallback or hidden network download.

## Acceptance gates before production wiring

- Reproducible upstream-reference vectors for Bengali, punctuation, numerals, code-mixed English and every supported Mithi language.
- Token ID parity for Tiny-Swara and text/token parity for Mithi.
- Deterministic PCM header/rate/channel checks and non-silent audio checks.
- Cancellation during preprocessing, inference and PCM delivery.
- Permission-free offline synthesis after model install; no network-only voice substitution.
- Peak RAM, CPU thread count, cold-start, warm-start, 10-minute session, thermal and storage cleanup measurements on the Infinix HOT 11S.
- Model/license/source revision and checksums retained in the asset manifest and diagnostics.

## Current status

- Adapter contracts and two adapter boundaries are prepared in `prototype/tts-native-adapters`.
- Native backends, eSpeak-NG Android build, ONNX Runtime integration and numerical parity tests are not implemented.
- Production APK and active TTS engine remain unchanged.
- This branch is excluded from the workflow's push triggers; no GitHub Actions run is started.

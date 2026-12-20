# Latest upgrade candidate — PR #20

The following supersedes older status statements below where they conflict.

- **Home UI:** a new reference-led Home screen and neon Home / History / Studio / Security rail are implemented in the upgrade branch. The backdrop is a Compose vector approximation; exact background artwork is not yet packaged.
- **Orb:** the old 128×213 Orb bitmap is no longer the active Orb. A native Compose metallic spiral with independently animated rings, core glow and distinct listening/thinking/speaking/error profiles is implemented. Audio-amplitude synchronisation and physical-device frame-rate validation are still pending.
- **Master Brain:** local Qwen3.5-2B text GGUF is the only model the owner downloads. The Q8_0 vision projector is bundled in the APK and copied to private storage with SHA-256 verification.
- **Online provider:** optional Gemini text support replaces duplicate Qwen Cloud Brain configuration. API keys are encrypted with Android Keystore; personal-data transfer remains opt-in. No second cloud vision provider is required.
- **Voice:** KWS model files, Whisper Tiny ASR and Silero VAD are being packaged in the APK and copied to private storage with hash checks on first explicit Always-Ready activation. Microphone access is permission- and consent-gated. Native Tiny-Swara/Mithi Tiny inference adapters are not complete; system Android TTS remains the active speech-output fallback.
- **Vision:** the engine is included, but screen capture remains one-shot and requires explicit Android MediaProjection consent. Continuous hidden screen capture is not implemented.
- **Creator Studio:** topic/script/planning functions work as planning adapters only. A real local timeline, animated scene renderer, preview pipeline and MP4 export engine do not exist yet; the UI now marks rendering BLOCKED instead of implying a render.
- **Build/security:** version metadata, network-state permission and backup policy are updated. The candidate must pass current CI and Android 11 device tests before merge or release.

# DEADSHOT AI implementation status

Status is based on source inspection and GitHub Actions evidence, not roadmap labels alone.
Last reviewed: 2026-12-19. PR #20 (`upgrade/ui-orb-engine`) is an open draft candidate; its CI and physical-device gates are tracked separately.

## Partial work completed in this integration

- Android CI detects compileSdk, minSdk, targetSdk, optional Build Tools, NDK and CMake versions from the imported Gradle project and installs only the declared components.
- CI checks that the native CMake Android platform agrees with minSdk.
- CI checks the launcher activity and protected AccessibilityService declaration, and validates the service XML.
- The Creator Delivery Packager accepts only real, already-rendered media, requires one MP4 documentary, exactly three MP4 Shorts, one UTF-8 metadata TXT and either three or five image thumbnails. It validates MP4 signatures, media compatibility, 2K dimensions, archive entries, entry lengths and the generated ZIP checksum.
- Packaging uses an attempt-specific temporary file so it cannot delete an unrelated owner file named `<archive>.part`.
- Creator History uses unique atomic-write temporary files and refuses to overwrite an existing encrypted record if it cannot authenticate/decrypt it; regression tests cover both cases.
- The selected Logo #4 remains the app identity asset. The old low-resolution Orb #10 bitmap is superseded by a native Compose spiral Orb with runtime-driven IDLE, LISTENING, THINKING, PROCESSING, SPEAKING and ERROR states; CI checks the replacement.
- The latest owner-approved Home reference supersedes the previous Home #6 / Orb #10 combination: hooded sentinel, large icy-blue moon, futuristic side city, central metallic spiral Orb, Tap to Talk and Home / History / Studio / Security navigation. The current Home background is a native Compose approximation; the screenshot itself is not used as wallpaper. Pixel-identical background artwork remains a separate asset task.
- Creator History encrypts project records and snapshots, bounds retained projects/versions, and provides save, archive, restore, soft delete, permanent delete and version restore. It stores text workflow artefacts, not rendered video assets.
- Creator Studio now writes each completed/blocked/failed/approval-pending workflow step into the encrypted project record, so History retains the latest completed checkpoint if the app process is interrupted. Automatic workflow resumption and durable background execution are still not implemented.

## Screen vision integration readiness — 2026-12-19

- The source now includes the owner-consented one-shot MediaProjection foreground service and Security preview/discard/action UI.
- Local Qwen image inference is wired through the pinned llama.cpp `mtmd` path. Its Q8_0 vision projector is bundled in the APK; the owner downloads only the text GGUF Master Brain. The app copies and verifies the projector locally; no second model download or cloud vision provider is required.
- Optional Gemini cloud text support uses an Android Keystore-encrypted API key and explicit personal-data opt-in. Screen capture and image analysis remain one-shot, owner-triggered and local-Qwen-only; no automatic cloud image upload is exposed.
- Privacy-routing and screen-vision provider unit tests are present. Android CI and physical Android 11 / Infinix HOT 11S checks are still required for this combined Audio + Vision branch.
- No continuous/background screen capture or automatic cloud upload is implemented.

## Audio integration readiness — 2026-12-19

- The shared audio path is present in source: the owner-started microphone foreground service publishes one 16 kHz mono stream to AudioFrameBus; DeadshotRuntime supplies the service's AudioIntelligenceSessionFactory; the factory constructs the coordinator and routes post-wake Whisper transcripts and opted-in AudioSet events to the Master Brain.
- Chat observes AudioUiStateStore through Compose state. Security observes the same microphone recorder state through AudioCaptureController.activeState, so the UI is based on recorder activation rather than a screen-local "start requested" flag.
- The service starts only after explicit first-run consent and Android microphone permission. The selected Always-Ready preference is persisted and re-arms the foreground service when the app is next launched; no boot receiver is used, and raw PCM is not persisted or uploaded.
- CI downloads the checksum-pinned KWS archive once, uses pinned SentencePiece tooling to generate the exact DEADSHOT BPE phrase, and extracts the required KWS ONNX network files into the APK with a per-file SHA-256 manifest. The runtime verifies the extracted wake model against this manifest during first activation.
- At install time the app verifies the archive hash, token-file hash, generated keyword-file hash, BPE vocabulary membership, and exact agreement between the manifest's original DEADSHOT phrase, its BPE piece list and the keyword file before atomically replacing the upstream sample keyword file. Existing verified model packs can receive the generated phrase without redownloading model weights. The KWS factory remains disabled unless these checks pass.
- The processor uses KeywordSpotter.createStream() so the validated keyword file is used. It does not pass plain "deadshot" as an inline override because Sherpa's inline keyword format also expects tokenized text. CI generation and structural checks do not replace real positive/negative phrase tests or device-level false-accept evaluation.
- Whisper Tiny ASR and Silero VAD are now bundled in the APK with pinned file sizes/SHA-256 manifests. On first owner-approved Always-Ready activation, the app copies Wake Word, Whisper and Silero assets to app-private storage and verifies them; no separate voice-model download is required. A 20-second command timeout returns the coordinator to wake listening. Positive/negative voice tests and target-device validation are still required.
- The AudioSet installer and processor exist, but environmental monitoring still depends on the service factory/session prerequisites and owner opt-in. No detection precision/recall or target-device resource claims are made yet.

## Voice-to-Phone Control integration — 2026-12-19

- The post-wake voice transcript path now checks an exact English/Bengali allowlist for BACK, HOME, RECENTS, NOTIFICATIONS, QUICK_SETTINGS and owner-requested screen inspection.
- Allowlisted navigation commands call only the existing no-root Accessibility global actions, and only while the owner-enabled Accessibility service is connected.
- Screen inspection reads only the current foreground accessibility tree after an exact post-wake request. Its text is submitted to the local provider with CONFIDENTIAL sensitivity; it is not sent through the optional cloud route.
- Unlisted, multi-action and destructive phrases are not executed by this command path; they continue to the normal conversational Master Brain.
- Parser regression tests cover supported phrases and rejection of unlisted/destructive phrases. CI and physical Android 11 target-device testing are still required; this integration is not yet release-verified.

## Implemented but not yet proven on the target phone

- Local Qwen llama.cpp runtime, resumable model download and SHA-256 verification.
- Offline Whisper Tiny ASR bundled-asset installation/verification and utterance recording; concurrent model access is serialized. The old individual ASR download control is removed.
- Android AccessibilityService declaration and owner-controlled service settings.
- Encrypted project history and native Android UI.
- Native arm64-v8a packaging and compact TTS model asset delivery.

CI success is not physical-device validation. Installation, permission flows, thermal behaviour, memory headroom and OEM-specific Accessibility compatibility remain unverified on the Infinix HOT 11S / Android 11.

## Text/planning adapters versus production engines

The backend specialist catalogue and orchestration protocol do not by themselves provide media production. Fourteen specialists are registered as bounded model-assisted text/planning adapters. The research specialist is separately marked as an integrated-but-not-device-verified connector: it retrieves public bibliographic metadata from Crossref and Europe PMC only; it is not general-web research and does not independently verify every source claim.

The following remain production integrations until the corresponding engine exists and passes tests: native Bengali/English TTS, voice-profile selection and direction, audio mixing/mastering, timeline generation, motion-graphics rendering, FFmpeg/Remotion export, visual coverage and narration-sync analysis, asset licensing verification, YouTube analytics access, competitor monitoring and publishing/channel-management connectors.

The final ZIP packager does not render videos. It only packages verified inputs once all requested assets already exist.

## Remaining release gates

1. Merge the reconciled CI and integration changes only after current-head CI passes.
2. Run the full Android unit tests, native build, APK asset/hash verification and inspect the resulting APK payload.
3. Install on the physical Android 11 target phone and verify app launch, accessibility permission, storage use and memory behaviour.
4. Test on-device Qwen load/unload, Bengali/English prompts, interruption recovery and OOM handling.
5. Test bundled Whisper/Wake Word/Silero asset integrity, microphone grant/denial, Bengali/English transcription, wake-word false accepts and cleanup.
6. Implement and validate native TTS adapters; bundled TTS model files are not an active engine by themselves.
7. Build real narration, music/SFX, timeline, motion graphics, preview, QC and render engines.
8. Add general web/source verification, asset-rights checks, channel analytics and other provider connections with clear consent and provenance.
9. Validate the complete creator pipeline end-to-end and verify the exact final ZIP contents on-device.

No feature is release-complete solely because a profile, prompt, checklist or placeholder adapter exists.

# DEADSHOT AI — Phase 1: Personal AI Assistant / Jarvis Foundation

**Status:** Consolidated implementation candidate — awaiting CI and target-device acceptance  
**Target device:** Infinix HOT 11S (X6812), Android 11, 6 GB RAM, 128 GB storage, no root  
**Release rule:** No capability is marked ready until its real engine, permission state, health check and representative end-to-end test pass.

## Goal

Stabilize the single-APK personal assistant before expanding the Content Creation Studio. Preserve all existing Creator/Content Studio code and APIs; defer new Creator features during this phase except fixes required to keep the repository building.

## Workstreams

1. **Build and project integrity**
   - Fix the current Kotlin test compilation failure.
   - Keep source snapshot integrity and migration backups valid.
   - Establish repeatable unit-test, lint, APK assembly and package-inventory gates.
2. **Master Brain and model lifecycle**
   - Verify one shared Qwen runtime and provider routing.
   - Verify the bundled Qwen text model installation, SHA-256, atomic recovery, RAM preflight and low-storage handling. No vision projector is part of the approved Master Brain; screen reading stays Android OCR + Accessibility.
   - Keep vision projector lazy-loaded and release native resources after vision work.
3. **Voice and wake interaction**
   - Verify wake-word, VAD, ASR and Bengali/English TTS assets and runtime adapters.
   - Test microphone permission, foreground-service behavior, interruption and recovery.
   - Keep one primary voice profile; do not claim offline voice capability unless the actual engine passes.
4. **Jarvis conversation and task planning**
   - Verify chat → structured task → skill registry → execution → validated result.
   - Add durable job state/checkpoints and bounded cancellation/retry where missing.
   - Ensure the model cannot self-authorize or bypass sensitive-action approval.
5. **No-root phone control**
   - Audit Accessibility and supported Android APIs on Android 11.
   - Verify real action results, capability diagnostics and explicit owner approval for sensitive actions.
   - Respect secure-window, OEM and Android platform limitations.
6. **Screen understanding / Vision**
   - Require explicit owner request and Android screen-capture consent.
   - Verify screenshot/vision path, temporary-file cleanup, RAM checks and projector unload.
   - Do not scrape or upload screen content in the background.
7. **Memory and personal context**
   - Verify encrypted local storage, retrieval, project scoping, export and deletion behavior.
   - Keep secrets out of logs; destructive/permanent deletion requires confirmation.
8. **First-run readiness and resilience**
   - Provide truthful Ready / Permission required / Needs setup / Offline / Failed states.
   - Test process death, background restrictions, battery optimization guidance and recovery.
9. **Real-device acceptance**
   - Install the exact candidate APK on the target phone.
   - Test offline first launch, local inference, voice, wake word, screen understanding, phone actions, memory, low-memory behavior, thermal behavior and long-session stability.

## Release gates

- Gate A: source integrity, unit tests, lint and debug APK build pass.
- Gate B: APK contents, model/voice assets, hashes, ABI and permissions are inspected.
- Gate C: app installs and passes first-run self-test on the target device.
- Gate D: each claimed Phase 1 capability passes a documented real-device test.
- Gate E: only then begin Phase 2 Creator/Content Studio expansion.

## Scope boundaries

- One APK, one shared Master Brain, modular skills.
- Offline core first; online providers remain optional and separately authorized.
- No root requirement.
- Sensitive/destructive actions require owner approval.
- Vision and other high-memory components load on demand and release resources afterward.
- Preserve Content Studio implementation; do not delete or rewrite it during Phase 1.
- APK build success alone is not proof of device readiness.


## Consolidated implementation candidate (source-level status)

- **General Jarvis task journal:** Added a bounded (50-entry), Android-Keystore AES-GCM encrypted journal to the shared TaskOrchestrator path. A RUNNING record is written before a skill executes; if that write fails, execution is blocked. A task left RUNNING after process death is surfaced in History for manual owner review and is never automatically replayed. Sensitive-action approval remains enforced by ActionRiskPolicy.
- **Memory portability:** Added a passphrase-protected portable backup format using PBKDF2-HMAC-SHA256 (310,000 iterations) and AES-256-GCM. History now exposes encrypted export, validated merge restore and explicitly confirmed replace restore. Restore validates the full payload before changing local memory. Plaintext export is not provided. The owner must retain the passphrase; it cannot be recovered by the app.
- **Narration truth-in-advertising:** Current narration uses an installed Android offline TTS voice and locks the selected narrator per channel. Bengali/English availability depends on the device's installed offline voices. Tiny-Swara requires an eSpeak-NG Bengali frontend, tokenizer and source-filter waveform adapter; Mithi Tiny requires Android preprocessing/inference beyond its browser-demo ONNX graphs. Neither is currently wired to narration and neither may be advertised as active.
- **Existing Creator history:** Project-scoped workflow checkpoint/history remains separate from the new general Jarvis task journal; neither should be confused with the other.
- **No-root device control and screen understanding:** Existing exact command allowlist and explicit owner-requested screen paths remain bounded by Android permissions and secure-window restrictions. This is not universal app control.
- **Automated checks added:** Unit coverage for task journal execution boundaries and encrypted memory backup round-trip, wrong passphrase, and invalid inputs.

## Acceptance still required

CI can validate compilation, unit tests, lint and APK packaging. It cannot prove microphone/wake-word behavior, installed Bengali/English voice availability, accessibility actions, MediaProjection consent, OEM background survival, thermal throttling, or 6 GB RAM stability. These remain mandatory manual tests on the Infinix HOT 11S before Phase 2 is authorized.


## Run #88 failure analysis and consolidated repair work

- **Run #88:** GitHub Actions run `50617095144` failed in the combined `testDebugUnitTest lintDebug assembleDebug` Gradle step. The job log confirms `compileDebugKotlin`, `compileDebugUnitTestKotlin`, `testDebugUnitTest` and the native CMake build completed before `lintDebug` failed. Lint reported 3 errors, 58 warnings and 4 hints. The first reported blocker is `MissingPermission` at `DeadshotAudioCaptureService.kt` where `AudioRecord` was constructed. The service checked microphone permission in `onStartCommand`, but Lint requires a point-of-use check in the method that creates and operates the recorder. Because `lintDebug` failed, the workflow did not reach verified APK discovery, payload/hash verification or APK artifact upload.
- **Source repair:** `startCapture()` now checks `RECORD_AUDIO` immediately before recorder initialization, the capture thread checks again before recording and before each blocking read, and permission revocation is handled as a capture failure with cleanup. The Android permission is never bypassed.
- **Workflow approval/resume:** the chat flow now supports the explicit owner command `APPROVE SAVED CREATOR WORKFLOW <project-id> STEP <step-id>`. It only accepts a saved project currently paused for approval, verifies that the named step exists and that its action kind requires approval, and passes approval for that exact step only. Successful prior steps remain checkpointed and are not rerun. A unit test covers pause → explicit approval → resume → downstream continuation.
- **Narration status diagnostics:** the Security screen now distinguishes bundled TTS assets from executable voices. Tiny-Swara and Mithi are explicitly shown as bundled but not active; current narration still uses an installed Android offline TTS voice. This prevents an asset-packaging success from being misrepresented as native inference integration.
- **CI policy:** these changes are being staged on a non-triggering repair branch. No new Actions run has been started.

## Follow-up implementation notes after Run #88 audit

- Provider exhaustion diagnostics use a testable provider-ID formatter.
- CI is configured to run unit tests, Android lint and debug APK assembly together.
- **Still open and not to be marked complete:** Tiny-Swara native Android runtime (Bengali eSpeak-NG/IPA frontend, vocabulary mapping, ONNX Runtime integration and source-filter waveform synthesis); Mithi Tiny native Android preprocessing/inference adapter (the upstream safetensors/Python pipeline and browser-demo ONNX graphs are not a drop-in Android TTS runtime); device-level voice selection and audio-quality checks; broader first-run diagnostics; and physical-device acceptance.
- The workflow approval/resume path is now command-driven and per-step. A dedicated visual approval button/panel is still not implemented.
- CI success cannot replace manual acceptance on the Infinix HOT 11S: offline Qwen inference, Bengali/English speech, wake-word false-positive/false-negative behavior, microphone permission revocation, Accessibility actions, MediaProjection, process death, OEM background limits, low-memory recovery, thermal behavior and long-session stability. The bundled Qwen startup path is code-integrated and hash-checked; actual native load/inference on this device remains unverified.
- Phase 2 remains blocked until Phase 1 candidate review and explicit owner approval.

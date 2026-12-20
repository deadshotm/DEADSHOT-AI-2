# DEADSHOT AI — Android 11 Device Acceptance Test

**Target:** Infinix HOT 11S, Android 11, ARM64, 6 GB RAM, no root  
**Candidate:** `main` — core integration merge `f804e8b65a54d83909bad52b233ba7c2fc652e86`  
**Build evidence:** Source-equivalent CI run #742 passed unit tests, Android build, APK assembly and APK payload/hash verification. The main-branch validation run was queued when this document was updated. GitHub Actions artifact storage quota prevented publishing the APK.  
**Purpose:** Collect physical-device evidence required before DEADSHOT is considered release-ready and before local Motion Studio implementation advances.

> CI success is not a device pass. Physical Android 11 validation remains outstanding.

## Before installing

Record:
- Device model shown in Settings → About phone.
- Android version and build number.
- Free internal storage.
- Battery percentage and whether the phone is cool/at room temperature.
- Existing DEADSHOT app version and whether any projects need backup.

Use only the supplied CI debug build for this test. This is not a production-signed release. Keep the phone connected to a trusted Wi-Fi network for model downloads. Do not install unverified APKs from other sources.

## Test result format

For every test, record one of:
- **PASS** — completed exactly as described.
- **FAIL** — did not complete or produced the wrong result.
- **BLOCKED** — cannot test because a prerequisite, permission, account or provider is unavailable.
- **NOT RUN** — deliberately not tested.

For failures, include the exact screen/message, approximate time, app logs if available, and whether the issue is repeatable. Do not include API keys, private screen contents or personal documents in shared logs.

## A. Install and basic stability

1. Install/upgrade the CI APK.
2. Launch DEADSHOT; confirm it opens without a crash.
3. Navigate Chat, Security, Vision and Creator/History areas.
4. Background the app and return; confirm it remains stable.
5. Force-stop and relaunch; confirm saved project/history data remains.
6. Check Settings → Apps → DEADSHOT → Permissions and verify permissions are not granted unexpectedly.

Pass criteria: no launch crash, no corrupted navigation, no hidden microphone/screen capture, and no unexpected permission prompts.

## B. Wake word and microphone

1. Grant microphone permission only when prompted by an owner-started action.
2. Complete 20 positive wake-word attempts using the configured English “Deadshot” phrase in a quiet room. Record accepts/misses.
3. Complete 20 negative attempts using similar-sounding words/ordinary conversation. Record false accepts.
4. Start a command after wake word; verify listening state and command completion.
5. Deny microphone permission, restart the feature, and verify a clear permission error instead of a false “listening” state.
6. Turn microphone permission off in Android settings and repeat.
7. Confirm no raw PCM microphone recording is saved in project history or ordinary app files.

Pass criteria: the displayed microphone state matches actual permission/recorder state; failures are clear; no unrequested microphone operation occurs. Report accuracy, do not invent a pass percentage.

## C. VAD and offline speech recognition

Run each case at least three times:
- Quiet room with a short Bengali command.
- Quiet room with a short English command.
- Long speech near the configured capture limit.
- Background TV/noise.
- Silence after wake word.
- Speech interrupted by silence and resumed.
- User cancels during capture.
- Network disabled after the required offline model is installed.

Verify:
- Speech segments are bounded; no unbounded microphone capture.
- Short segments, errors and timeouts reset the VAD and re-arm wake listening.
- If the optional VAD pack is absent, the documented fallback is used.
- Whisper readiness is shown only after all required files pass verification.
- Offline transcription works without internet after model installation.

Record model pack version, installed file sizes/hashes as surfaced by the app, and test outcome.

## D. Local Master Brain model lifecycle

1. Check the model download screen shows correct size and available storage.
2. Start a user-initiated Qwen download.
3. Pause/cancel and resume if the UI supports it.
4. Confirm hash validation is performed before the model becomes selectable.
5. Load the model and run short Bengali and English prompts.
6. Exit the conversation and unload the model if the app offers this control.
7. Check that the app surfaces a recoverable error if RAM/storage is insufficient; do not repeatedly retry an out-of-memory load.

Pass criteria: model weights are on-demand, verified, and not downloaded automatically. Record peak observed memory if Android exposes it; do not infer performance from CI.

## E. One-shot screen vision and privacy routing

1. Open Vision and start a screen capture explicitly.
2. Accept MediaProjection consent.
3. Verify a captured frame is shown in preview and can be discarded.
4. Cancel the Android system consent prompt and verify no capture is treated as successful.
5. Select local analysis; confirm the local model/projector prerequisites are shown.
6. Run local analysis while network is disabled; verify no cloud fallback.
7. Do not test cloud transfer until a supported provider, encrypted key and explicit personal-data transfer option are configured.
8. If cloud is configured, confirm cloud analysis requires a separate CLOUD_ONLY action and explicit opt-in. Do not send confidential or private screen content.
9. Discard the capture and navigate away; verify the preview is no longer available for reuse.

Pass criteria: no continuous/background capture, no automatic cloud fallback, and no false success after cancellation/discard.

## F. Creator History regression

Using a disposable test project:
1. Save the project.
2. Create a new version.
3. Archive it.
4. Restore it.
5. Soft-delete it.
6. Recover/restore it if supported.
7. Permanently delete only the disposable test project.
8. Verify version restore returns the selected version and does not overwrite unrelated projects.

Pass criteria: each action has clear confirmation and the correct persisted state. Never use an important project for the permanent-delete test.

## G. Orb and UI state

Trigger Listening, Thinking, Speaking and Error states. Verify each state has its distinct motion profile and that the Orb does not remain stuck in an incorrect state after cancellation, permission failure or process restart.

## H. Resource and thermal behavior

1. Start with a cool device and record battery/free storage.
2. Run short chat and voice tests.
3. Load/unload the local LLM once.
4. Run a few repeated voice interactions.
5. Monitor Android Settings → Battery and App info for unusual battery drain or crashes.
6. Stop the test if the phone becomes uncomfortably hot, repeatedly kills the app, or shows low-storage warnings.
7. Record available RAM/storage before and after, temperature if the device exposes it, battery change, and any background restriction.

Do not run long stress tests on a hot device. A short successful test does not prove sustained stability.

## Evidence record

Copy and complete:

| Field | Result |
|---|---|
| Device model | |
| Android/build | |
| App version/build fingerprint | |
| Available storage before/after | |
| A. Install/basic stability | |
| B. Wake word: positive accepts / 20 | |
| B. Wake word: false accepts / 20 | |
| B. Microphone permission/error handling | |
| C. VAD quiet/noise/long/interrupted tests | |
| C. Offline Whisper | |
| D. Qwen download/hash/load/unload | |
| E. Screen capture consent/cancel/preview/discard | |
| E. Local-only no-network routing | |
| E. Cloud explicit opt-in (only if configured) | |
| F. Save/archive/restore/delete/version history | |
| G. Orb state transitions | |
| H. Battery/RAM/thermal observations | |
| Crashes or logs | |
| Overall result | |

## Gate decision

- Any crash, privacy-routing failure, background capture, false permission state, data loss or hash-integrity failure is a **FAIL** and must be fixed before proceeding.
- A provider/account unavailable for an optional test is **BLOCKED**, not PASS.
- Only after all critical cases pass and evidence is recorded should the main-branch release-readiness gate be considered satisfied. CI or emulator results must not replace this physical-device evidence.
- CI or emulator results must not be substituted for this physical-device record.

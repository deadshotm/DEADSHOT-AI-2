# DEADSHOT AI — Phase 1: Personal AI Assistant / Jarvis Foundation

**Status:** Active implementation phase  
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
   - Verify bundled text model/projector installation, SHA-256, atomic recovery and low-storage handling.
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

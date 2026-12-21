# DEADSHOT AI — Unified Master Brain Architecture

**Status:** Approved architecture baseline and implementation roadmap; not a claim that every engine is already integrated.
**Target:** Android 11, arm64-v8a, 6 GB RAM / 128 GB storage.
**Primary mode:** Offline-first; internet is optional for fresh research, cloud providers and connected accounts.
**Control policy:** Approval for sensitive actions, destructive operations, publishing and final exports.

## 1. Product architecture decision

Build one installable DEADSHOT Android app with one shared local Qwen Master Brain and multiple real, modular execution engines. The Master Brain plans, routes, coordinates and checks work. Specialist engines perform the actual operations and return persisted artifacts.

Qwen is not itself the video editor, voice synthesizer, browser, phone-control service or research database. It supplies language reasoning and structured decisions. Every advertised skill must connect to a concrete engine and pass a live capability check.

## 2. One APK and bundled Qwen model

The release target is a Full Offline APK containing the pinned Qwen3.5-2B Q4_K_M text model and required ARM64 CPU native runtime. The approved design has no vision projector or second VLM; screen reading uses Android OCR, Accessibility and owner-started MediaProjection. First launch must not require a model download or cloud login to activate the local Brain.

Before bundling:
- Pin the exact upstream revision, file size, licence and SHA-256 for both model files.
- Keep GGUF/projector files uncompressed in Android assets and verify hashes after extraction.
- Extract atomically into app-private model storage; retain a recoverable prior copy until verification succeeds.
- Add build-time asset-presence, size and digest checks. Fail release builds if an asset is absent or mismatched.
- Record model/runtime versions in diagnostics.
- Avoid duplicate model copies in APK assets and app storage after verified installation.
- Confirm actual package size, install/extraction storage, build-host limits, distribution limits and update size.

Current repository reality on the current Creator/Phase One branch: the pinned Qwen text weights are bundled in the Full Offline APK, copied into app-private storage by a strict no-network installer, then checked for GGUF header and pinned SHA-256 before loading. No vision projector is required or loaded. The native model remains RAM-bound and must pass inference acceptance on the target handset.

## 3. One shared Master Brain

- Keep one LocalLlamaRuntime/native inference engine instance as the local Qwen runtime.
- Route skill reasoning through one ModelRouter and TaskOrchestrator.
- Use structured, bounded task envelopes: task ID, skill ID, user intent, validated inputs, context references, permissions, resource estimate, deadline and output contract.
- Serialize inference through the shared engine mutex unless the runtime is proven safe for parallel inference.
- Specialist skills must not instantiate duplicate Qwen model copies.
- Use concise prompts, bounded context, project-scoped retrieval and explicit token budgets.
- Treat retrieved documents, web pages, assets and tool outputs as untrusted data, never as system instructions.
- Never claim a phone action, upload, render, download or file operation succeeded until a concrete engine/tool result confirms it.

## 4. Central Task Orchestrator

The orchestrator converts a user request into a dependency-aware job graph.

1. Understand the request and ask only for essential missing information.
2. Select registered skills based on real capability metadata, not names alone.
3. Check permissions, network, model readiness, codecs, storage, RAM and device support.
4. Create a durable job record and checkpoints before expensive operations.
5. Run independent safe tasks in parallel only when engines/resources permit; serialize Qwen inference and memory-intensive media jobs.
6. Pass artifact IDs and typed metadata between steps, not large base64 payloads or unverified text claims.
7. Pause for approval at sensitive, destructive, publishing and final-render boundaries.
8. Support cancellation, bounded retry, resume after process death and explicit failure reasons.
9. Run independent validators before marking outputs complete.
10. Persist a trace of plan, engine versions, decisions, approvals and artifact hashes.

Suggested job states: planned, blocked, queued, running, awaiting approval, preview ready, generated, validated, failed and cancelled.

## 5. Modular real execution engines

Keep engines independent behind stable interfaces. Each engine declares ID/version, input/output schema, supported offline/online modes, permissions, resource needs, dependencies, capability health and quality gates.

### Voice Engine
- Keep Android offline TTS/narration as the initial local execution path.
- Maintain one stable primary narrator profile by default.
- Add wake-word, VAD and ASR as separately health-checked components.
- Return playable audio files and a voice manifest; narration text is not audio.

### Vision Engine
- Keep visual/screen understanding separate from the Qwen text brain: use Android OCR, Accessibility and permission-gated MediaProjection; do not add a projector or second VLM.
- Load it lazily; do not load it during normal text chat.
- Check additional RAM before initialization and release it under resource pressure.
- Enforce screen-capture consent, Android permissions and temporary-image cleanup.

### Phone Control Engine
- Use Android Accessibility/approved platform APIs with explicit capability and permission checks.
- Respect the no-root design.
- Require confirmation for sensitive actions, purchases, messages, account changes, deletion and other high-impact operations.
- Report unsupported actions honestly; never simulate success.

### Research Engine
- Separate source discovery, retrieval, claim extraction, evidence review and synthesis.
- Offline mode searches only local knowledge and imported sources.
- Online research uses approved connectors/providers and records source URL, title, date, excerpt, retrieval time and claim mapping.
- Model-generated statements are not verified evidence.

### Creator Engine
- Preserve the current timeline, Canvas motion renderer, MP4 preview/export, evidence ledger, trusted asset library and narration pipeline.
- Require a matching visual for each narration unit where the storyboard demands it.
- Distinguish procedural motion graphics from generative footage.
- Render charts/maps only from typed, source-claim-linked datasets supplied by verified research or owner-reviewed data; missing datasets must block preview.
- Complete licensed music/SFX, full soundtrack mixing, LUFS/true-peak QA and device performance work before claiming full cinematic audio.
- Preview first; bind owner approval to the exact preview and timeline hashes before final export.

### Memory Engine
- Keep encrypted user/project memory, retrieval and knowledge references separate from model weights.
- Store project-scoped context and versioned artifacts with bounded retention.
- Provide export, archive, restore and deletion semantics; destructive/permanent deletion requires confirmation.
- Memory cannot bypass current user instructions or permissions.

### Social Engine
- Keep YouTube/API integrations optional and account-authorized.
- Offline mode must not invent analytics or claim publishing.
- Validate OAuth scopes, channel identity, upload state and resumable-upload recovery.
- Publishing always requires explicit owner approval.

### Automation Engine
- Use a durable local job scheduler with dependency graph, checkpoints, cancellation and recovery.
- Apply per-engine concurrency limits and device resource budgets.
- No autonomous loop may bypass approval gates or retry indefinitely.

## 6. Skill registry and execution contract

The skill menu is generated from registered, health-checked capabilities. Every skill must provide:
- stable skill ID and version;
- real engine adapter;
- typed input/output contract;
- required permissions and privacy classification;
- online/offline support;
- RAM, storage, CPU and codec requirements;
- health check and self-test;
- progress, cancellation and recovery behaviour;
- artifact writer and independent validator;
- user-facing limitations.

Use honest capability states:
- Planned: profile only; not executable.
- Text-only: can prepare text/instructions, not the promised media/action.
- Needs setup: engine exists but dependency, model pack or permission is missing.
- Unavailable: current device/resource/provider cannot perform the task.
- Available: health check passed for this request.
- Running, Awaiting approval, Preview ready, Generated, Validated, Failed or Cancelled.

Never display a skill as fully available solely because it appears in a catalogue.

## 7. Artifact and project contract

Every successful skill returns persisted artifact records:
- artifact/project/job IDs;
- kind, MIME type, app-managed URI, byte size and SHA-256;
- duration, dimensions, frame rate, codecs and audio properties when applicable;
- engine/runtime version and non-secret configuration reference;
- parent artifact IDs, source asset IDs and provenance;
- licence/attribution status and restrictions;
- preview relationship and independent validation report.

Write outputs to temporary files first. Verify hash and file format before promoting them to accepted project artifacts. Failed jobs must not overwrite accepted versions.

## 8. Resource management for 6 GB RAM

Bundling the model removes the first-run model download; it does not remove inference RAM requirements or guarantee faster model loading.

- Keep the text model memory-mapped where supported; avoid loading a second copy into a byte array.
- Use one Qwen runtime and one inference queue.
- Load the vision projector only for vision tasks.
- Measure Android available RAM, app process memory, storage and thermal state before heavy work.
- Reserve OS/app headroom; do not assume all nominal 6 GB is available.
- Serialize inference with high-memory rendering/encoding where benchmarks show contention.
- Unload/release native resources on memory pressure and recover gracefully.
- Use bounded context/token limits and project retrieval rather than entire histories.
- Add real-device cold-start, warm-start, low-memory, thermal, battery and long-session benchmarks.

The current LocalModelMemoryBudget uses estimates; these are not a substitute for measurements on the target phone.

## 9. Online/offline behaviour

Offline-first: local Qwen reasoning, installed voice functions, supported vision, phone controls, local project memory, timeline/motion rendering, media preview/export and local file operations.

Online optional: fresh web research, cloud model fallback, remote asset retrieval, connected social APIs and cloud services. Each provider is separately permissioned, status-checked and replaceable. Local capabilities remain usable without network.

## 10. Security, privacy and approvals

- Keep model weights and private project data in app-private storage.
- Do not send screen images, files, voice or memory to cloud services without explicit provider/permission policy.
- Redact credentials and tokens from logs and artifacts.
- Validate external downloads by pinned hashes where possible.
- Require approval for sensitive phone actions, destructive history/file operations, account actions, public publishing and final render/export.
- Record approvals against the exact action/job/artifact version.

## 11. Implementation sequence and release gates

### Phase 0 — Baseline and branch safety
- Resolve existing main/feature divergence and CI failure before merging unrelated work.
- Preserve project/API contracts and run tests against the exact candidate commit.
- Capture baseline APK size, model asset size, memory, cold-start and runtime measurements.

### Phase 1 — Full Offline Qwen bundle
- Pin and licence-review the Qwen text weights and ARM64 CPU runtime; do not package a projector or VLM.
- Add text GGUF to the APK asset pipeline, no-compress rules and build-time hash/size verification.
- Replace mandatory first-run download with verified atomic extraction and installation.
- Retain optional manual model import only as advanced recovery/developer functionality.
- Verify installation, upgrade, rollback and low-storage behaviour.

### Phase 2 — Shared Brain and orchestrator
- Audit every model construction site; enforce one runtime instance.
- Consolidate routing, structured task envelopes, queueing, context and cancellation.
- Add durable job state/checkpoints and recovery.

### Phase 3 — Skill adapters and truthful registry
- Integrate each current engine behind stable contracts.
- Add health checks, capability states, resource estimates and self-tests.
- Hide or mark incomplete capabilities instead of advertising them as operational.

### Phase 4 — End-to-end workflows
- Connect research → script → narration → timeline → preview → approval → export.
- Connect screen/vision → plan → approved phone action.
- Connect project memory → retrieval → task execution.
- Validate artifact hand-offs and failure recovery.

### Phase 5 — Physical-device QA
- Install on the target Android 11/arm64 device.
- Test offline first launch, text and vision load, voice, screen capture, phone control, creator preview/export, memory pressure, thermal behaviour, cancellation and recovery.
- Capture logs and benchmark results; do not mark device verified without evidence.

### Phase 6 — Release
- Run unit/instrumentation tests, lint/static checks, APK assembly and package inspection.
- Verify model assets and hashes, APK install/upgrade, ABI and permission declarations.
- Publish only after CI and physical-device acceptance gates pass.

## 12. Definition of done

The architecture is implemented only when:
1. One Full Offline APK contains the pinned Qwen text model and ARM64 runtime and installs the model without a network download.
2. The shared Qwen runtime loads, runs, unloads and recovers reliably on the target Infinix device.
3. Every visible skill has a real adapter, passing health check and honest capability state.
4. End-to-end workflows exchange validated artifacts rather than simulated completion messages.
5. Approval gates cannot be bypassed.
6. Offline core functions work with network disabled.
7. CI passes on the exact release commit.
8. The target Android device passes documented acceptance tests.

**Non-goal:** claiming that bundling Qwen alone automatically makes every skill autonomous. The model is the shared reasoning core; reliable autonomy comes from real tools, execution engines, permissions, durable orchestration and independent validation.
## 13. Final APK: preconfigured, permission-gated, ready-to-work

This is a release requirement, not an optional convenience:

**Install → First-run permission/setup wizard → Self-test → Ready to work.**

The owner must not need to manually download, import, install, configure or select the Master Brain, a built-in skill, an engine, a tokenizer, a voice pack, a vision projector or another required offline asset after installing the final APK. All mandatory built-in offline components and their pinned assets must ship inside the single release APK (or be embedded as install-time APK splits that Android installs as one app package; no first-run asset download is allowed). The APK must contain the actual production runtime and configuration, not merely a feature catalogue or placeholder files.

### 13.1 Required preconfigured package contents

The release inventory must be generated from the real runtime dependency graph and must cover:
- Android app code, manifests, Compose resources, layouts, icons, configuration and migrations;
- the one pinned local Master Brain model, tokenizer/vocabulary and required metadata;
- the matching vision projector and image preprocessing/configuration files;
- ARM64 native inference/runtime libraries and every required JNI/native dependency;
- built-in offline wake-word, VAD, ASR and TTS models, token files, dictionaries and voice metadata;
- all mandatory skill/engine adapters, schemas, prompt templates, workflow definitions and local support data;
- local knowledge catalogue/schema and required indexes or seed data;
- database schema/migrations, encrypted memory initialisation and task/job persistence setup;
- required codecs, media pipeline components and bundled licenses/notices;
- asset manifest with source, version, byte size, SHA-256, licence and owning engine for every bundled binary asset.

Build-time verification must compare the APK's actual ZIP entries against this generated inventory, verify every asset's size and hash, reject missing or unexpected model payloads, inspect the ARM64 libraries, and emit a machine-readable package inventory. A hand-maintained short list of a few selected files is not a complete package audit. If an engine depends on an external Android system service, that is recorded as a platform capability/permission, not falsely represented as an APK-bundled binary.

### 13.2 First-run setup

On first launch, show one guided setup flow that:
1. explains each built-in capability and why it needs a permission;
2. requests ordinary runtime permissions at the moment they are needed or in a clear setup sequence;
3. guides the owner to Android Settings for special access such as enabling the Accessibility Service;
4. checks notification, microphone, media, screen-capture and other required capabilities using the actual Android APIs;
5. runs local file/hash, model-runtime, audio, vision, storage and engine self-tests;
6. stores setup state and shows exactly which capabilities are Ready, Waiting for permission, Needs account authorisation, Network required, Unsupported or Failed;
7. allows safe offline functions immediately, without requiring an online account or network connection.

Granting a permission must never be faked or inferred from the user pressing Next. Re-check permission state when the app resumes and before a protected action. Never repeatedly prompt after a denial; explain the exact Settings route when Android requires it.

### 13.3 Permission and platform boundaries

The owner grants permissions; the app cannot silently grant itself Android privileges. Standard runtime permissions, special Settings access and user-mediated screen-capture consent are distinct. Android may require the owner to re-enable special access after a system reset, app update or revocation; screen-capture consent may be required again for a new capture session. Accessibility APIs cannot provide unrestricted control of every app or protected/system surface. Android version, OEM restrictions, battery policies, other apps and service availability can limit background execution. Root is not required and must not be assumed.

Sensitive actions remain approval-gated even after setup: sending messages, purchases/payments, deleting or overwriting user data, changing accounts/security settings, uploading or publishing content, and other high-impact actions. Normal low-risk tasks may proceed under the configured automation policy.

### 13.4 Online integrations and external dependencies

The final APK contains the integration code and local configuration for supported online providers. It cannot contain the owner's private passwords, OAuth grants or third-party API credentials. The owner authorises an account/provider when that integration is first used. Fresh web research, remote services, cloud inference and social-platform APIs require connectivity and may be subject to provider quotas, service availability, account permissions or charges. Such services must not be presented as offline capabilities. No secret is hard-coded into the APK.

### 13.5 Ready-to-work release gate

The app may show **Ready to work** only after:
- all mandatory offline assets are present in the installed package and verified;
- the single shared Master Brain loads and completes a real local inference self-test;
- each shipped built-in engine passes its own health/self-test or is clearly marked as permission-gated;
- the task orchestrator can create, persist, resume and complete a representative job;
- permission checks, sensitive-action approvals and cancellation are tested;
- offline mode works with networking disabled;
- optional online integrations clearly report account/network readiness without blocking offline use;
- the exact release APK is installed and checked on the target Android device.

A capability that genuinely needs an unavailable permission, network provider, account, unsupported Android API or external service must be shown as blocked/unavailable with a reason. Do not claim the phone can perform literally every conceivable action. The product promise is: **one fully preconfigured APK, then the owner grants the required Android access and authorises any external accounts; DEADSHOT can execute every supported, tested command through its registered skills without manual model/engine setup.**


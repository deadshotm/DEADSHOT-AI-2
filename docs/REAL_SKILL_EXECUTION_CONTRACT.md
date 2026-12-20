# DEADSHOT AI — Real Skill Execution Contract

**Status:** Required implementation contract; not a claim that all listed engines are already integrated.  
**Applies to:** Every backend skill exposed through the DEADSHOT Master Brain, skill registry, workflow planner or user-facing skill menu.

## 1. Product promise

A skill is usable only when selecting it causes a real, observable operation and produces its declared output. A model-generated plan, prompt, recommendation or textual description is not a media file and must never be presented as one.

The skill menu must be generated from runtime capability registration, not from the design catalogue alone. Planned capabilities may be inspected, but must be marked **Planned / Not available** and cannot be launched as if operational.

## 2. Required execution layers

Every executable skill has all of the following:

1. **Skill profile:** stable ID, display name, purpose, input/output schema, permission and privacy class, resource needs, supported modes, limitations and quality gates.
2. **Engine adapter:** a concrete local Android implementation (Kotlin/native library, Android OS media API or a verified on-device model). Text-only model assistance is not a media engine.
3. **Capability/health check:** reports whether the local adapter, model pack, required codec and device capability are installed and able to execute the requested operation now.
4. **Job runner:** validates inputs, creates a durable local job, reports progress, supports cancellation and retries only when idempotency is proven.
5. **Artifact writer:** writes actual output files to app-managed project storage and records MIME type, byte size, duration/dimensions/codec where relevant, content hash, provenance, parent artifacts and licence/attribution.
6. **Independent validator:** opens/probes the actual artifact and checks the declared output contract. An engine success response alone is not enough.
7. **Master Brain integration:** the task planner discovers the skill's real capabilities, passes structured inputs, receives artifact IDs and routes outputs to the next skill.
8. **User interface:** shows real state, progress, preview, file location, warnings and errors. Preview and owner approval precede final render/export.

A skill is **Available** only when its adapter is registered and its health check passes. It is **Generated** only when an actual output artifact exists. It is **Validated** only after independent validation. It is **Device Verified** only after testing on the target physical device.

## 3. Capability state machine

Use distinct states; do not collapse them into one green “ready” badge:

- **Planned:** catalogue/profile exists; no executable adapter.
- **Text-only:** can generate text/plans/prompts; cannot produce the declared media.
- **Needs setup:** local adapter exists but requires an on-device model pack, local dependency or Android permission.
- **Unavailable:** health check fails, dependency/model pack is absent, codec is unsupported, resources are insufficient or a licence disallows the task.
- **Available:** health check passes and the requested capability is supported on this device.
- **Queued / Running / Cancelling:** a real local job exists and is being processed.
- **Preview ready:** an actual preview artifact has passed basic validation.
- **Awaiting approval:** owner approval is required before final render, destructive deletion or any separately authorized sensitive action.
- **Generated:** the actual final output file exists.
- **Validated:** independent quality gates passed.
- **Failed / Cancelled / Blocked:** terminal result with a clear reason and recovery guidance.

Do not show an adapter as Available when its health check has not run.

## 4. Real artifact contract

Every successful job returns one or more persisted artifacts, not just a text message.

Minimum fields:
- stable `artifact_id`, `project_id`, `job_id`;
- `kind`, `mime_type`, `file_uri` within app-managed storage;
- `byte_size`, `sha256`, `created_at`;
- `duration_ms`, `width`, `height`, `frame_rate`, `video_codec`, `audio_codec`, `sample_rate`, `channels` where relevant;
- `engine_id`, `engine_version` and configuration reference (never secrets);
- `parent_artifact_ids`, `source_asset_ids`, `prompt/settings reference`;
- rights/licence/attribution record and restrictions;
- validation report and preview relationship.

Files are first written to a temporary/quarantine location. They become accepted project artifacts only after hash and format validation. Failed outputs must not overwrite accepted versions.

## 5. Skill-to-real-engine mapping

| User-facing capability | Required local execution | Output proving it worked |
|---|---|---|
| Documentary Research | Approved source retrieval and a claim-level evidence ledger; source retrieval may use internet, but no hosted AI inference is required | Source records, retrieved passages/URLs, dated claim ledger |
| Scriptwriter / Story Architect | Local Master Brain with project research inputs | Versioned script, timing and claim references |
| Storyboard / Visual Director | Scene DSL plus local vector renderer and/or owner-imported licensed assets | Actual rendered scene assets plus shot manifest |
| AI Video Generation | Not a first-release promise; only a compact on-device model after measured device acceptance | Decodable generated moving video, model metadata and hash |
| Motion Graphics / Kinetic Typography | Kotlin/Canvas/OpenGL ES renderer | Timed rendered frames/overlay or timeline composition and preview |
| 3D Environment / Animation | Optional Filament-based local module after benchmark | Saved scene specification plus rendered preview/video |
| Sound Designer | Local multitrack PCM audio graph and Android audio codecs | Separate narration/music/SFX stems and final mix |
| Voice Director / Voiceover | Actual offline Android TTS adapter and voice profile | Playable WAV files, manifest and stable primary narrator identity |
| Professional Video Editor | Editable local timeline and MediaCodec/MediaMuxer export | Timeline, preview MP4 and final MP4 |
| VFX / Compositing | Local 2D compositing graph; advanced effects are staged and capability-gated | Rendered composite and editable effect graph |
| Thumbnail Designer | Local graphics renderer or owner-provided source assets | Actual PNG/JPEG thumbnail files |
| Copyright Auditor | Asset provenance and local rights-policy checker | Asset-rights register, attribution and blocking report |
| Documentary QA | Independent source/media/audio/video validation | Reproducible QA report with evidence references |
| YouTube Analytics | Not available offline without an explicitly authorized data import; no simulated metrics | Imported/verified metrics with period, source and denominator |
| Project Archivist | Existing encrypted history/version store | Persisted versions, restore test and deletion audit |
| Workflow Orchestrator | Durable local dependency-aware job scheduler | Job graph, task states, checkpoint and recovery log |

## 6. Current repository reality (feature-branch audit)

The current feature branch has progressed beyond the original baseline. The following distinctions must remain visible:

- `CreatorVoiceoverSkill` calls `AndroidPlatformNarrationEngine` and writes actual offline WAV narration chunks plus a manifest. Target-device voice quality and lifecycle still require physical-device verification.
- `research_verification` has a live Crossref/Europe PMC scholarly metadata connector and a reviewed evidence ledger. It is not full general-web research or automatic proof that a claim is true.
- `CreatorTimelineMaterializerSkill`, `CreatorTimelineCanvasRenderer`, `CreatorMp4PreviewPipeline` and `CreatorMp4ExportPipeline` now provide editable timeline generation, procedural animated graphics/kinetic typography, review MP4, and approval-gated H.264/AAC export. They do not generate photorealistic footage.
- `CreatorTrustedAssetLibrary` and the Android frame provider support owner-imported assets with hash/provenance and licence records. Chart/map clips remain data-required placeholders until structured verified datasets are added.
- `CreatorSoundDesignerSkill` produces a peak-mastered narration-only PCM WAV from verified narration. Licensed music/ambience/SFX acquisition, full soundtrack mixing, LUFS/true-peak mastering and associated rights automation are not complete.
- The YouTube Data API v3 / Analytics API v2 adapter covers channel/video/comment reads, replies/moderation, metadata, visibility/scheduling, playlists, resumable upload, thumbnails and analytics. Google Identity Android OAuth is wired to the Security screen; the session and encrypted publish-job journal are bound into the runtime. This is not yet a complete YouTube Studio: the interactive channel/comment/publish dashboard, WorkManager orchestration, durable upload-session recovery and end-to-end account/device validation remain incomplete.
- Most other specialist profiles are still registered through `ModelAssistedSpecialistSkill`, which is text/planning assistance and not a substitute for each named production engine. The workflow orchestrator correctly blocks missing or blueprint-only adapters.
- The final ZIP packager packages files that already exist; it does not generate them.

Never mark a text-only specialist as an operational production engine, and never describe an API adapter as a completed user workflow until its dashboard, approval path, persistence and real-account tests are connected.

## 7. Local-only dependency and model-pack policy

All production computation and rendering covered by this contract must happen on the Android device. Do not add a remote GPU worker, hosted rendering endpoint, cloud AI inference, desktop process, companion server or paid API as a required dependency.

Before enabling a local module, show:
- exact local library/model/codec and version;
- download size and storage required, if it is an optional model pack;
- measured RAM/thermal/battery requirements and current device readiness;
- whether the operation needs an Android permission;
- licence and attribution obligations;
- cancellation, cleanup, cache and recovery policy.

Model packs are on-demand, hash-verified and removable. Do not bundle large weights in the APK. Do not attempt to load desktop GPU models into phone RAM. If a requested capability cannot run locally within device budgets, show **Unavailable on this device**; do not route it to a cloud service or invent a completion.

Source-material retrieval may use internet only when the owner enables it. It is not permission to upload project scripts, private files, screen captures, voice recordings or generated media to a third-party AI service.

## 8. End-to-end acceptance scenarios

### Scenario A — voiceover

Input: an approved narration script.  
Expected: actual WAV chunks and manifest, fixed primary narrator for the run, non-zero file size, correct language metadata and successful playback. Invalid/empty audio fails.

### Scenario B — motion graphics

Input: validated scene specification, narration phrase timing and a style preset.  
Expected: actual rendered frames/video with legible typography, correct alpha/timing where applicable and a playable preview. A storyboard paragraph is not a rendered graphic.

### Scenario C — optional 3D

Input: scene specification, asset references and camera path.  
Expected: saved editable scene specification plus a rendered preview/video on a device that passes the module's capability benchmark. A generated scene description is not a 3D environment.

### Scenario D — sound design

Input: narration stem, owner-imported or otherwise locally available licensed music and SFX.  
Expected: separate stems, actual multitrack mix, measured loudness/peak, no clipping and sync check. A suggested music list is not a mix.

### Scenario E — final edit

Input: validated shots, audio stems, graphics and an editable timeline.  
Expected: owner preview, approval, 2K-or-lower final MP4, valid video/audio streams, duration and sync checks, QC report and delivery manifest.

### Scenario F — failure and recovery

Simulate insufficient RAM/storage, unsupported encoder, thermal pressure, cancellation, corrupt output and app/process restart. The job must fail or pause truthfully, retain previous accepted artifacts, offer retry only when safe and resume from a verified checkpoint.

## 9. Release acceptance gate

A skill is enabled for ordinary use only after:
1. A real local adapter is registered in the production composition root.
2. Its requested capability health check passes on the target device.
3. Unit/contract tests cover valid, invalid, cancellation and failure paths.
4. An integration test produces a real artifact.
5. Independent validation checks the artifact and writes evidence.
6. The workflow orchestrator can consume its artifact output.
7. Privacy, rights, local model-pack and owner-approval behavior is tested.
8. The UI shows the true readiness state and lets the owner preview the output.
9. The relevant Android 11 / target-device test passes for device-side behavior.

A planned capability may be visible in the catalogue, but must be disabled with a truthful reason until all required gates pass. No mock output, placeholder file, fabricated progress, fake provider response or model self-rating may satisfy this contract.

# DEADSHOT Motion Studio — Local Documentary Engine Plan

**Prepared:** 2026-12-19  
**Architecture decision:** One local Android engine, one APK, one Master Brain.  
**Target:** Infinix HOT 11S class device, Android 11 / ARM64 / 6 GB RAM / 128 GB storage / no root.  
**Budget:** Free-first; no paid API, remote GPU, hosted renderer, cloud inference or external worker is required or assumed.  
**Status:** Design and implementation plan only. No Motion Studio renderer is claimed to exist yet.

## 1. Executive decision

Replace the previous nine-engine / remote-worker topology with one product-level engine:

**DEADSHOT MOTION STUDIO**

It is one engine with internal modules, not nine separate apps or nine disconnected "skills". The Master Brain remains the coordinator and creative director. Motion Studio converts approved scripts, evidence, narration, assets and structured scene plans into an editable timeline, a real preview MP4 and a validated final MP4.

The first target is a documentary-specific, deterministic motion-graphics and editing engine. It is not a promise of local text-to-video diffusion or photorealistic generated footage. The device is suitable for carefully budgeted 2D motion, typography, diagrams, compositing, audio mixing and hardware-assisted video encoding. Heavy generative video models are not a realistic baseline for this 6 GB phone.

All inference and media rendering in this plan run on the phone. Source retrieval may use internet only as retrieval of source material when the owner enables it; it must not silently route prompts, media or rendering to a hosted AI service.

## 2. What "better than Claude Motion" means

Claude Motion's official documentation describes code-generated animations made from text, charts, shapes and images; the animation can be edited at the detail level and exported as MP4 or GIF. It explicitly does not use a video-generation model and does not create realistic footage or people.

DEADSHOT should aim to exceed Claude Motion **for long-form documentary production**, not claim universal superiority. The target advantages are:

1. Script-to-claim-to-scene-to-frame traceability, with evidence and uncertainty attached to factual visuals.
2. A genuine multi-scene, multi-track timeline rather than a single animation artifact.
3. Narration-aware scene timing, phrase-synchronized typography/captions and one consistent primary narrator.
4. Documentary visual systems: cinematic titles, scientific diagrams, animated maps, timelines, orbital models, comparisons, cutaways, labels and source cards.
5. Reusable camera moves, keyframes, easing curves, transitions, parallax and controlled particle layers.
6. Separate narration, music, ambience and SFX stems with a real mix and measurable audio QC.
7. Scene-level editing and regeneration without rebuilding unrelated scenes.
8. Landscape and vertical adaptation from the same project, including safe zones and intentional re-layout rather than a blind crop.
9. Preview approval, final 2K-or-lower export, independent validation, project history and the requested delivery package.
10. Resource-aware rendering, checkpoint/resume, cancellation and recovery designed for Android.

These are target capabilities, not current claims. Superiority must be demonstrated with the same sample brief and a measured comparison. DEADSHOT is not expected to outperform Claude at photorealistic footage generation; neither system's code-driven animation capability should be misrepresented as AI-generated live-action video.

## 3. Preserve, supersede and remove

### Preserve existing working foundations

- Master Brain, local model integration and skill registry.
- Existing offline Android TTS WAV-generation adapter and its manifest/hash validation.
- Existing limited Crossref / Europe PMC research connector, with its limits clearly stated.
- Encrypted project history: save, archive, restore, soft delete, permanent delete and version restore.
- Existing final-delivery packager, to be connected only after actual media artifacts exist.
- Existing MP4 metadata probe, to be expanded into an independent media validator.
- Script, story and storyboard text specialists as planning assistants, not as render engines.

### Supersede the old design

- Retire the previous nine-engine topology as the target architecture.
- Retire remote Blender, Natron, ComfyUI, hosted Remotion or remote GPU workers as required production dependencies.
- Do not require n8n, a desktop computer, a second phone, a server or a paid provider.
- Do not expose 13 text-only adapters as if they were 13 operational media engines. The future UI should show one Motion Studio with honest module-level availability.

### Do not delete these code paths

There is no complete old video-generation or motion-rendering engine in the audited integration branch to uninstall. The old architecture is a roadmap, not a functioning runtime engine. Deleting the text-only specialist adapter wholesale would also break useful planning behavior. Keep stable skill IDs during migration and route them to real engine adapters only when those adapters are implemented and tested.

## 4. Target architecture

```text
DEADSHOT MASTER BRAIN (local)
        |
        v
MOTION STUDIO DIRECTOR
  - project brief and owner intent
  - capability / resource preflight
  - structured task graph
  - approval and cancellation
        |
        v
DOCUMENTARY INTELLIGENCE
  - claim / evidence ledger
  - story and script versions
  - scene and shot plans
  - narration timing map
        |
        v
MOTION STUDIO CORE
  - Scene DSL + editable timeline
  - 2D / 2.5D graphics renderer
  - typography and caption renderer
  - asset and continuity manager
  - audio mixer
  - Android video encoder / muxer
        |
        v
PREVIEW -> OWNER APPROVAL -> FINAL RENDER
        |
        v
INDEPENDENT QC -> ARTIFACT HISTORY -> DELIVERY PACKAGER
```

Internal modules:

### A. Motion Studio Director

Converts an owner-approved brief into a validated, dependency-aware production graph. It selects only capabilities that have registered adapters and passing health checks. It handles resource checks, job priority, cancellation, checkpoints, retry safety and status reporting. The Master Brain may prepare the plan, but the renderer must receive typed, validated inputs rather than a free-form prompt.

### B. Documentary Evidence and Story Layer

Stores source records and a claim ledger. Every material factual statement receives a stable claim ID, source reference, relevant passage/page or timestamp where available, publication date, event date, evidence status, uncertainty note and review state. A diagram or caption that presents a factual number must point to the claim/data record that supports it. Creative reconstruction must be labelled as illustrative, not presented as documentary footage.

The current Crossref / Europe PMC connector is only a limited scholarly metadata source. General source retrieval and independent claim verification remain separate work and must not be claimed complete yet.

### C. Scene DSL and Timeline

Use a versioned, typed scene specification rather than model-generated executable code.

A scene contains:
- stable scene and shot IDs;
- duration in integer frames with a rational frame-rate/timebase;
- canvas size and safe-area profile;
- background, imported assets and vector layers;
- text, font reference, layout, hierarchy and animation;
- transforms, keyframes, easing, masks and blend modes;
- camera/parallax instructions;
- narration phrase references and audio cue references;
- factual claim IDs and asset rights/provenance IDs;
- transition-in/out, accessibility notes and validation rules.

Timeline tracks:
- background / footage;
- vector and scientific graphics;
- kinetic typography / captions;
- overlays / particles / effects;
- narration;
- music;
- ambience;
- sound effects;
- source cards and end credits.

A timeline is editable project data. A rendered MP4 is an output artifact, not the source of truth.

### D. Local 2D / 2.5D Renderer

Initial implementation:
- Kotlin drawing primitives and text layout for deterministic vector graphics.
- Android Canvas for the first renderer and editor overlays.
- OpenGL ES / EGL surface rendering for GPU-assisted composition and frame streaming when the device capability check passes.
- Procedural paths, shapes, masks, gradients, camera moves, parallax, particles and transition templates.
- Render one frame at a time or in bounded batches; do not allocate or retain a full film's frames as bitmaps.

The renderer must be deterministic from a saved scene specification and renderer version. A scene can be regenerated without changing unrelated scene IDs or timeline positions.

### E. Audio Studio

Start with the existing offline Android TTS WAV adapter. Keep one primary narrator identity throughout a project; secondary voices are exceptional and need a story reason.

Add a real local audio graph:
- separate narration, music, ambience and SFX tracks;
- trim, gain, fades, automation and ducking;
- streaming PCM mixing rather than loading entire long stems into RAM;
- peak/clipping checks, silence/gap checks and loudness reporting;
- AAC export through Android media codecs, plus WAV stem retention where practical.

Do not claim word-level synchronization from TTS chunk boundaries alone. Begin with script phrase / chunk timing, add local ASR alignment where feasible, record alignment confidence and permit owner correction.

### F. Android Video Export

Preferred first export path:
- Android MediaCodec for hardware encoder/decoder capability discovery and H.264/AAC encoding.
- Surface/EGL frame submission to the encoder for continuous rendering.
- Android MediaMuxer for MP4 stream muxing.
- Actual device codec preflight, output validation and fallback reporting.

Target profiles:
- landscape documentary: 1920x1080, 30 fps;
- vertical Shorts: 1080x1920, 30 fps;
- hard maximum: 2560x1440 landscape-equivalent 2K; never 4K.
- 1440p is enabled only after target-device codec, thermal, duration and storage benchmarks pass. Never silently downgrade a requested export; show a clear block or ask for approval to use a lower profile.

Use a low-resolution proxy for preview. Preserve the exact edit and timing between preview and final output. Do not use a still-image slideshow as a substitute for motion rendering.

FFmpeg is not a mandatory dependency for the first release. Add it only if a real codec/filter requirement cannot be met by Android's media stack, after binary-size, ARM64, compatibility and LGPL/GPL obligations are reviewed.

### G. Optional Local 3D Extension

3D is a later extension, not a dependency of the first usable Motion Studio. Evaluate Filament only after the 2D renderer works. It supports Android rendering through OpenGL ES 3.0+ or Vulkan, but its use on the target phone still requires a measured scene benchmark.

Initial 3D scope should be constrained scientific objects and environments: rotating planets, orbit paths, depth layers, camera movement, simple lighting, labels and cutaways. Do not promise Blender-level desktop rendering, physics simulation or photorealistic video on this handset. Heavy scene complexity must be blocked or simplified only with owner-visible consent.

## 5. Runtime and storage strategy for the target phone

- One APK; no companion server, desktop worker or separate engine APK.
- ARM64-only native dependencies where required.
- No large model weights bundled in the APK. Optional local model packs are downloaded on demand, hash-verified and user-removable.
- The Master Brain model should be unloaded or reduced before a render when the measured memory budget requires it. Do not run LLM inference and a high-resolution render concurrently by default.
- One active export job initially; bounded concurrency for lightweight preparation only.
- Use WorkManager for durable, restart-aware preparation tasks that fit its execution model. Use a user-visible foreground execution path for long renders, with cancellation and checkpointing; do not assume an ordinary background worker can run an unlimited render.
- Check free storage before imports, proxies and export. Keep original assets immutable. Use a clear per-project cache limit, cleanup of disposable proxies and recovery-safe temporary files.
- Preflight RAM, storage, battery, thermal state, codec support, output dimensions and estimated temporary space before final render.
- Stop safely on thermal pressure, low storage, codec failure or memory pressure. Keep the last accepted artifact intact.
- Maintain an app-private artifact directory with hashes, metadata, source relationships and history records.

The Infinix HOT 11S includes a Mali-G52-class GPU, but that alone does not prove stable sustained 2K encoding or complex GPU rendering. All performance claims require measurements on the actual handset.

## 6. Documentary-grade advanced capabilities

Build in this order after the base renderer exists:

1. **Narration-to-visual coverage map:** each script beat is linked to a scene and an actual visual event; detect beats with no meaningful visual treatment.
2. **Kinetic typography director:** phrase emphasis, word/phrase reveal, type hierarchy, baseline-safe positioning, easing, rhythm and reading-time checks.
3. **Scientific visualisation kit:** animated comparisons, scales, maps, timelines, orbit systems, cross-sections, labels and data-driven charts with units and claim IDs.
4. **Cinematic camera language:** push-in, pull-out, pan, orbit, parallax, depth planes, rack-focus-like transitions and controlled shake; every move must serve the information.
5. **Continuity memory:** persistent subject, object, location, palette, typography and lighting references across scenes.
6. **Scene-level regeneration:** replace one shot or animation while preserving the rest of the timeline and voice timing.
7. **Narration-aware edit intelligence:** pace scene length to speech, emphasis, pauses and story turns; identify rushed or visually stagnant sections.
8. **Local audio intelligence:** ducking, fade curves, loudness balance, ambience beds, SFX cueing and stem-level repair.
9. **Multi-format adaptation:** rebuild scene layouts for landscape and vertical rather than merely cropping a landscape frame.
10. **Evidence overlays:** source labels, units, dates, uncertainty markers and end-screen references attached to factual visuals.
11. **Independent quality guardian:** technical checks plus measurable rules for visual coverage, black/frozen frames, illegible type, clipping, silence, sync drift and missing assets.
12. **Learning without silent self-modification:** compare approved project versions and owner feedback; suggest changes, but do not rewrite the production style automatically.

## 7. Real artifact and job contracts

Every engine operation must use the existing Real Skill Execution Contract. A successful run must persist:
- artifact ID, project ID and job ID;
- artifact kind and MIME type;
- app-managed file URI, byte size and SHA-256;
- duration, dimensions, frame rate and codecs where relevant;
- engine ID/version and settings reference;
- parent artifacts and source asset IDs;
- rights/provenance information;
- validation report, preview relationship and creation time.

The job state machine must distinguish:
**Planned -> Needs setup -> Available -> Queued -> Running -> Preview ready -> Awaiting approval -> Rendering -> Validating -> Generated -> Validated**, with explicit **Blocked / Failed / Cancelled** exits.

A job is not Generated because a plan exists. An output is not Validated because the model says it looks good. Files are written to a temporary path, hashed, decoded/probed, independently checked and only then promoted to accepted project artifacts.

## 8. Phased implementation plan

### Gate 0 — Complete existing core/device acceptance

Before production-engine implementation:
1. Review PR #17's current-head CI/APK evidence.
2. Install the supplied candidate build on the actual Android 11 Infinix HOT 11S.
3. Complete the existing device acceptance checklist: startup, permissions, wake word, VAD/ASR, Qwen load/unload, owner-consented screen capture and local-only privacy routing, project History, battery/RAM/thermal/storage.
4. Record PASS / FAIL / BLOCKED / NOT RUN with build fingerprint and evidence.
5. Fix critical failures before opening the production engine implementation gate.

This is required by Issue #18. Documentation and design can proceed while the gate is open; production implementation must not bypass it.

### Phase 1 — Engine foundation and typed scene model

Deliver:
- Motion Studio module boundary and runtime capability registry;
- scene/timeline JSON schema with versioning and validation;
- local asset registry and rights/provenance metadata;
- durable job states, cancellation, checkpoints and safe retry rules;
- artifact writer, hash verifier and independent validation interfaces;
- minimal Motion Studio screen and project save/restore integration.

Acceptance:
- invalid scene specs are rejected with actionable errors;
- the same scene spec and renderer version produce reproducible geometry/timing;
- interrupted jobs retain accepted artifacts and resume without corrupting files;
- the skill menu does not mark a missing renderer as Available.

### Phase 2 — Real 2D renderer proof

Deliver:
- vector and text rendering;
- keyframes, easing, transforms and transitions;
- simple camera moves and parallax layers;
- animated scientific diagrams and charts;
- a 720p preview render using real encoded frames.

Acceptance:
- a 60-second sample with at least six distinct scenes renders as a playable MP4;
- each narration beat has a matching visual event;
- there is no static-image-only fallback;
- text remains inside safe areas and is legible at phone size;
- MP4 is independently decoded/probed and hashed.

### Phase 3 — Timeline editor and audio production

Deliver:
- scene-based multi-track timeline;
- trim, reorder, split, transition and keyframe editing;
- narration import from the existing WAV adapter;
- music/ambience/SFX lanes and real streaming mixer;
- phrase-level speech timing and synchronized captions;
- preview playback and owner approval.

Acceptance:
- editing one scene does not shift or overwrite unrelated scenes;
- narration, captions, music and SFX remain synchronized after edits;
- mix output passes peak, clipping, silence and duration checks;
- save/close/reopen restores the timeline and project version.

### Phase 4 — 1080p/2K export and documentary QC

Deliver:
- H.264/AAC MP4 render via MediaCodec/MediaMuxer;
- 1920x1080 standard export and target-device benchmark for 2560x1440;
- render checkpoint/recovery and progress reporting;
- frozen/black-frame, decode, aspect ratio, duration, frame rate, audio sync and text safe-area tests;
- source/rights checks and validated project packaging.

Acceptance:
- a complete 3-minute documentary test exports and plays on the target phone;
- sustained memory, battery, thermal and storage measurements are recorded;
- a 1440p profile is exposed only if real device tests pass;
- invalid media or missing rights block delivery without deleting accepted versions.

### Phase 5 — Advanced documentary motion

Deliver:
- reusable cinematic scene templates;
- more complex vector systems, procedural particle effects and 2.5D depth;
- continuity manager and shot regeneration;
- science visualization library;
- dynamic title/thumbnail design support;
- landscape-to-vertical scene re-layout.

Acceptance:
- a 10-minute sample contains multiple distinct scene types, persistent visual identity and no unintentional static stretch;
- an individual scene can be regenerated while preserving the master timeline and narration;
- the same project can produce landscape and vertical outputs with correct safe zones.

### Phase 6 — Optional local 3D

Only after measured 2D stability:
- integrate a small Filament module behind a capability flag;
- use a bounded set of reusable scientific 3D templates;
- benchmark GPU, memory, thermals, battery and export stability;
- keep the app usable with 3D disabled.

Acceptance:
- a sample 3D scientific scene produces a real saved scene specification and rendered video;
- the module is disabled on devices that fail its preflight;
- no 3D model or asset pack is bundled without a size and licence review.

### Phase 7 — End-to-end production delivery

Deliver:
- research/script/scene/timeline/voice/audio/render/QC workflow;
- mandatory preview and approval before final render;
- final long-form documentary MP4;
- exactly three Shorts MP4s;
- one TXT with titles, descriptions, hashtags and references for the long video and each Short;
- three or five thumbnail options;
- a final ZIP containing only those deliverables;
- full project sources, assets, manifests and versions retained separately in Content History.

Acceptance:
- a user-approved sample project creates every requested artifact;
- ZIP contents are exact and extraction/hash checks pass;
- no placeholder, mock output, fake provider success or simulated analytics are accepted.

## 9. Benchmark against Claude Motion

Use an identical 60-second documentary brief, script, source facts, assets and target aspect ratio in both products. Record:
- time to first editable preview;
- scene count and distinct motion treatments;
- ability to edit one word, one diagram value and one scene duration independently;
- factual source traceability;
- phrase-level narration synchronization;
- separate audio tracks and mix control;
- landscape and vertical adaptation;
- export resolution, codec, duration and playback integrity;
- measured RAM, storage, heat, battery and render duration on the target phone;
- owner ratings for clarity, cinematic quality and edit effort.

A feature is "better" only when the same test demonstrates an advantage. Publish limitations alongside scores. Do not compare a locally rendered DEADSHOT output against a Claude feature that uses different inputs or undisclosed settings.

## 10. Explicit exclusions for the first release

- No text-to-video diffusion or photorealistic live-action generation claim on the 6 GB phone.
- No Blender, Natron, ComfyUI, Remotion/Node, n8n, remote worker or hosted GPU as a runtime requirement.
- No mandatory FFmpeg binary until Android's codec stack is proven insufficient.
- No always-on high-power rendering, hidden screen capture or microphone recording.
- No automatic publishing or paid service usage.
- No final-render approval bypass.
- No silent changes to scripts, evidence, timeline or voice identity.

## 11. Current implementation truth

At the audited integration candidate:
- offline Android TTS creates real WAV chunks and a manifest;
- Crossref / Europe PMC provide limited scholarly metadata retrieval;
- specialist profiles other than research and voiceover are text/planning-only;
- the MP4 probe inspects imported file metadata but does not edit or render;
- the ZIP packager only packages existing files;
- there is no connected Motion Studio scene renderer, audio mixer, timeline editor or MP4 export engine;
- PR #17 is still Draft/unmerged and the physical target-device acceptance record remains outstanding.

Therefore the correct current status is **Motion Studio: Planned**. No production engine has been deleted because no complete old production engine exists. The former remote-worker roadmap is superseded by this local-only plan.

## 12. Reference implementation documentation

- Android MediaCodec: https://developer.android.com/reference/android/media/MediaCodec
- Android MediaMuxer: https://developer.android.com/reference/android/media/MediaMuxer
- Android persistent background work: https://developer.android.com/develop/background-work/background-tasks/persistent
- Filament for Android (optional later 3D): https://google.github.io/filament/
- Claude Motion official description: https://support.claude.com/en/articles/17454997-get-started-with-claude-motion

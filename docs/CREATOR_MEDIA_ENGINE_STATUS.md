# Creator Media Engine — implementation status

Reviewed: 2026-12-21

This status describes the implementation present in the Creator Media Engine feature branch. It does not imply that the latest branch has passed CI or that hardware behavior has been verified on the target handset.

## Implemented

- `CreatorTimelineProjectCodec`: bounded version-1 timeline JSON encode/decode.
- `CreatorTimelineProjectStore`: encrypted current timeline and version snapshots, with atomic writes and fail-closed recovery.
- `CreatorTimelineMaterializerSkill`: compiles approved storyboard and motion notes plus SHA-256-verified narration WAV manifests into sentence/phrase-level editable timelines. It requires one generated motion scene per narration unit and does not invent media assets or research claim IDs.
- `CreatorTimelineCanvasRenderer`: deterministic Canvas rendering for animated graphics, scientific-orbit illustrations, kinetic typography, split-screen comparisons, source-linked animated line/bar charts and coordinate-route plots. Still footage requires an owner-backed decoded asset provider. Chart/map data are typed and linked to claim IDs; absent or invalid payloads block preview, and unverified source claims block final export.
- `CreatorMp4PreviewPipeline` and `CreatorMp4ExportPipeline`: real AVC/AAC MP4 pipelines, proxy preview, preview/timeline hash binding, explicit owner approval, storage preflight, cancellation, media-probe QC and atomic output commit.
- `CreatorTimelinePreviewScreen`: persisted project preview, playback/review, approval and final export surface. Preview approval is tied to the rendered preview and timeline hashes. Owners can enter source-linked chart/map datasets in the preview screen only against an already owner-verified claim ID; the editor requires one visual clip to map to exactly one narration beat and invalidates prior preview approval after edits.
- `CreatorPcmWavReader` and `CreatorPcmAudioMixer`: streaming PCM WAV decode, sample-rate conversion, mono/stereo mapping, gain, offsets, fades and narration-aware music ducking.
- `CreatorSoundDesignerSkill`: real local 48 kHz stereo mix from verified narration WAV plus timeline MUSIC/AMBIENCE/SOUND_EFFECTS stems. External stems must resolve through the trusted project asset registry, match timeline SHA-256/provenance and carry commercial-use licence evidence. Supported inputs are 16-bit mono/stereo PCM WAV; role-safe gain, timeline fades and narration-aware music ducking are applied.
- `CreatorResearchEvidenceLedger` and `CreatorResearchEvidenceScreen`: durable per-project claim/source records with an owner-facing review screen. New records require bounded, credential-free HTTPS source URLs and supporting excerpts; only reviewed records with valid source metadata enter the trusted claim set.
- `OpenScholarlyResearchRepository`: key-free Crossref and Europe PMC metadata search with bounded responses and provider errors. This is bibliographic discovery, not general-web verification or automatic proof that a claim is true.
- Unit tests cover the above contracts, timeline materialisation, preview/export behavior, sound-design output, evidence review gates, source-linked chart/map validation and round-trip persistence, plus strict chart/coordinate row parsing. Latest CI coverage must still be checked against the current PR head.
- Added a PCM mixer cancellation regression test on 2026-12-20: cancellation during chunked WAV mixing must not publish a partial destination and must remove temporary `.part` output. The test is committed but has not been executed because GitHub Actions minutes are exhausted.

## Remaining integration work

1. **Asset-library hardening and QA:** the private asset registry, SHA-256/provenance checks, owner-recorded licence status, still-image decoding and on-demand video-frame provider are implemented and wired into preview/export. Validate large-file imports, corrupt media, decoder lifecycle, seek accuracy and sustained performance on the target phone.
2. **Structured chart/map authoring:** the typed source-linked payload contract, bounded codec persistence, deterministic animated Canvas rendering and owner-facing row-entry UI are implemented. The owner must copy exact numeric values/coordinates from the reviewed source and attach a verified claim ID; automatic extraction and field-by-field verification against source documents are not implemented. The scene-planning model must never invent these values.
3. **Research mapping QA:** the owner can inspect and review source-backed claims, then map verified claim IDs to narration beats and their associated visual clips in the preview screen. Add focused mapping regression tests and validate the workflow with real project evidence.
4. **Full soundtrack:** timeline-linked licensed music/ambience/SFX WAV mixing, source provenance and commercial-use licence validation, owner gain/fade controls and narration-aware ducking are implemented. The Sound Designer peak-normalizes the stereo 48 kHz PCM WAV, measures peak/RMS/clipped samples and records a SHA-256 digest. Remaining work: compressed-audio decode, richer EQ/noise processing, integrated LUFS/true-peak mastering, loudness target profiles and audition/QC automation.
5. **Device acceptance:** verify codec availability, sustained 1080p/2K rendering, playback, thermal/battery behavior, cancellation and storage recovery on the Infinix HOT 11S / Android 11. CI compilation alone cannot establish this.
6. **Release validation:** run the complete test/build workflow against the latest feature-branch commit and resolve every failure before treating the feature as ready.

## Honest limitations

- Scene timing is proportionally estimated within verified narration chunks; word-level forced alignment is not claimed.
- Procedural animation is real rendered motion, but it is not generative video footage. External footage/images need the trusted asset provider.
- Chart/map clips now render actual animated data visuals when a valid source-claim-linked dataset is attached. The Preview screen offers owner-entered Line/Bar/Map rows and requires an owner-verified source claim; a data visual must be attached to one visual clip representing exactly one narration beat. This binds the dataset to reviewed evidence but does not independently prove each entered number/coordinate matches the source text—the owner must transcribe it accurately. The map renderer is an equirectangular coordinate plot, not a basemap and does not invent borders, roads or geography. Missing/invalid datasets block preview.
- Audio inputs currently require 16-bit PCM WAV files. The full cinematic soundtrack and automated SFX/music sourcing are not implemented. Peak mastering is sample-peak normalization only; integrated LUFS measurement and true-peak oversampling are not yet available.
- The YouTube Data API adapter, Google Identity Android OAuth connection control, runtime channel-manager binding and encrypted publishing-job journal are implemented. A dedicated chunked resumable upload coordinator now persists the server session URL and acknowledged byte offset and is wired into `DeadshotRuntime`; the publishing UI/orchestrator still needs to invoke it. The interactive channel dashboard, WorkManager orchestration and real-account/device acceptance remain incomplete; see `YOUTUBE_AUTONOMOUS_PUBLISHING.md`.
- No claim is made that the latest PR has passed CI or that the target-device APK has been accepted.

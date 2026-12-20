# Legacy branch and production-engine audit

Reviewed: 2026-12-20

## Baseline preservation

- Source repository: `Monirul12080/DEADSHOT-AI`
- Baseline branch: `main`
- Baseline Git tree: `c10bcaeb898e0c4b6e186af4b97cc3641ec914c0`
- Original blobs: 175
- All 175 blobs are preserved in `migration/source-snapshot/` or `migration/source-snapshot-binary/`.
- `migration/SOURCE_SNAPSHOT_MANIFEST.json` records every original blob SHA and size.
- `migration/restore_snapshot.py` reconstitutes the source tree and verifies Git blob SHA-1 values before extraction.
- The restore job has completed successfully and has validated all four source ZIPs and the concatenated overlay ZIP.

## Relevant unmerged production branches

These are not part of the old `main` tree. They must be reviewed and deliberately integrated; blindly copying `main` would omit them.

| PR | Branch | Scope | CI at reviewed head | Decision |
|---|---|---|---|---|
| #28 | `feature/creator-media-engine-current-main` | Timeline materializer, H.264/AAC MP4 preview/export, project timeline store, preview approval, video editor skill | Passed | Strong production-engine base; still needs asset/UI/device checks |
| #29 | `fix/motion-studio-renderer-build-audio-mixer` | Renderer compile fix and bounded PCM WAV mixer | Passed | Review for useful fixes; avoid duplicating the PR #28 mixer |
| #30 | `feat/studio-channel-memory-narrator-lock` | Channel profiles, The Cosmic Lens memory, stable per-channel offline narrator | Passed | Adopt after source review |
| #31 | `fix/preview-vs-final-evidence-gates` | Allows review preview with unresolved evidence/rights warnings while retaining final-export hold | No run found | Adopt after tests; this is an important workflow correction |
| #32 | `fix/audio-mixer-cancellation-recovery` | Trusted asset library, research evidence ledger, independent MP4 QA, sound-design foundation, YouTube API/OAuth | No successful run found for reviewed head | Do not merge blindly; inspect, integrate selectively, then run CI |

### Findings from the candidate code

1. **Motion Studio is more advanced outside main.** PR #28 provides a real local H.264/AAC MP4 preview/export pipeline, encrypted timeline persistence, timeline materialization and owner approval bound to the exact timeline/preview hashes. Its status document still lists scene/asset integration, UI/controller work and physical-device QA as remaining.
2. **Channel/narrator memory exists in PR #30/#32.** It seeds The Cosmic Lens profile and locks one offline primary voice per channel. The current bottom navigation still labels the first destination Home rather than Chat; the intended four primary destinations are Chat, History, Studio and Security.
3. **PR #32 is not yet release-verified.** Its own description says the channel dashboard, WorkManager recovery, resumable-upload recovery, soundtrack mastering and target-device validation remain incomplete. No live YouTube channel operation is claimed.
4. **Preview gate conflict:** the PR #32 timeline validator still treats unverified claims and uncleared asset rights as preview blockers. PR #31 changes these to review warnings while keeping final export blocked. The PR #31 behavior should be applied and regression-tested.
5. **Sound Designer limitation:** the PR #32 adapter currently assembles and peak-normalizes verified narration WAV chunks. It explicitly does not provide licensed music, ambience, SFX, LUFS mastering or a complete cinematic soundtrack.
6. **Visual limitation:** chart/map treatments still have data-required placeholders. These must remain blocked from final delivery until real structured datasets and renderers exist; a placeholder must never pass final QA.
7. **Shorts delivery gap:** the documentary plan requests exactly three Shorts in the final package, but its current plan does not create three separate Shorts production branches. The separate Shorts plan produces one Short per run. This needs a dedicated three-Short workflow and unique per-Short narration/timeline identities.
8. **Main branch UI mismatch:** the existing shell uses Home, History, Studio and Security, with Chat as a secondary route. Rework the four top-level destinations to Chat, History, Studio and Security without losing the approved Home visual identity.

## Integration rule

Use the validated PR #28/#29/#30 work as foundations, apply the PR #31 preview/final gate correction, and selectively integrate PR #32 additions only after reviewing their contracts and tests. Keep YouTube publishing disabled until its dashboard, OAuth configuration, exact-payload approvals and durable upload recovery are complete. No draft PR is equivalent to a production-ready feature.

## Additional integration blockers found in source review

9. **Research evidence intake is not wired.** `CreatorResearchEvidenceLedger.savePending()` exists, but neither `OpenScholarlyResearchSkill` nor `CreatorTimelineMaterializerSkill` calls it, and the review screens only display/review existing records. As currently wired, a fresh project can have an empty ledger and cannot complete evidence-gated final export. Add a structured research-to-ledger intake that accepts only source IDs and exact excerpts present in retrieved Crossref/Europe PMC records; keep all records PENDING until owner review.
10. **Narration-to-claim mapping is not automated.** The materializer currently creates narration beats without evidence claim IDs. The preview screen provides manual mapping controls, but the production workflow should generate constrained claim-to-beat suggestions using only ledger IDs, then let the owner review/confirm them.
11. **Imported assets are not yet a complete scene pipeline.** The preview screen can import assets and record rights evidence, but the current materializer creates procedural visual treatments and does not automatically select/attach imported assets to matching clips. Add a host-controlled asset-matching stage; model output may select only existing trusted asset IDs.
12. **Visual renderer has explicit placeholders.** The chart/map treatments can draw labelled data-required panels. These are acceptable for preview diagnostics, not a final documentary. Add validator warnings/final blockers until structured chart/map data and real renderers are implemented, and propagate renderer warnings into the preview/QA receipt.
13. **Audio is not yet a full sound-design engine.** The current sound skill primarily mixes and peak-normalizes available narration WAV chunks. Music, ambience, SFX sourcing/rights, multitrack design, LUFS loudness targets and listening QA remain separate implementation work.
14. **The current documentary plan does not create three Shorts.** Its metadata and QA instructions refer to three Shorts, but no three independent Short production branches are generated. The single Shorts format plan produces one Short at a time. Implement three distinct short projects with unique IDs, narration manifests, vertical timelines, render receipts and QA records.

15. **Final delivery is not wired.** Two packager classes exist in separate packages, but the preview screen does not call either one. The current preview screen renders only the long documentary and explicitly says no ZIP is required. The requested final ZIP is therefore not produced.
16. **QA receipt is not durably connected to delivery.** The verified export coordinator returns a strong independent MP4 QA receipt, but the preview screen only displays the check count/hash in transient UI state. It does not persist a project-bound final-export receipt or pass it to the delivery packager. Final output is also not surfaced as a durable History artifact after leaving the screen.
17. **YouTube API is backend-only.** The API/OAuth adapter exists, but the branch has no complete channel dashboard, metadata review/publish surface or durable resumable-upload recovery. The OAuth request also asks for a broad YouTube manage scope up front; rewrite to least-privilege read/upload/analytics scopes and request elevated scopes only when a specific owner-approved operation needs them.
18. **Bundled TTS weights are not an active engine.** `AndroidPlatformNarrationEngine` uses the installed Android offline TTS voice and explicitly says Tiny-Swara/Mithi weights are not used because native adapters are incomplete. Avoid paying APK/storage cost for unused TTS weights; make them optional/on-demand until a real adapter is implemented and tested.

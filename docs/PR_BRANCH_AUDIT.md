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

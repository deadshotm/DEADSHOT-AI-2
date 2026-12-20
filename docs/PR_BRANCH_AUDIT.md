# Legacy branch and production-engine audit

Reviewed: 2026-12-20

## Baseline preservation

- Source repository: `Monirul12080/DEADSHOT-AI`
- Baseline branch: `main`
- Baseline Git tree: `c10bcaeb898e0c4b6e186af4b97cc3641ec914c0`
- Original blobs: 175
- All 175 original blobs are preserved in `migration/source-snapshot/` or `migration/source-snapshot-binary/`.
- `migration/SOURCE_SNAPSHOT_MANIFEST.json` records every original blob SHA and size.
- `migration/restore_snapshot.py` restores and verifies Git blob SHA-1 values, all four ZIP archives and the concatenated source-overlay bundle.
- The restore job completed successfully. The reconstructed Android project is committed at repository root.

## Reviewed source branches

These branches are still unmerged in the legacy source repository. Their useful code was reviewed and selectively integrated into the new repository; no PR was blindly merged.

| PR | Branch | Scope | CI at reviewed head | New-repo decision |
|---|---|---|---|---|
| #28 | `feature/creator-media-engine-current-main` | Timeline materializer, H.264/AAC MP4 preview/export, encrypted timeline store, preview approval | Passed | Integrated through the PR32 candidate source tree |
| #29 | `fix/motion-studio-renderer-build-audio-mixer` | Renderer compile fix and alternate PCM WAV mixer | Passed | Not copied as a duplicate implementation; PR32's cancellation-aware PCM mixer retained |
| #30 | `feat/studio-channel-memory-narrator-lock` | Channel profiles, The Cosmic Lens memory, stable per-channel narrator | Passed | Integrated through the PR32 candidate source tree |
| #31 | `fix/preview-vs-final-evidence-gates` | Allows owner-review preview with unresolved evidence/rights warnings while retaining final-export hold | No run found | Applied manually and regression tests added |
| #32 | `fix/audio-mixer-cancellation-recovery` | Trusted asset library, research evidence ledger, independent MP4 QA, sound-design foundation, YouTube API/OAuth | No successful run found for reviewed head | Selectively integrated; new-repo CI is the first full validation |

The PR32 integration copied every source/documentation file changed against legacy `main`, except its CI workflow replacement. The new repository keeps its own audited CI workflow. PR31's three preview blockers were changed to review warnings; final export still fails while any warning remains.

## Current integration state

The following source changes are committed in the new repository but are **not yet build-verified**:

1. **Research evidence intake:** Crossref/Europe PMC results are used to create pending evidence records only when the model's proposed excerpt is an exact substring of a retrieved abstract. Source title, URL and publication year come from the host record, not model-supplied metadata. Repeated intake preserves an already owner-verified record.
2. **Evidence-to-timeline mapping:** Research claim IDs are passed as a direct timeline dependency. The materializer may attach only host-generated IDs from the pending ledger to narration beats and clips. The IDs remain unverified until owner review.
3. **Trusted video assets:** Owners can import described MP4/WebM footage with provenance details. The materializer may select only exact IDs from the project's trusted asset library, and rechecks the asset hash before timeline creation. The preview and workflow renderers use the asset frame provider; source video frame time is clip-local.
4. **Rights and renderer gates:** Unreviewed asset rights allow an owner-review preview but block final export. Rejected assets cannot be selected. Chart/map placeholder treatments remain preview-visible warnings and block final export.
5. **Final MP4 persistence:** A final MP4 is written to a hash-addressed filename only after independent QA. An encrypted receipt binds the file hash to the exact timeline and approved preview hashes. Creator History can list and re-verify final MP4 artifacts.
6. **Permanent deletion:** A coordinated lifecycle manager removes text history/version snapshots, timeline versions, narration, evidence, imported assets, preview approvals and final MP4s. Deletion paths are constrained to the app-private files directory.
7. **Build workflow:** CI selects the committed repository-root Android project, restores the preserved source snapshot, runs unit tests plus APK assembly, verifies the APK payload and embedded hashes, and uploads the Debug APK artifact. Run #43 passed on 2026-12-20. Run #44 is validating a follow-up refactor to reuse the shared safe app-launch helper. The successful CI result does not establish physical-device acceptance or production signing.

## Remaining blockers

1. **Build and test:** Run #43 passed. Continue validating the latest commit in Run #44 and fix any reproducible compiler/test failure before further integration.
2. **Sound design:** The real adapter still focuses on narration WAV mixing, fades, peak mastering and PCM measurement. Licensed music/ambience/SFX sourcing, multitrack cinematic design, LUFS mastering and listening QA remain incomplete.
3. **Three Shorts:** The current Shorts plan creates one Short per run. A dedicated three-project batch workflow with independent IDs, narration manifests, vertical timelines, render receipts and QA is still required.
4. **Delivery ZIP:** The packager class exists, but the app does not yet orchestrate the exact final package. It must contain one documentary MP4, exactly three Shorts MP4s, one metadata/references TXT and three or five validated thumbnail images—no extra project files.
5. **YouTube:** API/OAuth code is backend-only. Channel dashboard, least-privilege scopes, metadata review, exact-payload owner approval and durable resumable-upload recovery are incomplete. Publishing remains disabled until these are complete.
6. **History UX:** Final MP4 receipts are surfaced in History, and permanent deletion purges associated media. Rework the four top-level destinations to Chat, History, Studio and Security; retain archive, restore, soft delete, permanent delete and version history.
7. **TTS:** Android offline system TTS is the active narration fallback. Tiny-Swara/Mithi model weights do not yet have complete native adapters. Keep those packs optional/on-demand rather than claiming they are active.
8. **Device acceptance:** Validate wake-word accuracy, offline speech, memory/thermal behavior, audio, AccessibilityService, screen capture, MediaCodec and 2K rendering on the target Android 11 device.

## Release rule

A source merge, successful workflow run, generated APK and target-device acceptance are separate milestones. Do not claim production readiness until all required tests pass, the exact delivery package is validated, and the target-device acceptance checklist is complete.

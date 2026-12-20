# DEADSHOT AI

DEADSHOT AI is being reconstructed and rewritten from the original repository with an audit-first workflow. The new repository is not declared production-ready until source integrity, Android builds, runtime behavior and target-device acceptance have been verified.

## Migration status

- Original source baseline: `Monirul12080/DEADSHOT-AI`, main tree `c10bcaeb898e0c4b6e186af4b97cc3641ec914c0`.
- All 175 original Git blobs are preserved in `migration/source-snapshot/` and `migration/source-snapshot-binary/`.
- `migration/SOURCE_SNAPSHOT_MANIFEST.json` records the original blob hashes and sizes.
- `migration/restore_snapshot.py` restores and verifies every original blob, checks the four ZIP archives and validates the concatenated source-overlay bundle.
- The reconstructed Android project has been restored to the repository root. Root source restoration passed.
- The Motion Studio/channel-memory source branch (PR32 candidate) is integrated into the root project, excluding its workflow replacement so the audited CI pipeline remains in control.
- The preview-gate correction from PR31 is applied: unresolved evidence and rights can be shown in owner-review previews, but continue to block final export.
- Android CI Run #43 passed on 2026-12-20 after the safe app-launch dispatcher fix: unit tests, Debug APK assembly, APK payload/hash verification and artifact upload all succeeded. Run #44 is validating a follow-up refactor that reuses the shared safe app launcher.
- The verified output is a **Debug APK**, not a production-signed release. Physical Android 11 target-device acceptance remains outstanding.
- See [PR_BRANCH_AUDIT.md](docs/PR_BRANCH_AUDIT.md) for branch selection, exclusions and remaining defects.

## Implemented source paths (not yet build-verified)

- One Android APK with a central Master Brain and registered specialist skills.
- Structured, sentence-level timeline projects with procedural motion treatments and hash-verified imported video assets.
- Owner-review preview and a separate final-export gate with independent MP4 QA.
- Crossref/Europe PMC research intake that stores exact source excerpts as pending evidence; owner review is required before verification.
- Research claim IDs are passed into timeline materialization and attached to narration beats/clips when supported.
- Imported video assets can be matched to narration by owner-provided descriptions; rejected or uncleared rights cannot pass final export.
- Chart/map placeholder treatments remain preview-visible but are blocked from final export.
- Final MP4 files are stored as immutable, hash-bound artifacts with encrypted QA receipts.
- Permanent project deletion is coordinated across text history, timeline versions, narration, evidence, imported assets, previews and final MP4s.

## Intended architecture and owner constraints

- One Android APK with a central Master Brain and expandable specialist skills.
- Online-first for research and advanced creator workflows; offline-first for local chat, device operations and available local models.
- Sensitive phone actions and external account/publishing actions require explicit owner approval.
- Creator History supports save, archive, restore, delete, permanent delete and version history.
- 2K maximum export; one consistent primary narrator per channel; secondary voices only when justified.
- Final delivery target: one documentary, exactly three Shorts, one metadata/references TXT and three or five thumbnail options.

## Known work still required

- Re-run unit tests and APK payload verification after every integration change; Run #43 passed and Run #44 is pending.
- Complete real sound design beyond narration mixing/peak normalization, including licensed music, ambience and SFX.
- Build three independent Shorts projects and connect them to the documentary delivery package.
- Generate and validate the metadata/references TXT and three or five thumbnail options; create the exact final ZIP.
- Complete YouTube metadata/publishing workflows with explicit owner approval and verify OAuth scopes.
- Rework primary navigation to Chat, History, Studio and Security.
- Validate model memory, thermal behavior, audio, accessibility and MediaCodec on the target Android 11 device.

## Repository structure

- `app/`, root Gradle files and `gradle/`: reconstructed Android application.
- `migration/source-snapshot/`: preserved original source files.
- `migration/source-snapshot-binary/`: lossless Base64 sidecars for binary source assets.
- `migration/SOURCE_SNAPSHOT_MANIFEST.json`: original tree/blob inventory.
- `migration/restore_snapshot.py`: verified source restoration.
- `docs/`: audits, architecture decisions and implementation notes.

**Status:** repository reconstruction and substantial engine integration are present; CI has produced verified Debug APK artifacts. A production-signed release, complete autonomous video engine and target-device acceptance are not yet claimed.

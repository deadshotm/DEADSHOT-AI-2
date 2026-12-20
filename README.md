# DEADSHOT AI

DEADSHOT AI is being reconstructed and rewritten from the original repository with an audit-first workflow. The new repository is not declared production-ready until the Android source, runtime contracts, media pipeline, tests and target-device behavior have been verified.

## Migration status

- Original source baseline: `Monirul12080/DEADSHOT-AI`, main tree `c10bcaeb898e0c4b6e186af4b97cc3641ec914c0`.
- All 175 original Git blobs are preserved in `migration/source-snapshot/` and `migration/source-snapshot-binary/`.
- `migration/SOURCE_SNAPSHOT_MANIFEST.json` records the original blob hashes and sizes.
- `migration/restore_snapshot.py` restores and verifies every blob against its original Git SHA-1, checks all four ZIP archives and validates the concatenated source-overlay bundle.
- The restore/prepare stages have succeeded. The first Android unit-test/APK build and repository-root reconstruction are still being validated.
- Relevant unmerged source branches are audited in [PR_BRANCH_AUDIT.md](docs/PR_BRANCH_AUDIT.md). Draft PRs are not being merged blindly.

## Intended architecture

- One Android APK with a central Master Brain and registered specialist skills.
- Online-first for research and advanced creator workflows; offline-first for local chat, device operations and available local models.
- Sensitive phone actions and external account/publishing actions require explicit owner approval.
- Creator History supports save, archive, restore, delete, permanent delete and version history.
- Creator Studio uses a structured timeline, real preview, owner approval and a separate final-export gate.
- 2K maximum export; one consistent primary narrator per channel; secondary voices only when justified.
- Final delivery target: one documentary, exactly three Shorts, one metadata/references TXT and three or five thumbnail options.

## Known work still required

- Integrate and test the unmerged Motion Studio, channel-memory and preview-gate work.
- Connect research results to a pending evidence ledger and map evidence to narration beats.
- Connect trusted assets to scenes and ensure unresolved chart/map placeholders cannot pass final QA.
- Complete real sound design beyond narration mixing/peak normalization.
- Build three independent Shorts projects as part of a documentary delivery.
- Rework primary navigation to Chat, History, Studio and Security.
- Validate model memory, thermal behavior, audio, accessibility and MediaCodec on the target Android 11 device.

## Repository structure

- `migration/source-snapshot/`: preserved original source files.
- `migration/source-snapshot-binary/`: lossless Base64 sidecars for binary source assets.
- `migration/SOURCE_SNAPSHOT_MANIFEST.json`: original tree/blob inventory.
- `migration/restore_snapshot.py`: verified source restoration.
- `docs/`: audits, architecture decisions and implementation notes.

**Status:** reconstruction in progress. No production APK, full autonomous video engine or device acceptance is claimed yet.

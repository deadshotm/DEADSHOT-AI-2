# DEADSHOT AI — Branching & Integration Workflow

## Purpose

Keep one reliable integration line, reduce duplicate branches, and prevent stale snapshots from overwriting validated work. The product remains one Android APK with one local Qwen Master Brain, optional approved cloud providers, and modular backend skills.

## Branch policy

1. `main` is the only integration and release-candidate branch.
2. Every feature/fix PR targets `main`. Do not stack PRs on another feature branch unless there is a documented dependency that cannot reasonably be integrated another way.
3. Use one short-lived branch per coherent task, with a narrow file write set and explicit tests.
4. Before creating a branch, search for an existing branch/PR for the same task. Continue it or supersede it; do not create another branch for the same feature.
5. Keep at most one active integration PR per tightly coupled feature set. Parallel PRs are allowed only when their file write sets do not overlap.
6. Close superseded PRs only after preserving any useful unique changes in a main-based PR or main commit.
7. After a PR is merged, or a branch is proven to contain no unique useful work, delete its remote branch when the connected repository operation supports deletion. Do not reset or force-move a branch as a substitute for deletion unless the owner explicitly requests that exact operation.
8. Never merge a draft, stale-head, conflicting, or failed-CI PR. Re-check the PR head SHA immediately before merge.

## CI policy

- Push CI runs on `main`.
- Feature branches are validated by their `pull_request` workflow, avoiding duplicate push and PR builds for the same branch.
- Required checks: CI helper tests, Android manifest/SDK validation, Kotlin unit tests, Kotlin/C++ build, debug APK assembly, and APK payload/hash/ABI verification.
- Artifact upload quota failures must be reported separately from build/test success; a verified local runner APK is not a downloadable artifact until upload succeeds.

## Integration procedure

1. Compare the proposed branch with current `main`, including changed-file overlap and ancestry.
2. Confirm that no existing main implementation or newer user-approved design will be overwritten.
3. Port only unique changes; do not merge an obsolete project snapshot to recover a small feature.
4. Run focused tests and the complete current-head PR CI.
5. Merge only after the PR is conflict-free and all required checks pass.
6. Close superseded PRs and remove redundant remote branches when the available repository operation permits it.
7. Keep the integration log factual: commit SHA, PR, CI run, APK verification and unresolved device gate.

## Device acceptance gate

CI does not prove physical-device readiness. The release gate remains separate for Android 11 / Infinix HOT 11S (ARM64, 6 GB RAM, no root): install/upgrade, model download/load/unload, wake word and microphone restart, Bengali/English speech, screen-vision consent, local-only routing, storage pressure, memory/OOM recovery, thermal behaviour, Accessibility and background lifecycle.

## Safety and quality safeguards

- Local Qwen remains the primary Master Brain. Optional cloud providers require explicit setup and data-transfer consent.
- Never silently upload screen captures, private data or project history.
- Sensitive device, file, account and publishing actions remain approval-gated.
- Do not claim a skill is operational when it only creates a plan or text draft.
- Preserve project history, encryption, versioning and user originals.
- Prefer small, reversible changes. Never delete or overwrite user work to reduce storage or branch count.

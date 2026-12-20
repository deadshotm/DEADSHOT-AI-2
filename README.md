# DEADSHOT AI

A private, owner-controlled Android personal AI assistant built around one Master Brain and a modular backend.

## Project direction

DEADSHOT combines local-first reasoning, optional online providers, voice interaction, owner-consented screen understanding, no-root Android controls, persistent project history, and a unified Creator Studio.

The project is designed for Android 11-class devices with constrained RAM and storage. Large models are on-demand, verified before use, and never silently downloaded or loaded.

## Current source baseline

This repository is being reconstructed from the public source repository:

- Source: https://github.com/Monirul12080/DEADSHOT-AI
- Reviewed branch: `main`
- Reviewed tree: `c10bcaeb898e0c4b6e186af4b97cc3641ec914c0`
- Snapshot date: 2026-12-20

The reconstruction preserves working source and tests while reorganizing the Android project into a conventional root-level Gradle layout. It is not a Git-history mirror.

## Product boundaries

- One Master Brain; specialist capabilities remain backend skills.
- Four primary destinations only: Chat, History, Studio, Security.
- Online features are optional; offline basics must remain usable.
- Sensitive phone actions require explicit approval; no root requirement.
- Screen inspection is one-shot and requires Android MediaProjection consent.
- Project history supports save, archive, restore, delete, permanent delete, and version history.
- Creator rendering must be reported as blocked until a real renderer, preview, and export pipeline are implemented and tested.

## Build and validation

The Android module is `app/`. The project uses Kotlin, Jetpack Compose, Android NDK/CMake, and a pinned native inference integration. Build requirements and the exact CI workflow will be documented after the source audit and reconstruction are complete.

No build or GitHub Actions workflow is being triggered as part of this initial repository setup.

## Security

Never commit API keys, signing keys, personal tokens, private model files, or generated user content. Cloud providers are optional and may incur charges. Treat all downloaded model assets as untrusted until their pinned hashes and licences are verified.

## Status

Reconstruction in progress. Source import, architecture review, cleanup, and validation are separate gates; a successful file upload is not a successful Android build or device acceptance test.

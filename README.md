# DEADSHOT AI

**An owner-controlled, local-first personal AI assistant for Android.**

This repository is a reconstruction workspace for DEADSHOT AI, based on the public source project and its implementation notes. The goal is not to blindly mirror the old repository: preserve verified behavior, reorganize the project into a maintainable architecture, correct misleading status claims, and validate each subsystem before calling it complete.

## Product architecture

- **One Master Brain** routes requests to local/optional cloud models and backend specialist skills.
- **Four user-facing destinations:** Chat, History, Studio, Security. Specialist skills are not separate app tabs.
- **Local-first operation:** offline chat, local knowledge, voice and basic phone controls are designed to remain available without a cloud connection.
- **Optional online providers:** cloud use is opt-in, clearly identified, and may incur provider charges.
- **Owner-controlled device access:** no root; sensitive actions require approval. Screen inspection is one-shot and requires Android MediaProjection consent.
- **Persistent creator history:** save, archive, restore, delete, permanent delete and version restore.
- **Creator Studio:** planning and workflow orchestration must not be represented as completed rendering until a real preview, animation, export and media-validation pipeline exists.

## Source baseline and reconstruction

- Original public source: https://github.com/Monirul12080/DEADSHOT-AI
- Reviewed branch: `main`
- Reviewed source tree: `c10bcaeb898e0c4b6e186af4b97cc3641ec914c0`
- Source snapshot reviewed: 2026-12-20

The previous project stores its base Android project in source ZIP archives and applies tracked files from `source-overlay/` during CI preparation. The overlay is not itself the complete Gradle project. The reconstruction must preserve this distinction until the base source is extracted and independently reviewed.

## Target device and constraints

Android 11 / Infinix HOT 11S class device, 6 GB RAM, 128 GB storage. Keep installation lean, use on-demand model downloads, verify hashes, avoid background model loading, and never assume GPU acceleration or sustained performance without physical-device testing.

## Validation policy

A source import is not a successful build. A successful CI build is not physical-device acceptance. Do not trigger builds or GitHub Actions until source reconstruction, dependency review, and workflow audit are complete.

## Current state

Initial repository documentation has been created. Source architecture review and structured reconstruction are in progress. See `docs/SOURCE_AUDIT.md` and `docs/RECONSTRUCTION_NOTES.md`.

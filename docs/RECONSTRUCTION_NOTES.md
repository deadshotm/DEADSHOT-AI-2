# Reconstruction Notes

## Reconstruction approach

1. Pin and inspect the source tree before making changes.
2. Understand the archive-plus-overlay packaging model before moving files.
3. Separate implemented runtime code from planned skills and placeholder adapters.
4. Keep the four-screen UI and one-Master-Brain architecture.
5. Preserve tests and licensing notices.
6. Audit CI triggers and external downloads before enabling workflows.
7. Rebuild the Android project in a conventional, reviewable layout only after the base ZIP contents and overlays have been inspected together.
8. Run one controlled validation pass after the file structure is complete; do not repeatedly trigger CI while the source tree is incomplete.

## Explicit non-goals

- No blind file-by-file copy that leaves an opaque archive-only project.
- No claiming that planning adapters are production engines.
- No claiming video rendering works until actual preview and exported media are validated.
- No silent model downloads, cloud routing of confidential content, root access or hidden screen capture.
- No automatic Actions run during the reconstruction stage.

## Current repository state

The initial README is committed. The source baseline and its layout have been inspected. The next reconstruction stage is to preserve the original base archives and overlay inputs as reviewable artifacts, then extract and reorganize their contents into the final Android source tree. CI workflow import remains held until its trigger and asset-download behavior have been reviewed.

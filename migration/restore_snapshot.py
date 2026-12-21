#!/usr/bin/env python3
"""Restore and cryptographically verify the preserved DEADSHOT legacy source snapshot."""
from __future__ import annotations
import argparse, base64, hashlib, json, sys, zipfile
from pathlib import Path, PurePosixPath

def fail(message: str) -> None:
    print(f"::error::{message}", file=sys.stderr)
    raise SystemExit(1)

def safe_target(root: Path, relative: str) -> Path:
    rel = PurePosixPath(relative)
    if rel.is_absolute() or ".." in rel.parts:
        fail(f"Unsafe source path in manifest: {relative}")
    target = (root / Path(*rel.parts)).resolve()
    try:
        target.relative_to(root.resolve())
    except ValueError:
        fail(f"Source path escapes repository root: {relative}")
    return target

def git_blob_sha(data: bytes) -> str:
    header = f"blob {len(data)}\0".encode("ascii")
    return hashlib.sha1(header + data).hexdigest()

def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--repo-root", type=Path, required=True)
    root = parser.parse_args().repo_root.resolve()
    manifest_path = root / "migration" / "SOURCE_SNAPSHOT_MANIFEST.json"
    snapshot = root / "migration" / "source-snapshot"
    binary = root / "migration" / "source-snapshot-binary"
    if not manifest_path.is_file() or not snapshot.is_dir():
        fail("The complete source snapshot or its manifest is missing.")
    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    files = manifest.get("files", [])
    if not isinstance(manifest.get("sourceBlobCount"), int) or len(files) != manifest.get("sourceBlobCount"):
        fail("Source snapshot manifest count does not match its preserved source entries.")
    for item in files:
        relative = item["path"]
        direct = safe_target(snapshot, relative)
        sidecar = safe_target(binary, relative + ".b64")
        if direct.is_file():
            payload = direct.read_bytes()
        elif sidecar.is_file():
            try:
                payload = base64.b64decode("".join(sidecar.read_text(encoding="ascii").split()), validate=True)
            except Exception as exc:
                fail(f"Invalid base64 source asset {relative}: {exc}")
        else:
            fail(f"Missing preserved source file: {relative}")
        actual = git_blob_sha(payload)
        if actual != item["sha"]:
            fail(f"Git blob SHA mismatch for {relative}: expected {item['sha']}, got {actual}")
        if len(payload) != item["size"]:
            fail(f"File size mismatch for {relative}: expected {item['size']}, got {len(payload)}")
        target = safe_target(root, relative)
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_bytes(payload)


    archives = sorted(root.glob("DEADSHOT*.zip"))
    if len(archives) != 4:
        fail(f"Expected four restored source ZIP archives; found {len(archives)}.")
    for archive in archives:
        if not zipfile.is_zipfile(archive):
            fail(f"Restored source archive is not a valid ZIP: {archive.name}")
        with zipfile.ZipFile(archive) as zf:
            bad = zf.testzip()
            if bad:
                fail(f"Corrupt member {bad} in {archive.name}")

    parts = [root / f"source-overlay.b64.{i}" for i in range(1, 5)]
    if not all(part.is_file() for part in parts):
        fail("One or more source-overlay bundle fragments are missing.")
    try:
        overlay_bytes = base64.b64decode("".join(p.read_text(encoding="ascii").strip() for p in parts), validate=True)
    except Exception as exc:
        fail(f"Source overlay bundle is invalid base64: {exc}")
    import io
    try:
        with zipfile.ZipFile(io.BytesIO(overlay_bytes)) as zf:
            bad = zf.testzip()
            if bad:
                fail(f"Corrupt source-overlay ZIP member: {bad}")
    except zipfile.BadZipFile as exc:
        fail(f"Source-overlay fragments do not form a valid ZIP: {exc}")

    print(f"Restored and SHA-1 verified {len(files)}/175 original Git blobs.")
    print(f"Verified {len(archives)} source ZIP archives and the complete source-overlay bundle.")

if __name__ == "__main__":
    main()

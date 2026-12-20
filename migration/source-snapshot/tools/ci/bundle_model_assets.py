#!/usr/bin/env python3
"""Bundle the pinned Qwen3.5-2B Q4_K_M Master Brain into the offline APK."""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import time
import urllib.request
from pathlib import Path

QWEN_REPO = "gguf/Qwen3.5-2B-GGUF"
QWEN_REV = "19bb3a8fe3d2976d563e3c61e69c75e61806f2bc"
QWEN_FILE = "qwen3.5-2b-Q4_K_M.gguf"
QWEN_URL = f"https://huggingface.co/{QWEN_REPO}/resolve/{QWEN_REV}/{QWEN_FILE}"
QWEN_SHA256 = "9a3d0aa6c920f096441139b6a254542da855223fdad06855ea00c6c087fd713d"
MINIMUM_SIZE_BYTES = 1_000 * 1024 * 1024
MAXIMUM_SIZE_BYTES = 1_500 * 1024 * 1024
BUFFER_BYTES = 1024 * 1024
USER_AGENT = "DEADSHOT-AI-Android-CI/1.0"


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for block in iter(lambda: stream.read(BUFFER_BYTES), b""):
            digest.update(block)
    return digest.hexdigest()


def verify_model(path: Path) -> dict:
    if not path.is_file():
        raise RuntimeError(f"Qwen Master Brain file does not exist: {path}")
    size = path.stat().st_size
    if not MINIMUM_SIZE_BYTES <= size <= MAXIMUM_SIZE_BYTES:
        raise RuntimeError(f"Qwen model size {size} is outside the pinned safety range.")
    with path.open("rb") as stream:
        if stream.read(4) != b"GGUF":
            raise RuntimeError("Qwen Master Brain has an invalid GGUF header.")
    digest = sha256_file(path)
    if digest.lower() != QWEN_SHA256.lower():
        raise RuntimeError(f"Qwen Master Brain SHA-256 mismatch: {digest}")
    return {"path": QWEN_FILE, "size_bytes": size, "sha256": digest}


def download_model(destination: Path) -> dict:
    destination.parent.mkdir(parents=True, exist_ok=True)
    partial = destination.with_name(destination.name + ".part")
    last_error = None
    for attempt in range(1, 6):
        partial.unlink(missing_ok=True)
        digest = hashlib.sha256()
        total = 0
        try:
            request = urllib.request.Request(QWEN_URL, headers={
                "User-Agent": USER_AGENT, "Accept-Encoding": "identity"
            })
            with urllib.request.urlopen(request, timeout=180) as response, partial.open("wb") as output:
                declared = response.headers.get("Content-Length")
                if declared:
                    length = int(declared)
                    if not MINIMUM_SIZE_BYTES <= length <= MAXIMUM_SIZE_BYTES:
                        raise RuntimeError(f"Unexpected Qwen Content-Length: {length}")
                while True:
                    block = response.read(BUFFER_BYTES)
                    if not block:
                        break
                    total += len(block)
                    if total > MAXIMUM_SIZE_BYTES:
                        raise RuntimeError("Qwen model exceeded the 1.5 GiB safety limit.")
                    digest.update(block)
                    output.write(block)
                output.flush()
                os.fsync(output.fileno())
            if not MINIMUM_SIZE_BYTES <= total <= MAXIMUM_SIZE_BYTES:
                raise RuntimeError(f"Qwen model download has unexpected size: {total}")
            if digest.hexdigest().lower() != QWEN_SHA256.lower():
                raise RuntimeError(f"Qwen model SHA-256 mismatch: {digest.hexdigest()}")
            with partial.open("rb") as stream:
                if stream.read(4) != b"GGUF":
                    raise RuntimeError("Qwen model download has an invalid GGUF header.")
            os.replace(partial, destination)
            return {"path": QWEN_FILE, "size_bytes": total, "sha256": digest.hexdigest()}
        except Exception as error:
            last_error = error
            partial.unlink(missing_ok=True)
            if attempt < 5:
                time.sleep(5 * (2 ** (attempt - 1)))
    raise RuntimeError(f"Could not download pinned Qwen Master Brain after 5 attempts: {last_error}")


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--app-module", required=True, type=Path)
    args = parser.parse_args()
    app_module = args.app_module.resolve()
    if not (app_module / "build.gradle.kts").is_file():
        raise SystemExit(f"Android app module not found: {app_module}")

    asset_root = app_module / "src" / "main" / "assets" / "models"
    asset_root.mkdir(parents=True, exist_ok=True)
    model = download_model(asset_root / QWEN_FILE)
    manifest = {
        "schema_version": 4,
        "assets_are_bundled": True,
        "total_size_bytes": model["size_bytes"],
        "models": [{
            "id": "qwen35",
            "name": "Qwen3.5-2B Q4_K_M",
            "role": "master_brain",
            "license": "Apache-2.0",
            "model_asset": QWEN_FILE,
            "source_repo": QWEN_REPO,
            "source_revision": QWEN_REV,
            "sha256": QWEN_SHA256,
            "modalities": ["text"],
            "text_languages": ["multilingual"],
            "native_context_from_model_card": 262144,
            "app_context_profile": 2048,
            "runtime_status": "BUNDLED_PINNED_CHECKSUM_VERIFIED_DEVICE_BENCHMARK_REQUIRED",
            "language_note": "Qwen3.5 is the bundled multilingual text Master Brain. The app keeps a conservative mobile context profile."
        }],
        "files": [model],
        "vision_projector": {
            "id": "qwen35_vision_projector",
            "file": "mmproj-Qwen3.5-2B-Q8_0.gguf",
            "asset_path": "models/mmproj-Qwen3.5-2B-Q8_0.gguf",
            "bundled_in_apk": True,
            "sha256": "3dc9c77a3323342e6a08b85cf715bf8d8d20704fb50723ba2458487703cb9c24",
            "minimum_size_bytes": 300 * 1024 * 1024,
            "maximum_size_bytes": 400 * 1024 * 1024,
            "role": "local_qwen_master_brain_vision_component"
        },
        "notice": "The pinned Qwen3.5-2B Q4_K_M text Master Brain and its pinned Q8_0 vision projector are bundled in this APK. Runtime still verifies both assets before installation."
    }
    (asset_root / "asset-manifest.json").write_text(
        json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8"
    )
    print("Bundled and verified the pinned Qwen text Master Brain in the offline APK.")
    print(json.dumps(model, ensure_ascii=False))


if __name__ == "__main__":
    main()

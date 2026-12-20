#!/usr/bin/env python3
"""Bundle the pinned Qwen3.5 Q8_0 vision projector with the offline Master Brain."""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import time
import urllib.request
from pathlib import Path

PROJECTOR_FILE = "mmproj-Qwen3.5-2B-Q8_0.gguf"
PROJECTOR_REVISION = "dc8eebd31d8ca65eacc57fd94f1e9828fa7946b8"
PROJECTOR_REPOSITORY = "wsjwong/Qwen3.5-2B-mmproj-Q8_0-GGUF"
PROJECTOR_URL = (
    f"https://huggingface.co/{PROJECTOR_REPOSITORY}/resolve/"
    f"{PROJECTOR_REVISION}/{PROJECTOR_FILE}"
)
PROJECTOR_SHA256 = "3dc9c77a3323342e6a08b85cf715bf8d8d20704fb50723ba2458487703cb9c24"
MINIMUM_SIZE_BYTES = 300 * 1024 * 1024
MAXIMUM_SIZE_BYTES = 400 * 1024 * 1024
BUFFER_BYTES = 1024 * 1024
USER_AGENT = "DEADSHOT-AI-Android-CI/1.0"


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for block in iter(lambda: stream.read(BUFFER_BYTES), b""):
            digest.update(block)
    return digest.hexdigest()


def verify_projector(
    path: Path,
    expected_sha256: str = PROJECTOR_SHA256,
    minimum_size: int = MINIMUM_SIZE_BYTES,
    maximum_size: int = MAXIMUM_SIZE_BYTES,
) -> dict:
    if not path.is_file():
        raise RuntimeError(f"Vision projector file does not exist: {path}")
    size = path.stat().st_size
    if not minimum_size <= size <= maximum_size:
        raise RuntimeError(f"Vision projector size {size} is outside the pinned range.")
    with path.open("rb") as stream:
        if stream.read(4) != b"GGUF":
            raise RuntimeError("Vision projector has an invalid GGUF header.")
    digest = sha256_file(path)
    if digest.lower() != expected_sha256.lower():
        raise RuntimeError(f"Vision projector SHA-256 mismatch: {digest}")
    return {"file": PROJECTOR_FILE, "size_bytes": size, "sha256": digest}


def download_projector(destination: Path) -> dict:
    destination.parent.mkdir(parents=True, exist_ok=True)
    partial = destination.with_name(destination.name + ".part")
    last_error = None
    for attempt in range(1, 6):
        partial.unlink(missing_ok=True)
        digest = hashlib.sha256()
        total = 0
        try:
            request = urllib.request.Request(PROJECTOR_URL, headers={
                "User-Agent": USER_AGENT, "Accept-Encoding": "identity"
            })
            with urllib.request.urlopen(request, timeout=120) as response, partial.open("wb") as output:
                content_length = response.headers.get("Content-Length")
                if content_length:
                    declared = int(content_length)
                    if not MINIMUM_SIZE_BYTES <= declared <= MAXIMUM_SIZE_BYTES:
                        raise RuntimeError(f"Unexpected projector Content-Length: {declared}")
                while True:
                    block = response.read(BUFFER_BYTES)
                    if not block:
                        break
                    total += len(block)
                    if total > MAXIMUM_SIZE_BYTES:
                        raise RuntimeError("Vision projector exceeded the 400 MiB safety limit.")
                    digest.update(block)
                    output.write(block)
                output.flush()
            if not MINIMUM_SIZE_BYTES <= total <= MAXIMUM_SIZE_BYTES:
                raise RuntimeError(f"Vision projector download has unexpected size: {total}")
            if digest.hexdigest().lower() != PROJECTOR_SHA256.lower():
                raise RuntimeError(f"Vision projector SHA-256 mismatch: {digest.hexdigest()}")
            with partial.open("rb") as stream:
                if stream.read(4) != b"GGUF":
                    raise RuntimeError("Vision projector download has an invalid GGUF header.")
            os.replace(partial, destination)
            return {"file": PROJECTOR_FILE, "size_bytes": total, "sha256": digest.hexdigest()}
        except Exception as error:
            last_error = error
            partial.unlink(missing_ok=True)
            if attempt < 5:
                time.sleep(5 * (2 ** (attempt - 1)))
    raise RuntimeError(f"Could not download pinned Qwen vision projector after 5 attempts: {last_error}")


def bundle(app_module: Path) -> dict:
    if not (app_module / "build.gradle.kts").is_file():
        raise RuntimeError(f"Android app module not found: {app_module}")
    model_assets = app_module / "src" / "main" / "assets" / "models"
    manifest_path = model_assets / "asset-manifest.json"
    if not manifest_path.is_file():
        raise RuntimeError("Run bundle_model_assets.py before bundling the Qwen vision projector.")
    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    if manifest.get("assets_are_bundled") is not True:
        raise RuntimeError("The Qwen text Master Brain must be bundled before adding its vision projector.")
    destination = model_assets / PROJECTOR_FILE
    result = download_projector(destination)
    manifest["total_size_bytes"] = int(manifest.get("total_size_bytes", 0)) + result["size_bytes"]
    # Keep the general file index authoritative for runtime materialization.
    files = manifest.setdefault("files", [])
    files[:] = [item for item in files if item.get("path") != PROJECTOR_FILE]
    files.append({
        "path": PROJECTOR_FILE,
        "size_bytes": result["size_bytes"],
        "sha256": result["sha256"],
    })
    models = manifest.get("models", [])
    if len(models) != 1 or models[0].get("id") != "qwen35":
        raise RuntimeError("The offline APK must declare exactly one Qwen3.5 Master Brain model.")
    models[0]["projector_asset"] = PROJECTOR_FILE
    models[0]["modalities"] = ["text", "image"]
    manifest["vision_projector"] = {
        "id": "qwen35_vision_projector",
        "file": PROJECTOR_FILE,
        "asset_path": "models/" + PROJECTOR_FILE,
        "repository": PROJECTOR_REPOSITORY,
        "revision": PROJECTOR_REVISION,
        "bundled_in_apk": True,
        "sha256": PROJECTOR_SHA256,
        "minimum_size_bytes": MINIMUM_SIZE_BYTES,
        "maximum_size_bytes": MAXIMUM_SIZE_BYTES,
        "size_bytes": result["size_bytes"],
        "role": "local_qwen_master_brain_vision_component",
    }
    manifest["notice"] = (
        "The Qwen3.5-2B text Master Brain is the only model downloaded by the owner. "
        "Its pinned Q8_0 vision projector is bundled in the APK. "
        "Wake Word, Whisper Tiny, Silero VAD and TTS assets are also bundled."
    )
    manifest_path.write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    return result


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--app-module", required=True, type=Path)
    args = parser.parse_args()
    try:
        result = bundle(args.app_module.resolve())
    except Exception as error:
        raise SystemExit(f"::error::Qwen vision projector bundling failed: {error}") from error
    print("Bundled and verified the pinned Qwen text Master Brain and vision projector in the offline APK.")
    print(json.dumps(result, ensure_ascii=False))


if __name__ == "__main__":
    main()

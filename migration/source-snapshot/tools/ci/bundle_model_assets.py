#!/usr/bin/env python3
"""Create lightweight model metadata only; large GGUF weights are owner-downloaded.

Qwen3.5-2B is downloaded on demand by the app after an explicit owner action.
LFM3-Omni is intentionally not shipped until its Android multimodal bridge,
device budget and license suitability are separately approved and validated.
"""
from __future__ import annotations

import argparse
import json
import shutil
from pathlib import Path

QWEN_REPO = "gguf/Qwen3.5-2B-GGUF"
QWEN_REV = "19bb3a8fe3d2976d563e3c61e69c75e61806f2bc"
QWEN_FILE = "qwen3.5-2b-Q4_K_M.gguf"
QWEN_SHA256 = "9a3d0aa6c920f096441139b6a254542da855223fdad06855ea00c6c087fd713d"
QWEN_VISION_FILE = "mmproj-Qwen3.5-2B-Q8_0.gguf"
QWEN_VISION_SHA256 = "3dc9c77a3323342e6a08b85cf715bf8d8d20704fb50723ba2458487703cb9c24"
QWEN_VISION_MIN_BYTES = 300 * 1024 * 1024
QWEN_VISION_MAX_BYTES = 400 * 1024 * 1024


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--app-module", required=True, type=Path)
    args = parser.parse_args()
    app_module = args.app_module.resolve()
    if not (app_module / "build.gradle.kts").is_file():
        raise SystemExit(f"Android app module not found: {app_module}")

    asset_root = app_module / "src" / "main" / "assets" / "models"
    if asset_root.exists():
        shutil.rmtree(asset_root)
    asset_root.mkdir(parents=True, exist_ok=True)
    manifest = {
        "schema_version": 3,
        "assets_are_bundled": False,
        "total_size_bytes": 0,
        "models": [
            {
                "id": "qwen35",
                "name": "Qwen3.5-2B Q4_K_M",
                "role": "master_brain",
                "license": "Apache-2.0",
                "model_asset": QWEN_FILE,
                "download_url": f"https://huggingface.co/{QWEN_REPO}/resolve/{QWEN_REV}/{QWEN_FILE}",
                "source_repo": QWEN_REPO,
                "source_revision": QWEN_REV,
                "sha256": QWEN_SHA256,
                "native_context_from_model_card": 262144,
                "app_context_profile": 2048,
                "runtime_status": "OWNER_DOWNLOAD_REQUIRED_DEVICE_BENCHMARK_REQUIRED",
                "language_note": "Qwen3.5 is the selected multilingual text Master Brain. The app keeps a conservative mobile context profile.",
            }
        ],
        "files": [],
        "vision_projector": {
            "id": "qwen35_vision_projector",
            "file": QWEN_VISION_FILE,
            "asset_path": "models/" + QWEN_VISION_FILE,
            "bundled_in_apk": True,
            "sha256": QWEN_VISION_SHA256,
            "minimum_size_bytes": QWEN_VISION_MIN_BYTES,
            "maximum_size_bytes": QWEN_VISION_MAX_BYTES,
            "role": "local_qwen_master_brain_vision_component",
        },
        "notice": "The Qwen3.5-2B text Master Brain is the only model downloaded by the owner. Its pinned Q8_0 vision projector is bundled in the APK. Wake Word, Whisper Tiny, Silero VAD and TTS assets are also bundled.",
    }
    (asset_root / "asset-manifest.json").write_text(
        json.dumps(manifest, ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8",
    )
    print("Created lean Qwen model metadata; no GGUF weights were embedded in the APK.")


if __name__ == "__main__":
    main()

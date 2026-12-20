#!/usr/bin/env python3
"""Bundle TTS assets with AAPT-safe names while preserving pinned source bytes."""
from __future__ import annotations
import argparse
import hashlib
import json
import shutil
import sys
import urllib.error
import urllib.request
from pathlib import Path

TINY_REPO = "Xeven7/tiny-swara"
TINY_REV = "9432a340c46249c8acae4ff4b062d46b9cbd1991"
TINY_FILES = ["README.md", "SETUP.md", "config.json", "inventory.json", "lexicon.json",
              "inference.py", "tiny_voca/text.py", "tiny_voca/__init__.py", "onnx/tiny-swara-int8.onnx"]
TINY_MODEL_SHA256 = "f3080233715cf22ebf519cfc1f81a8ebe4c937c0cdce0285b2cf51998c64eabb"
MITHI_REPO = "Oomni/mithi-tiny"
MITHI_ROOT_REV = "b56ed156bbcbd059bc70985542c01c16ed1d06ef"
MITHI_ONNX_REV = "7015ece3e202cac76dfb12e1c73bf8225570666a"
MITHI_ROOT_FILES = ["LICENSE", "README.md", "chars.json", "config.json", "decoder.safetensors",
                    "voices.safetensors", "word_encoder.safetensors", "writer.safetensors", "run.py"]
MITHI_ONNX_FILES = ["onnx/decoder.onnx.gz", "onnx/depth.bin.gz", "onnx/depth.json", "onnx/files.json",
                    "onnx/mithi.json", "onnx/old2new.npy.gz", "onnx/reader.onnx.gz",
                    "onnx/spiece.model.gz", "onnx/voices.json", "onnx/word_encoder.onnx.gz",
                    "onnx/writer_kv.onnx.gz", "onnx/writer_mem.onnx.gz"]
MAX_TOTAL_BYTES = 64 * 1024 * 1024
BUFFER_BYTES = 128 * 1024
USER_AGENT = "DEADSHOT-AI-TTS-AssetBundler/1.2"

def fail(message: str) -> None:
    print(f"::error::{message}", file=sys.stderr)
    raise SystemExit(1)

def apk_safe_asset_path(source_path: str) -> str:
    """AAPT strips terminal .gz; .gzasset keeps the exact gzip stream identifiable."""
    return source_path[:-3] + ".gzasset" if source_path.endswith(".gz") else source_path

def fetch(url: str, destination: Path, *, expected_sha256: str | None = None,
          remaining_bytes: int) -> dict:
    destination.parent.mkdir(parents=True, exist_ok=True)
    temporary = destination.with_suffix(destination.suffix + ".part")
    request = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    digest = hashlib.sha256()
    total = 0
    try:
        with urllib.request.urlopen(request, timeout=90) as response:
            with temporary.open("wb") as output:
                while True:
                    block = response.read(BUFFER_BYTES)
                    if not block:
                        break
                    total += len(block)
                    if total > remaining_bytes:
                        raise RuntimeError("TTS bundle exceeded the 64 MiB safety limit.")
                    digest.update(block)
                    output.write(block)
                output.flush()
        actual = digest.hexdigest()
        if expected_sha256 and actual.lower() != expected_sha256.lower():
            raise RuntimeError(f"SHA-256 mismatch: expected {expected_sha256}, received {actual}")
        temporary.replace(destination)
    except (OSError, urllib.error.URLError, RuntimeError) as exc:
        temporary.unlink(missing_ok=True)
        fail(f"Could not fetch pinned TTS asset {url}: {exc}")
    return {"path": "", "size_bytes": total, "sha256": digest.hexdigest()}

def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--app-module", required=True, type=Path)
    args = parser.parse_args()
    app_module = args.app_module.resolve()
    if not (app_module / "build.gradle.kts").is_file():
        fail(f"Android app module not found: {app_module}")
    assets = app_module / "src" / "main" / "assets" / "tts"
    if assets.exists():
        shutil.rmtree(assets)
    assets.mkdir(parents=True, exist_ok=True)
    files: list[dict] = []
    total = 0

    def add(repo: str, revision: str, relative: str, model: str,
            *, expected_sha256: str | None = None) -> None:
        nonlocal total
        stored_relative = apk_safe_asset_path(relative)
        target = assets / model / stored_relative
        url = f"https://huggingface.co/{repo}/resolve/{revision}/{relative}"
        entry = fetch(url, target, expected_sha256=expected_sha256,
                      remaining_bytes=MAX_TOTAL_BYTES - total)
        entry.update({"path": target.relative_to(assets).as_posix(),
                      "source_path": relative,
                      "storage_encoding": "gzip" if relative.endswith(".gz") else "identity",
                      "model": model, "source_repo": repo, "source_revision": revision})
        files.append(entry)
        total += entry["size_bytes"]
        if total > MAX_TOTAL_BYTES:
            fail(f"TTS assets total {total:,} bytes, above {MAX_TOTAL_BYTES:,}-byte limit.")

    for relative in TINY_FILES:
        add(TINY_REPO, TINY_REV, relative, "tiny-swara",
            expected_sha256=TINY_MODEL_SHA256 if relative == "onnx/tiny-swara-int8.onnx" else None)
    apache_path = assets / "tiny-swara" / "APACHE-2.0.txt"
    apache = fetch("https://www.apache.org/licenses/LICENSE-2.0.txt", apache_path,
                   remaining_bytes=MAX_TOTAL_BYTES - total)
    apache.update({"path": "tiny-swara/APACHE-2.0.txt", "source_path": "LICENSE-2.0.txt",
                   "storage_encoding": "identity", "model": "tiny-swara",
                   "source_repo": "https://www.apache.org/licenses/", "source_revision": "2.0",
                   "role": "license"})
    files.append(apache)
    total += apache["size_bytes"]
    for relative in MITHI_ROOT_FILES:
        add(MITHI_REPO, MITHI_ROOT_REV, relative, "mithi-tiny")
    for relative in MITHI_ONNX_FILES:
        add(MITHI_REPO, MITHI_ONNX_REV, relative, "mithi-tiny")
    if total > MAX_TOTAL_BYTES:
        fail(f"TTS assets total {total:,} bytes, above {MAX_TOTAL_BYTES:,}-byte limit.")
    manifest = {
        "schema_version": 3, "assets_are_bundled": True, "total_size_bytes": total,
        "runtime_status": {
            "tiny_swara": "ASSETS_BUNDLED_NATIVE_ESPEAK_NG_AND_ONNX_ADAPTER_REQUIRED",
            "mithi_tiny": "ASSETS_BUNDLED_ONNX_DEMO_GRAPHS_NATIVE_ANDROID_PREPROCESSING_AND_ADAPTER_REQUIRED"
        },
        "models": [
            {"id": "tiny-swara", "name": "tiny-swara INT8", "language": ["bn"],
             "license": "Apache-2.0", "voices": ["BF", "BM"],
             "model_asset": "tiny-swara/onnx/tiny-swara-int8.onnx",
             "phonemizer": "eSpeak NG Bengali (bn, IPA)",
             "source": f"https://huggingface.co/{TINY_REPO}/tree/{TINY_REV}"},
            {"id": "mithi-tiny", "name": "Mithi Tiny",
             "language": ["bn", "en", "hi", "gu", "kn", "ml", "mr", "or", "pa", "ta", "te"],
             "license": "Apache-2.0", "voices": ["satvik", "charvi"],
             "model_asset": "mithi-tiny/",
             "source": f"https://huggingface.co/{MITHI_REPO}/tree/{MITHI_ROOT_REV}",
             "onnx_source_revision": MITHI_ONNX_REV,
             "note": "Published ONNX files are browser-demo material. Upstream .gz assets are stored byte-for-byte with .gzasset suffix because AAPT strips terminal .gz; native Android preprocessing and inference are still required."}
        ],
        "files": files,
        "notice": "All assets are fetched from immutable revisions. Files marked storage_encoding=gzip remain gzip-compressed under .gzasset names; a native adapter must decompress them. Preserve upstream licences, credits, source revisions and this manifest when redistributing."
    }
    (assets / "asset-manifest.json").write_text(
        json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"Bundled {len(files)} TTS files ({total:,} bytes / {total / (1024 * 1024):.2f} MiB) into {assets}")

if __name__ == "__main__":
    main()

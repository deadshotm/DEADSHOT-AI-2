#!/usr/bin/env python3
"""Bundle pinned CPU wake-word, Whisper Tiny ASR, and Silero VAD assets in the APK.

The user downloads only the Qwen Master Brain at runtime. Voice runtime assets are
included in the APK, copied to app-private storage on first opt-in, and verified.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import tarfile
import tempfile
import time
import urllib.error
import urllib.request
from pathlib import Path, PurePosixPath

KWS_URL = (
    "https://github.com/k2-fsa/sherpa-onnx/releases/download/kws-models/"
    "sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01.tar.bz2"
)
KWS_SIZE = 17_626_723
KWS_SHA256 = "f170013b4716e41b62b9bfd809687c207cef798ef9bc6534d524e17af9b6561a"
KWS_REVISION = "2024-01-01"
KWS_FILES = [
    "encoder-epoch-12-avg-2-chunk-16-left-64.onnx",
    "decoder-epoch-12-avg-2-chunk-16-left-64.onnx",
    "joiner-epoch-12-avg-2-chunk-16-left-64.onnx",
    "tokens.txt",
]
KWS_MAX_FILE = 32 * 1024 * 1024

WHISPER_REVISION = "65176e2deb88badc814a94058666cadccc29b61c"
WHISPER_BASE = f"https://huggingface.co/csukuangfj/sherpa-onnx-whisper-tiny/resolve/{WHISPER_REVISION}"
WHISPER_FILES = [
    ("tiny-encoder.int8.onnx", 12_937_772, "d24fb083ae3b1041fc24e97971d60e280c9342201fbb67b0ab428a8b4a51a434"),
    ("tiny-decoder.int8.onnx", 89_855_401, "d2fece8dd42771f1df975c6c0445770d0c292bf7547c2cae04a6c0cc57540925"),
    ("tiny-tokens.txt", 816_730, "b34b360dbb493e781e479794586d661700670d65564001f23024971d1f2fa126"),
]
SILERO_URL = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx"
SILERO_SIZE = 643_854
SILERO_SHA256 = "9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6"
MAX_BUNDLE_BYTES = 140 * 1024 * 1024
USER_AGENT = "DEADSHOT-AI-Android-Voice-Bundler/1.0"


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for block in iter(lambda: stream.read(128 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def _download_pinned_once(url: str, target: Path, size: int, sha256: str) -> None:
    target.parent.mkdir(parents=True, exist_ok=True)
    request = urllib.request.Request(url, headers={"User-Agent": USER_AGENT, "Accept-Encoding": "identity"})
    digest = hashlib.sha256()
    total = 0
    try:
        with urllib.request.urlopen(request, timeout=90) as response, target.open("wb") as output:
            content_length = response.headers.get("Content-Length")
            if content_length and int(content_length) != size:
                raise RuntimeError(f"Unexpected Content-Length for {target.name}: {content_length}")
            while True:
                block = response.read(128 * 1024)
                if not block:
                    break
                total += len(block)
                if total > size:
                    raise RuntimeError(f"{target.name} exceeded its pinned byte size.")
                digest.update(block)
                output.write(block)
            output.flush()
    except Exception:
        target.unlink(missing_ok=True)
        raise
    if total != size or digest.hexdigest().lower() != sha256.lower():
        target.unlink(missing_ok=True)
        raise RuntimeError(f"Integrity verification failed for {target.name}: size={total}, sha256={digest.hexdigest()}")


# Retry only transient upstream/network failures. Missing files, invalid lengths and
# integrity mismatches are deterministic failures and must never be retried or accepted.
RETRYABLE_HTTP_STATUS = frozenset({408, 425, 429, 500, 502, 503, 504})
MAX_DOWNLOAD_ATTEMPTS = 5
BASE_RETRY_DELAY_SECONDS = 5
MAX_RETRY_DELAY_SECONDS = 60


def _retry_delay(attempt: int, retry_after: str | None = None) -> int:
    if retry_after:
        try:
            return min(MAX_RETRY_DELAY_SECONDS, max(1, int(retry_after.strip())))
        except (TypeError, ValueError):
            pass
    return min(MAX_RETRY_DELAY_SECONDS, BASE_RETRY_DELAY_SECONDS * (2 ** attempt))


def download_pinned(url: str, target: Path, size: int, sha256: str) -> None:
    for attempt in range(MAX_DOWNLOAD_ATTEMPTS):
        try:
            _download_pinned_once(url, target, size, sha256)
            return
        except urllib.error.HTTPError as error:
            target.unlink(missing_ok=True)
            if error.code not in RETRYABLE_HTTP_STATUS or attempt == MAX_DOWNLOAD_ATTEMPTS - 1:
                raise
            retry_after = error.headers.get("Retry-After") if error.headers else None
            delay = _retry_delay(attempt, retry_after)
            print(
                f"Transient HTTP {error.code} while fetching {target.name}; "
                f"retry {attempt + 1}/{MAX_DOWNLOAD_ATTEMPTS - 1} in {delay}s."
            )
            time.sleep(delay)
        except (urllib.error.URLError, TimeoutError, ConnectionError) as error:
            target.unlink(missing_ok=True)
            if attempt == MAX_DOWNLOAD_ATTEMPTS - 1:
                raise
            delay = _retry_delay(attempt)
            print(
                f"Transient network error while fetching {target.name}: {error}; "
                f"retry {attempt + 1}/{MAX_DOWNLOAD_ATTEMPTS - 1} in {delay}s."
            )
            time.sleep(delay)



def extract_kws(archive_path: Path, destination: Path) -> list[dict]:
    destination.mkdir(parents=True, exist_ok=True)
    wanted = set(KWS_FILES)
    found: dict[str, Path] = {}
    with tarfile.open(archive_path, mode="r:bz2") as archive:
        for member in archive:
            name = PurePosixPath(member.name).name
            if name not in wanted:
                continue
            if name in found:
                raise RuntimeError(f"Duplicate wake-word file: {name}")
            if not member.isfile() or member.size <= 0 or member.size > KWS_MAX_FILE:
                raise RuntimeError(f"Unsafe or oversized wake-word file: {member.name}")
            source = archive.extractfile(member)
            if source is None:
                raise RuntimeError(f"Cannot read wake-word file: {name}")
            out_path = destination / name
            written = 0
            digest = hashlib.sha256()
            with source, out_path.open("wb") as output:
                while True:
                    block = source.read(64 * 1024)
                    if not block:
                        break
                    written += len(block)
                    if written > member.size or written > KWS_MAX_FILE:
                        raise RuntimeError(f"Wake-word archive member expanded unexpectedly: {name}")
                    digest.update(block)
                    output.write(block)
            if written != member.size:
                raise RuntimeError(f"Truncated wake-word file: {name}")
            found[name] = out_path
    missing = wanted - set(found)
    if missing:
        raise RuntimeError("Wake-word archive missing: " + ", ".join(sorted(missing)))
    return [{"file": name, "size_bytes": found[name].stat().st_size, "sha256": sha256_file(found[name])}
            for name in KWS_FILES]


def write_manifest(path: Path, payload: dict) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(payload, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


def bundle(app_module: Path) -> dict:
    if not (app_module / "build.gradle.kts").is_file():
        raise RuntimeError(f"Android app module not found: {app_module}")
    assets = app_module / "src" / "main" / "assets" / "audio" / "models"
    total_size = 0
    wake_dir = assets / "wake-word" / "deadshot-en"
    wake_manifest_path = wake_dir / "model-manifest.json"
    if not wake_manifest_path.is_file():
        raise RuntimeError("The pinned DEADSHOT wake-word model must be generated before offline voice bundling.")
    wake_manifest = json.loads(wake_manifest_path.read_text(encoding="utf-8"))
    if wake_manifest.get("model_id") != "deadshot-en-zipformer2" or wake_manifest.get("archive_sha256") != KWS_SHA256:
        raise RuntimeError("The bundled wake-word manifest does not match the pinned upstream model.")
    wake_files = wake_manifest.get("files", [])
    if {item.get("file") for item in wake_files} != set(KWS_FILES):
        raise RuntimeError("The bundled wake-word model manifest is incomplete.")
    for item in wake_files:
        model_file = wake_dir / item["file"]
        if not model_file.is_file() or model_file.stat().st_size != item["size_bytes"] or sha256_file(model_file) != item["sha256"]:
            raise RuntimeError("Bundled wake-word model asset failed manifest verification: " + item["file"])
    total_size += sum(item["size_bytes"] for item in wake_files)

    whisper_dir = assets / "whisper-tiny"
    whisper_files = []
    for name, size, sha256 in WHISPER_FILES:
        target = whisper_dir / name
        download_pinned(f"{WHISPER_BASE}/{name}", target, size, sha256)
        whisper_files.append({"file": name, "size_bytes": size, "sha256": sha256})
        total_size += size
    write_manifest(whisper_dir / "model-manifest.json", {
        "schema_version": 1, "model_id": "sherpa-whisper-tiny-int8",
        "revision": WHISPER_REVISION, "files": whisper_files
    })

    vad_dir = assets / "vad"
    vad_file = vad_dir / "silero_vad.onnx"
    download_pinned(SILERO_URL, vad_file, SILERO_SIZE, SILERO_SHA256)
    total_size += SILERO_SIZE
    write_manifest(vad_dir / "model-manifest.json", {
        "schema_version": 1, "model_id": "silero-vad-v4-16khz",
        "file": vad_file.name, "size_bytes": SILERO_SIZE, "sha256": SILERO_SHA256
    })
    if total_size > MAX_BUNDLE_BYTES:
        raise RuntimeError(f"Bundled audio model payload {total_size} exceeds the {MAX_BUNDLE_BYTES} byte safety limit.")
    return {"total_model_bytes": total_size, "wake_word_files": len(wake_files),
            "whisper_files": len(whisper_files), "silero_vad_bytes": SILERO_SIZE}


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--app-module", required=True, type=Path)
    args = parser.parse_args()
    try:
        result = bundle(args.app_module.resolve())
    except Exception as error:
        raise SystemExit(f"::error::Bundled offline voice model generation failed: {error}") from error
    print("Bundled and verified DEADSHOT Wake Word, Whisper Tiny ASR and Silero VAD model assets.")
    print(json.dumps(result, ensure_ascii=False))


if __name__ == "__main__":
    main()

#!/usr/bin/env python3
"""Generate the DEADSHOT KWS file from the pinned model's real SentencePiece BPE model.

This runs in CI, not on the Android phone. It downloads one checksum-pinned
model archive, extracts only bpe.model/tokens.txt without tar extraction, and
writes a tiny tokenized keyword asset into the Android app's assets directory.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import tempfile
import tarfile
import time
import urllib.error
import urllib.request
from pathlib import Path, PurePosixPath

ARCHIVE_URL = (
    "https://github.com/k2-fsa/sherpa-onnx/releases/download/kws-models/"
    "sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01.tar.bz2"
)
ARCHIVE_SIZE_BYTES = 17_626_723
ARCHIVE_SHA256 = "f170013b4716e41b62b9bfd809687c207cef798ef9bc6534d524e17af9b6561a"
MAX_MODEL_FILE_BYTES = 1024 * 1024
USER_AGENT = "DEADSHOT-AI-CI-WakeWord-Tokenizer/1.0"


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as source:
        for block in iter(lambda: source.read(128 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def token_vocabulary(tokens_text: str) -> set[str]:
    vocabulary: set[str] = set()
    for line in tokens_text.splitlines():
        fields = line.strip().split()
        if fields:
            vocabulary.add(fields[0])
    return vocabulary


def build_keyword_line(pieces: list[str], vocabulary: set[str]) -> str:
    """Validate SentencePiece pieces against the exact KWS token vocabulary."""
    if not pieces:
        raise ValueError("SentencePiece returned an empty DEADSHOT token sequence.")
    if not pieces[0].startswith("▁"):
        raise ValueError("DEADSHOT BPE sequence does not start with the word-boundary token.")
    if any(not piece or any(ch.isspace() for ch in piece) for piece in pieces):
        raise ValueError("SentencePiece returned an invalid whitespace-containing token.")
    missing = [piece for piece in pieces if piece not in vocabulary]
    if missing:
        raise ValueError("BPE pieces are absent from tokens.txt: " + ", ".join(missing))
    return " ".join(pieces) + "\n"


def validate_keyword_file(keyword_text: str, vocabulary: set[str]) -> bool:
    lines = [line.strip() for line in keyword_text.splitlines() if line.strip() and not line.lstrip().startswith("#")]
    if len(lines) != 1:
        return False
    pieces = lines[0].split()
    # For Sherpa's English BPE mode the keyword file contains only BPE pieces.
    # The original phrase is kept in the separate provenance manifest; "@..."
    # suffixes are used by other modeling units, not by BPE.
    return (
        bool(pieces)
        and pieces[0].startswith("▁")
        and all(piece in vocabulary for piece in pieces)
    )


def _download_pinned_archive_once(destination: Path) -> None:
    request = urllib.request.Request(
        ARCHIVE_URL,
        headers={"User-Agent": USER_AGENT, "Accept-Encoding": "identity"},
    )
    digest = hashlib.sha256()
    total = 0
    try:
        with urllib.request.urlopen(request, timeout=90) as response, destination.open("wb") as output:
            content_length = response.headers.get("Content-Length")
            if content_length and int(content_length) != ARCHIVE_SIZE_BYTES:
                raise RuntimeError(f"Unexpected archive Content-Length: {content_length}")
            while True:
                block = response.read(128 * 1024)
                if not block:
                    break
                total += len(block)
                if total > ARCHIVE_SIZE_BYTES:
                    raise RuntimeError("KWS archive exceeded the pinned byte size.")
                digest.update(block)
                output.write(block)
            output.flush()
    except (OSError, urllib.error.URLError, RuntimeError, ValueError) as error:
        destination.unlink(missing_ok=True)
        raise RuntimeError(f"Could not download pinned KWS archive: {error}") from error

    actual_hash = digest.hexdigest()
    if total != ARCHIVE_SIZE_BYTES or actual_hash.lower() != ARCHIVE_SHA256:
        destination.unlink(missing_ok=True)
        raise RuntimeError(
            "KWS archive integrity check failed: "
            f"size={total} (expected {ARCHIVE_SIZE_BYTES}), "
            f"sha256={actual_hash} (expected {ARCHIVE_SHA256})."
        )


def download_pinned_archive(destination: Path) -> None:
    """Retry transient network failures; never retry or accept an integrity mismatch."""
    attempts = 5
    for attempt in range(attempts):
        try:
            _download_pinned_archive_once(destination)
            return
        except RuntimeError as error:
            # Checksum/size mismatch is deterministic and must fail closed.
            if not str(error).startswith("Could not download pinned KWS archive:"):
                raise
            destination.unlink(missing_ok=True)
            if attempt + 1 >= attempts:
                raise RuntimeError(
                    f"Pinned KWS archive download failed after {attempts} attempts: {error}"
                ) from error
            delay_seconds = min(30, 5 * (2 ** attempt))
            print(
                f"Transient KWS archive download error (attempt {attempt + 1}/{attempts}); "
                f"retrying in {delay_seconds}s: {error}",
                flush=True,
            )
            time.sleep(delay_seconds)


def extract_tokenizer_files(archive_path: Path, destination: Path) -> tuple[Path, Path]:
    wanted = {"bpe.model", "tokens.txt"}
    found: dict[str, Path] = {}
    destination.mkdir(parents=True, exist_ok=True)
    try:
        with tarfile.open(archive_path, mode="r:bz2") as archive:
            for member in archive:
                name = PurePosixPath(member.name.replace("\\", "/")).name
                if name not in wanted:
                    continue
                if name in found:
                    raise RuntimeError(f"Duplicate {name} entries in KWS archive.")
                if not member.isfile() or member.size <= 0 or member.size > MAX_MODEL_FILE_BYTES:
                    raise RuntimeError(f"Unsafe or oversized KWS tokenizer entry: {member.name}")
                source = archive.extractfile(member)
                if source is None:
                    raise RuntimeError(f"Could not read KWS archive entry: {member.name}")
                output_path = destination / name
                written = 0
                with source, output_path.open("wb") as output:
                    while True:
                        block = source.read(64 * 1024)
                        if not block:
                            break
                        written += len(block)
                        if written > member.size or written > MAX_MODEL_FILE_BYTES:
                            raise RuntimeError(f"KWS archive entry expanded unexpectedly: {name}")
                        output.write(block)
                if written != member.size:
                    raise RuntimeError(f"Truncated KWS archive entry: {name}")
                found[name] = output_path
    except (tarfile.TarError, OSError) as error:
        raise RuntimeError(f"Could not inspect pinned KWS archive: {error}") from error

    missing = wanted - set(found)
    if missing:
        raise RuntimeError("Pinned KWS archive is missing: " + ", ".join(sorted(missing)))
    return found["bpe.model"], found["tokens.txt"]



KWS_RUNTIME_FILES = [
    "encoder-epoch-12-avg-2-chunk-16-left-64.onnx",
    "decoder-epoch-12-avg-2-chunk-16-left-64.onnx",
    "joiner-epoch-12-avg-2-chunk-16-left-64.onnx",
    "tokens.txt",
]
MAX_KWS_RUNTIME_FILE_BYTES = 32 * 1024 * 1024


def extract_kws_runtime_files(archive_path: Path, destination: Path) -> list[dict]:
    """Extract only pinned KWS network files needed by the on-device recognizer."""
    wanted = set(KWS_RUNTIME_FILES)
    found: dict[str, Path] = {}
    destination.mkdir(parents=True, exist_ok=True)
    try:
        with tarfile.open(archive_path, mode="r:bz2") as archive:
            for member in archive:
                name = PurePosixPath(member.name).name
                if name not in wanted:
                    continue
                if name in found:
                    raise RuntimeError(f"Duplicate KWS runtime asset: {name}")
                if not member.isfile() or member.size <= 0 or member.size > MAX_KWS_RUNTIME_FILE_BYTES:
                    raise RuntimeError(f"Unsafe or oversized KWS runtime asset: {member.name}")
                source = archive.extractfile(member)
                if source is None:
                    raise RuntimeError(f"Could not read KWS runtime asset: {name}")
                target = destination / name
                written = 0
                with source, target.open("wb") as output:
                    while True:
                        block = source.read(64 * 1024)
                        if not block:
                            break
                        written += len(block)
                        if written > member.size or written > MAX_KWS_RUNTIME_FILE_BYTES:
                            raise RuntimeError(f"KWS runtime asset expanded unexpectedly: {name}")
                        output.write(block)
                if written != member.size:
                    raise RuntimeError(f"Truncated KWS runtime asset: {name}")
                found[name] = target
    except (tarfile.TarError, OSError) as error:
        raise RuntimeError(f"Could not inspect pinned KWS runtime archive: {error}") from error
    missing = wanted - set(found)
    if missing:
        raise RuntimeError("Pinned KWS archive is missing runtime files: " + ", ".join(sorted(missing)))
    return [{"file": name, "size_bytes": found[name].stat().st_size, "sha256": sha256_file(found[name])}
            for name in KWS_RUNTIME_FILES]


def generate(app_module: Path) -> dict:
    if not (app_module / "build.gradle.kts").is_file():
        raise RuntimeError(f"Android app module not found: {app_module}")

    try:
        import sentencepiece as spm
    except ImportError as error:
        raise RuntimeError(
            "SentencePiece is required in CI. Install the pinned sentencepiece package before this step."
        ) from error

    with tempfile.TemporaryDirectory(prefix="deadshot-kws-bpe-") as temporary:
        work = Path(temporary)
        archive_path = work / "wake-word.tar.bz2"
        tokenizer_dir = work / "tokenizer"
        download_pinned_archive(archive_path)
        bpe_path, tokens_path = extract_tokenizer_files(archive_path, tokenizer_dir)

        tokens_text = tokens_path.read_text(encoding="utf-8")
        vocabulary = token_vocabulary(tokens_text)
        processor = spm.SentencePieceProcessor(model_file=str(bpe_path))
        pieces = list(processor.encode("DEADSHOT", out_type=str))
        keyword_text = build_keyword_line(pieces, vocabulary)
        if not validate_keyword_file(keyword_text, vocabulary):
            raise RuntimeError("Generated keyword file failed its final token/vocabulary validation.")

        audio_assets = app_module / "src" / "main" / "assets" / "audio"
        audio_assets.mkdir(parents=True, exist_ok=True)
        wake_assets = audio_assets / "models" / "wake-word" / "deadshot-en"
        wake_files = extract_kws_runtime_files(archive_path, wake_assets)
        wake_manifest = {
            "schema_version": 1,
            "model_id": "deadshot-en-zipformer2",
            "language": "en",
            "phrase": "DEADSHOT",
            "archive_sha256": ARCHIVE_SHA256,
            "files": wake_files,
        }
        (wake_assets / "model-manifest.json").write_text(
            json.dumps(wake_manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8"
        )
        keyword_path = audio_assets / "deadshot-keywords.txt"
        manifest_path = audio_assets / "deadshot-keywords-manifest.json"

        keyword_tmp = keyword_path.with_suffix(".txt.part")
        manifest_tmp = manifest_path.with_suffix(".json.part")
        keyword_tmp.write_text(keyword_text, encoding="utf-8", newline="\n")
        keyword_sha256 = sha256_file(keyword_tmp)
        manifest = {
            "schema_version": 1,
            "phrase": "DEADSHOT",
            "tokens_type": "bpe",
            "generator": "SentencePiece",
            "sentencepiece_version": getattr(spm, "__version__", "unknown"),
            "model_archive_url": ARCHIVE_URL,
            "model_archive_size_bytes": ARCHIVE_SIZE_BYTES,
            "model_archive_sha256": ARCHIVE_SHA256,
            "bpe_model_sha256": sha256_file(bpe_path),
            "tokens_sha256": sha256_file(tokens_path),
            "keyword_file": keyword_path.name,
            "keyword_file_sha256": keyword_sha256,
            "token_pieces": pieces,
            "notice": "Generated from the pinned sherpa-onnx BPE model in CI. This is a keyword configuration, not evidence of wake-word accuracy.",
        }
        manifest_tmp.write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        keyword_tmp.replace(keyword_path)
        manifest_tmp.replace(manifest_path)

        return {
            "keyword_file": str(keyword_path),
            "keyword_sha256": keyword_sha256,
            "token_pieces": pieces,
            "manifest_file": str(manifest_path),
        }


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--app-module", required=True, type=Path)
    args = parser.parse_args()
    try:
        result = generate(args.app_module.resolve())
    except Exception as error:
        raise SystemExit(f"::error::DEADSHOT KWS BPE generation failed: {error}") from error
    print("Generated a vocabulary-checked DEADSHOT KWS keyword file.")
    print(json.dumps(result, ensure_ascii=False))


if __name__ == "__main__":
    main()

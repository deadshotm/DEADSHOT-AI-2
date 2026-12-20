#!/usr/bin/env python3
"""Prepare and validate the Android project stored in DEADSHOT source archives."""
from __future__ import annotations

import argparse
import base64
import json
import os
import re
import shutil
import sys
import zipfile
import xml.etree.ElementTree as ET
from pathlib import Path, PurePosixPath

PREFERRED = (
    "DEADSHOT_AI_Integrated_Development_Source.zip",
    "DEADSHOT_AI_First_Personal_Release_Source.zip",
    "DEADSHOT_Premium_UI_Source_Fixed.zip",
    "DEADSHOT_Premium_UI_Source_Initial.zip",
)

def fail(message: str) -> None:
    print(f"::error::{message}", file=sys.stderr)
    raise SystemExit(1)

def is_project(root: Path) -> bool:
    settings = (root / "settings.gradle").is_file() or (root / "settings.gradle.kts").is_file()
    app = (root / "app" / "build.gradle").is_file() or (root / "app" / "build.gradle.kts").is_file()
    return settings and app

def safe_extract(archive: Path, destination: Path) -> None:
    destination.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(archive) as zf:
        for info in zf.infolist():
            name = info.filename.replace("\\", "/")
            member = PurePosixPath(name)
            if member.is_absolute() or ".." in member.parts:
                fail(f"Unsafe path in source archive: {name}")
            target = (destination / Path(*member.parts)).resolve()
            if destination.resolve() not in target.parents and target != destination.resolve():
                fail(f"Archive path escapes extraction directory: {name}")
        zf.extractall(destination)

def find_project(search_root: Path) -> Path | None:
    if is_project(search_root):
        return search_root
    overlay_root = (search_root / "source-overlay").resolve()
    for settings in list(search_root.rglob("settings.gradle")) + list(search_root.rglob("settings.gradle.kts")):
        candidate = settings.parent
        resolved_candidate = candidate.resolve()
        # The tracked overlay is copied into the extracted project; it is not
        # itself the source project. Do not mistake its Gradle settings overlay
        # for the project root when the source ZIP is still to be extracted.
        if resolved_candidate == overlay_root or overlay_root in resolved_candidate.parents:
            continue
        if is_project(candidate):
            return candidate
    return None

def apply_overlay(repo: Path, project: Path) -> int:
    """Apply tracked source-overlay files to the extracted project without editing source ZIPs."""
    archive = repo / "source-overlay.zip"
    parts = sorted(repo.glob("source-overlay.b64.*"))
    if parts:
        encoded = "".join(part.read_text(encoding="ascii").strip() for part in parts)
        archive = repo / ".ci" / "source-overlay.zip"
        archive.parent.mkdir(parents=True, exist_ok=True)
        try:
            archive.write_bytes(base64.b64decode(encoded, validate=True))
        except Exception as exc:
            fail(f"Invalid source-overlay base64 bundle: {exc}")
    overlay = repo / "source-overlay"
    if archive.is_file():
        overlay = repo / ".ci" / "source-overlay"
        if overlay.exists():
            shutil.rmtree(overlay)
        safe_extract(archive, overlay)
    elif not overlay.exists():
        return 0
    if not overlay.is_dir() or overlay.is_symlink():
        fail("source-overlay must be a real directory, not a symlink.")
    project_root = project.resolve()
    copied = 0
    for source in sorted(overlay.rglob("*")):
        if source.is_symlink():
            fail(f"Symlinks are not allowed in source-overlay: {source.relative_to(repo)}")
        if not source.is_file():
            continue
        relative = source.relative_to(overlay)
        if relative.is_absolute() or ".." in relative.parts:
            fail(f"Unsafe source-overlay path: {relative}")
        destination = project_root / Path(*relative.parts)
        resolved_destination = destination.resolve()
        try:
            resolved_destination.relative_to(project_root)
        except ValueError:
            fail(f"source-overlay target escapes Android project: {relative}")
        destination.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(source, destination)
        copied += 1

    # Apply small follow-up overrides from the tracked source-overlay directory
    # after the packed base overlay, so a targeted fix need not rebuild the ZIP.
    patch_overlay = repo / "source-overlay"
    if patch_overlay.exists() and patch_overlay.resolve() != overlay.resolve():
        if not patch_overlay.is_dir() or patch_overlay.is_symlink():
            fail("source-overlay override must be a real directory, not a symlink.")
        for source in sorted(patch_overlay.rglob("*")):
            if source.is_symlink():
                fail(f"Symlinks are not allowed in source-overlay: {source.relative_to(repo)}")
            if not source.is_file():
                continue
            relative = source.relative_to(patch_overlay)
            if relative.is_absolute() or ".." in relative.parts:
                fail(f"Unsafe source-overlay path: {relative}")
            destination = project_root / Path(*relative.parts)
            resolved_destination = destination.resolve()
            try:
                resolved_destination.relative_to(project_root)
            except ValueError:
                fail(f"source-overlay target escapes Android project: {relative}")
            destination.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(source, destination)
            copied += 1
    return copied



def apply_integration_ui_status(project: Path) -> None:
    """Keep the first-run status copy aligned with the connected core integration."""
    target = project / "app" / "src" / "main" / "java" / "com" / "deadshot" / "ai" / "MainActivity.kt"
    if not target.is_file():
        fail("MainActivity.kt is missing; cannot synchronize the integration status copy.")
    text = target.read_text(encoding="utf-8")
    # A complete branded MainActivity overlay supersedes the legacy copy-only patch.
    if (
        'startDestination = "home"' in text
        and 'composable("home")' in text
        and "DeadshotHomeScreen(" in text
        and "CreatorStudioScreen(" in text
        and 'Triple("Home", "home"' in text
    ):
        print("Owner-approved Home/Orb/navigation overlay detected; legacy status-copy patch is not required.")
        return
    if "SectionHeading(\"SYSTEM SHORTCUTS\"" in text and "DeadshotOrb(state = if (ready)" in text:
        print("Premium DEADSHOT UI overlay detected; legacy status-copy patch is not required.")
        return
    if 'startDestination = "chat"' in text and "ConversationHistoryScreen()" in text and "CreatorStudioScreen(" in text:
        print("Four-screen DEADSHOT shell detected; legacy module/home status patch is not required.")
        return
    replacements = [
        (
            'Module("Central AI Brain", "Reasoning, planning and model routing", "ENGINE NOT CONNECTED",\n        "The orchestration interfaces are reserved. A real local or online model runtime must be integrated and tested before this module can answer requests.")',
            'Module("Central AI Brain", "Independent local-first reasoning and model routing", "MODEL NOT READY",\n        "Local GGUF inference is the primary brain; Gemini is optional. Import and load a compatible local model before offline responses can run.")'
        ),
        (
            'Module("Personal Memory", "Working, personal, project and knowledge memory", "FOUNDATION PENDING",\n        "Persistent encrypted memory, review, export and deletion controls must be implemented before storing personal data.")',
            'Module("Personal Memory", "Opt-in encrypted local chat memory", "ENCRYPTED LOCAL MEMORY",\n        "Chat exchanges are saved only when selected, encrypted on this device, retrieved by keyword for relevant private prompts, and can be individually or fully deleted.")'
        ),
        (
            'Module("Knowledge Engine", "Research, files and document understanding", "NOT CONNECTED",\n        "Local document indexing and optional online research need separate connectors and source tracking.")',
            'Module("Knowledge Engine", "Offline capability catalogue and local metadata retrieval", "LOCAL CATALOGUE",\n        "The bundled catalogue can provide keyword-matched module metadata to the brain. It contains no verified factual knowledge documents; planned modules are not active. Semantic retrieval and web research are not included.")'
        ),
        (
            'if (runtime.brain.health().canGenerateModelResponses) "Gemini provider configured · online chat available" else "AI provider not connected · open AI setup to configure",',
            'when {\n                runtime.brain.health().localModelReady && runtime.brain.health().optionalOnlineModelReady -> "LOCAL AI READY · GEMINI OPTIONAL"\n                runtime.brain.health().localModelReady -> "LOCAL AI READY · OFFLINE"\n                runtime.brain.health().optionalOnlineModelReady -> "OPTIONAL GEMINI READY · LOCAL MODEL NOT LOADED"\n                else -> "NO MODEL READY · IMPORT GGUF OR CONNECT OPTIONAL GEMINI"\n            },'
        ),
        (
            'Text("This foundation build is not yet an operational AI assistant.", color = Color(0xFFFFC66D), fontSize = 11.sp)',
            'Text(\n            "Core integration is connected. Offline chat requires a compatible GGUF model to be imported and loaded; on-device inference still needs testing on your phone.",\n            color = Color(0xFFFFC66D), fontSize = 11.sp\n        )'
        ),
        (
            '    val onlineReady = runtime.brain.health().canGenerateModelResponses\n    val currentModules = modules.map { module ->\n        when (module.name) {\n            "Central AI Brain" -> if (onlineReady) module.copy(\n                state = "ONLINE PROVIDER CONFIGURED",\n                detail = "Gemini is configured for online chat. Local/offline GGUF inference is a separate pending integration."\n            ) else module\n            "Knowledge Engine" -> module.copy(\n                state = "NOT CONNECTED",\n                detail = "Knowledge catalogue and retrieval are not yet wired into live model prompts."\n            )\n            else -> module\n        }\n    }',
            '    val health = runtime.brain.health()\n    val brainState = when {\n        health.localModelReady && health.optionalOnlineModelReady -> "LOCAL AI READY · GEMINI OPTIONAL"\n        health.localModelReady -> "LOCAL AI READY · OFFLINE"\n        health.optionalOnlineModelReady -> "OPTIONAL GEMINI READY · LOCAL MODEL NOT LOADED"\n        else -> "MODEL NOT READY"\n    }\n    val currentModules = modules.map { module ->\n        when (module.name) {\n            "Central AI Brain" -> module.copy(\n                state = brainState,\n                detail = "The local GGUF provider is the primary independent brain. Gemini is optional and is added only when configured. Confidential prompts are routed to local AI only."\n            )\n            else -> module\n        }\n    }'
        )
    ]
    for old, new in replacements:
        if old in text:
            text = text.replace(old, new, 1)
        elif new not in text:
            fail("MainActivity status copy did not match the expected source; refusing a partial integration patch.")
    target.write_text(text, encoding="utf-8")
    print("Synchronized Home and Modules status copy with the independent local-first integration.")

def prepare(repo: Path, output: Path) -> None:
    existing = find_project(repo)
    if existing:
        project = existing
    else:
        archives = [repo / name for name in PREFERRED if (repo / name).is_file()]
        if not archives:
            archives = sorted(repo.glob("*.zip"))
        if not archives:
            fail("No Android project found and no source ZIP archive exists in the repository.")
        work = repo / ".ci" / "incoming"
        if work.exists():
            shutil.rmtree(work)
        work.mkdir(parents=True)
        project = None
        tried = []
        for archive in archives:
            extract_dir = work / archive.stem
            try:
                safe_extract(archive, extract_dir)
                candidate = find_project(extract_dir)
                tried.append(f"{archive.name}: {'project found' if candidate else 'no Gradle Android project'}")
                if candidate:
                    project = candidate
                    break
            except (zipfile.BadZipFile, OSError) as exc:
                tried.append(f"{archive.name}: {exc}")
        if project is None:
            fail("Could not locate settings.gradle(.kts) plus app/build.gradle(.kts) in source ZIPs. " + "; ".join(tried))
    # Preserve the original ZIP. Apply reviewable tracked source changes only in the CI workspace.
    project = project.resolve()
    overlay_count = apply_overlay(repo, project)
    apply_integration_ui_status(project)
    print(f"Applied {overlay_count} tracked source-overlay file(s).")
    output.parent.mkdir(parents=True, exist_ok=True)
    with output.open("a", encoding="utf-8") as stream:
        stream.write(f"project_root={project}\n")
    print(f"Android project root: {project}")

def sdk(project: Path, output: Path) -> None:
    gradle_files = [
        project / "app" / "build.gradle.kts", project / "app" / "build.gradle",
        project / "build.gradle.kts", project / "build.gradle"
    ]
    text = "\n".join(
        p.read_text(encoding="utf-8", errors="replace")
        for p in gradle_files if p.is_file()
    )

    def required(pattern: str, label: str) -> str:
        match = re.search(pattern, text, re.MULTILINE)
        if not match:
            fail(f"Could not detect {label} from the Android Gradle configuration.")
        return match.group(1)

    compile_sdk = required(r'\bcompileSdk(?:Version)?\s*(?:=\s*|\(\s*)([0-9]+)', "compileSdk")
    min_sdk = required(r'\bminSdk(?:Version)?\s*(?:=\s*|\(\s*)([0-9]+)', "minSdk")
    target_sdk = required(r'\btargetSdk(?:Version)?\s*(?:=\s*|\(\s*)([0-9]+)', "targetSdk")
    if int(min_sdk) > int(target_sdk):
        fail(f"Invalid Android SDK range: minSdk {min_sdk} exceeds targetSdk {target_sdk}.")

    build_tools_match = re.search(r'\bbuildToolsVersion\s*(?:=\s*)["\']([0-9.]+)["\']', text)
    ndk_match = re.search(r'\bndkVersion\s*(?:=\s*)["\']([^"\']+)["\']', text)
    cmake_match = re.search(
        r'\bcmake\s*\{[^}]*?\bversion\s*=\s*["\']([^"\']+)["\']',
        text, re.DOTALL
    )
    build_tools = build_tools_match.group(1) if build_tools_match else ""
    ndk_version = ndk_match.group(1) if ndk_match else ""
    cmake_version = cmake_match.group(1) if cmake_match else ""

    platform_match = re.search(r'-DANDROID_PLATFORM=android-([0-9]+)', text)
    if platform_match and int(platform_match.group(1)) != int(min_sdk):
        fail(
            f"Native CMake ANDROID_PLATFORM android-{platform_match.group(1)} "
            f"does not match minSdk {min_sdk}."
        )

    values = {
        "compile_sdk": compile_sdk,
        "min_sdk": min_sdk,
        "target_sdk": target_sdk,
        "build_tools": build_tools,
        "ndk_version": ndk_version,
        "cmake_version": cmake_version,
    }
    with output.open("a", encoding="utf-8") as stream:
        for key, value in values.items():
            stream.write(f"{key}={value}\n")
    print(
        f"Detected compileSdk={compile_sdk}, minSdk={min_sdk}, targetSdk={target_sdk}, "
        f"buildTools={build_tools or 'runner default'}, "
        f"NDK={ndk_version or 'not required'}, CMake={cmake_version or 'not required'}"
    )

def validate_android_entry_points(project: Path) -> None:
    """Fail CI if the installed app cannot launch or Android cannot discover its accessibility service."""
    android_ns = "{http://schemas.android.com/apk/res/android}"
    main_dir = project / "app" / "src" / "main"
    manifest_path = main_dir / "AndroidManifest.xml"
    try:
        manifest = ET.parse(manifest_path).getroot()
    except (ET.ParseError, OSError) as exc:
        fail(f"AndroidManifest.xml is invalid or unreadable: {exc}")

    application = manifest.find("application")
    if application is None:
        fail("AndroidManifest.xml has no application element.")

    activity = next((
        item for item in application.findall("activity")
        if item.get(android_ns + "name") == "com.deadshot.ai.MainActivity"
    ), None)
    if activity is None:
        fail("Launcher activity com.deadshot.ai.MainActivity is missing from the manifest.")
    if activity.get(android_ns + "exported") != "true":
        fail("MainActivity must set android:exported=\"true\".")
    has_launcher = any(
        any(action.get(android_ns + "name") == "android.intent.action.MAIN" for action in intent.findall("action")) and
        any(category.get(android_ns + "name") == "android.intent.category.LAUNCHER" for category in intent.findall("category"))
        for intent in activity.findall("intent-filter")
    )
    if not has_launcher:
        fail("MainActivity must declare both MAIN and LAUNCHER in the same intent-filter.")

    service_name = "com.deadshot.ai.core.device.DeadshotAccessibilityService"
    service = next((
        item for item in application.findall("service")
        if item.get(android_ns + "name") == service_name
    ), None)
    if service is None:
        fail("DEADSHOT AccessibilityService declaration is missing from the manifest.")
    if service.get(android_ns + "permission") != "android.permission.BIND_ACCESSIBILITY_SERVICE":
        fail("DEADSHOT AccessibilityService must be protected by BIND_ACCESSIBILITY_SERVICE.")
    if service.get(android_ns + "exported") != "true":
        fail("DEADSHOT AccessibilityService must set android:exported=\"true\".")
    if not any(
        action.get(android_ns + "name") == "android.accessibilityservice.AccessibilityService"
        for intent in service.findall("intent-filter")
        for action in intent.findall("action")
    ):
        fail("DEADSHOT AccessibilityService intent filter is missing the platform service action.")
    metadata_ok = any(
        metadata.get(android_ns + "name") == "android.accessibilityservice" and
        metadata.get(android_ns + "resource") == "@xml/deadshot_accessibility_service"
        for metadata in service.findall("meta-data")
    )
    if not metadata_ok:
        fail("DEADSHOT AccessibilityService XML metadata reference is missing.")

    config_path = main_dir / "res" / "xml" / "deadshot_accessibility_service.xml"
    try:
        config = ET.parse(config_path).getroot()
    except (ET.ParseError, OSError) as exc:
        fail(f"DEADSHOT accessibility-service XML is invalid or missing: {exc}")
    if config.get(android_ns + "canRetrieveWindowContent") != "true":
        fail("DEADSHOT AccessibilityService must declare canRetrieveWindowContent=true.")
    if config.get(android_ns + "canPerformGestures") != "true":
        fail("DEADSHOT AccessibilityService must declare canPerformGestures=true.")

    capture_permission = "android.permission.FOREGROUND_SERVICE_MEDIA_PROJECTION"
    if not any(
        permission.get(android_ns + "name") == capture_permission
        for permission in manifest.findall("uses-permission")
    ):
        fail("One-shot screen vision requires FOREGROUND_SERVICE_MEDIA_PROJECTION permission.")

    capture_service_name = "com.deadshot.ai.core.device.OneShotScreenCaptureService"
    capture_service = next((
        item for item in application.findall("service")
        if item.get(android_ns + "name") == capture_service_name
    ), None)
    if capture_service is None:
        fail("One-shot screen capture foreground service is missing from AndroidManifest.xml.")
    if capture_service.get(android_ns + "exported") != "false":
        fail("One-shot screen capture service must be non-exported.")
    if capture_service.get(android_ns + "foregroundServiceType") != "mediaProjection":
        fail("One-shot screen capture service must declare foregroundServiceType=mediaProjection.")


def validate(project: Path, repo: Path) -> None:
    if not is_project(project):
        fail(f"Invalid Android project root: {project}")
    if not (project / "app" / "src" / "main" / "AndroidManifest.xml").is_file():
        fail("AndroidManifest.xml is missing from app/src/main/.")
    validate_android_entry_points(project)
    json_files = []
    for base in (repo, project):
        if base.exists():
            json_files.extend(base.glob("*.json"))
    checked = set()
    for file in json_files:
        if file.resolve() in checked:
            continue
        checked.add(file.resolve())
        try:
            json.loads(file.read_text(encoding="utf-8"))
        except Exception as exc:
            fail(f"Invalid JSON in {file}: {exc}")
    knowledge_dir = project / "app" / "src" / "main" / "assets" / "knowledge"
    required_knowledge_assets = (
        "knowledge_manifest.json",
        "core_knowledge_catalog.json",
        "knowledge_runtime_config.json",
        "knowledge_document_schema.json",
    )
    for name in required_knowledge_assets:
        asset = knowledge_dir / name
        if not asset.is_file():
            fail(f"Required bundled Knowledge asset is missing: {asset}")
        try:
            parsed = json.loads(asset.read_text(encoding="utf-8"))
        except Exception as exc:
            fail(f"Invalid Knowledge asset JSON in {asset}: {exc}")
        if not isinstance(parsed, dict):
            fail(f"Knowledge asset must contain a JSON object: {asset}")
        checked.add(asset.resolve())

    manifest = json.loads((knowledge_dir / "knowledge_manifest.json").read_text(encoding="utf-8"))
    catalog = json.loads((knowledge_dir / "core_knowledge_catalog.json").read_text(encoding="utf-8"))
    if not isinstance(manifest.get("categories"), list):
        fail("Knowledge manifest must contain a categories array.")
    if not isinstance(catalog.get("modules"), list):
        fail("Knowledge catalogue must contain a modules array.")
    print(f"Android project structure valid; checked {len(checked)} JSON files including bundled Knowledge assets.")

def main() -> None:
    parser = argparse.ArgumentParser()
    sub = parser.add_subparsers(dest="command", required=True)
    p = sub.add_parser("prepare")
    p.add_argument("--repo-root", required=True)
    p.add_argument("--github-output", required=True)
    s = sub.add_parser("sdk")
    s.add_argument("--project-root", required=True)
    s.add_argument("--github-output", required=True)
    v = sub.add_parser("validate")
    v.add_argument("--project-root", required=True)
    v.add_argument("--repo-root", default=os.environ.get("GITHUB_WORKSPACE", "."))
    args = parser.parse_args()
    if args.command == "prepare":
        prepare(Path(args.repo_root).resolve(), Path(args.github_output))
    elif args.command == "sdk":
        sdk(Path(args.project_root).resolve(), Path(args.github_output))
    else:
        validate(Path(args.project_root).resolve(), Path(args.repo_root).resolve())

if __name__ == "__main__":
    main()

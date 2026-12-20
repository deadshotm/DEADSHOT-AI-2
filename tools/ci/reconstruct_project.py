#!/usr/bin/env python3
"""Reconstruct the complete Android project from the verified base ZIP plus overlays."""
from __future__ import annotations

import argparse
import shutil
import sys
from pathlib import Path

def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--repo-root", type=Path, required=True)
    parser.add_argument("--github-output", type=Path, required=True)
    args = parser.parse_args()
    repo = args.repo_root.resolve()

    helper_dir = repo / "tools" / "ci"
    sys.path.insert(0, str(helper_dir))
    import universal_project as project_tools

    preferred = (
        "DEADSHOT_AI_Integrated_Development_Source.zip",
        "DEADSHOT_AI_First_Personal_Release_Source.zip",
        "DEADSHOT_Premium_UI_Source_Fixed.zip",
        "DEADSHOT_Premium_UI_Source_Initial.zip",
    )
    archives = [repo / name for name in preferred if (repo / name).is_file()]
    if not archives:
        raise SystemExit("No verified DEADSHOT source archive was restored.")

    work = repo / ".ci" / "incoming"
    if work.exists():
        shutil.rmtree(work)
    work.mkdir(parents=True, exist_ok=True)

    project = None
    attempts: list[str] = []
    for archive in archives:
        extract_dir = work / archive.stem
        try:
            project_tools.safe_extract(archive, extract_dir)
            candidate = project_tools.find_project(extract_dir)
            attempts.append(f"{archive.name}: {'project found' if candidate else 'no Android Gradle project'}")
            if candidate:
                project = candidate
                break
        except Exception as error:
            attempts.append(f"{archive.name}: {type(error).__name__}: {error}")
    if project is None:
        raise SystemExit("Could not reconstruct Android project from verified archives. " + "; ".join(attempts))

    # Apply the verified packed overlay, then the separately reviewable direct overlay.
    overlay_count = project_tools.apply_overlay(repo, project)
    project_tools.apply_integration_ui_status(project)
    project = project.resolve()

    args.github_output.parent.mkdir(parents=True, exist_ok=True)
    with args.github_output.open("a", encoding="utf-8") as stream:
        stream.write(f"project_root={project}\n")
        stream.write("source_mode=verified-archive-plus-complete-overlays\n")

    print("Selected complete archived Android project; repository-root partial Gradle files were ignored.")
    print(f"Applied {overlay_count} source-overlay files.")
    print(f"Android project root: {project}")

if __name__ == "__main__":
    main()

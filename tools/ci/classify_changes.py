"""Keep the core check present; skip Gradle only for a proven documentation-only diff."""
from __future__ import annotations

import argparse
import json
import os
from pathlib import Path, PurePosixPath
import re
import subprocess

ROOT_DOCUMENTS = {"README.md", "README_EN.md", "CHANGELOG.md", "AGENTS.md"}


def documentation_only(paths: list[str]) -> bool:
    def is_documentation(path: str) -> bool:
        item = PurePosixPath(path)
        if item.is_absolute() or ".." in item.parts or "\\" in path:
            return False
        if path in ROOT_DOCUMENTS:
            return True
        # Licensing evidence is part of the distribution gate.
        return (path.startswith("docs/") and not path.startswith("docs/licensing/")
                and item.suffix == ".md") or (
                    path.startswith(".agents/skills/") and item.name == "SKILL.md")
    return bool(paths) and all(is_documentation(path) for path in paths)


def select_scope(event_name: str, event: dict, head: str, root: Path) -> tuple[bool, str]:
    if event_name == "pull_request":
        base = event.get("pull_request", {}).get("base", {}).get("sha", "")
    elif event_name == "push" and not event.get("ref", "").startswith("refs/tags/"):
        base = event.get("before", "")
    else:
        return True, "manual, reusable, tag, or unrecognized event: full regression"
    if not all(isinstance(sha, str) and re.fullmatch(r"[0-9a-fA-F]{40,64}", sha)
               and set(sha) != {"0"} for sha in (base, head)):
        return True, "missing or invalid comparison commits: full regression"
    try:
        result = subprocess.run(
            ["git", "diff", "--no-ext-diff", "--name-only", "--no-renames", "-z", base, head, "--"],
            cwd=root, check=True, capture_output=True, timeout=20,
        )
        paths = [path.decode("utf-8", errors="strict") for path in result.stdout.split(b"\0") if path]
    except (OSError, subprocess.SubprocessError, UnicodeError):
        return True, "comparison unavailable: full regression"
    if documentation_only(paths):
        return False, f"documentation only ({len(paths)} paths): maintenance checks remain enabled"
    return True, "source, configuration, assets, or unknown changes: full regression"


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--event-name", default=os.environ.get("GITHUB_EVENT_NAME", ""))
    parser.add_argument("--event-path", type=Path, default=os.environ.get("GITHUB_EVENT_PATH"))
    parser.add_argument("--head", default=os.environ.get("GITHUB_SHA", ""))
    parser.add_argument("--force-full", action="store_true",
                        default=os.environ.get("FORCE_FULL_REGRESSION") == "true")
    args = parser.parse_args()
    try:
        event = json.loads(args.event_path.read_text(encoding="utf-8")) if args.event_path else {}
        if not isinstance(event, dict):
            raise ValueError("event must be an object")
        run, reason = (True, "explicit full regression") if args.force_full else select_scope(
            args.event_name, event, args.head, Path.cwd())
    except (OSError, ValueError, TypeError, AttributeError):
        run, reason = True, "event data unavailable: full regression"
    output = f"run_regression={str(run).lower()}\n"
    if os.environ.get("GITHUB_OUTPUT"):
        with Path(os.environ["GITHUB_OUTPUT"]).open("a", encoding="utf-8", newline="\n") as stream:
            stream.write(output)
    print(output.strip())
    print(reason)


if __name__ == "__main__":
    main()

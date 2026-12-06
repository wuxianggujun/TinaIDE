"""Install the project's pinned official host CMake; no administrator access needed."""
from __future__ import annotations

import argparse
import os
import platform
import subprocess
from pathlib import Path

from common import REPO_ROOT, cmake_version, download_archive, extract_archive


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--cache-dir", type=Path, default=REPO_ROOT / "build/cmake/downloads")
    parser.add_argument("--install-dir", type=Path, default=REPO_ROOT / "build/cmake/host")
    parser.add_argument("--github-actions", action="store_true")
    args = parser.parse_args()
    system = platform.system()
    if platform.machine().lower() not in ("amd64", "x86_64") or system not in ("Windows", "Linux"):
        parser.error("Host installer currently supports Windows/Linux x86_64")
    version = cmake_version()
    suffix = "windows-x86_64.zip" if system == "Windows" else "linux-x86_64.tar.gz"
    directory_name = f"cmake-{version}-{suffix.split('.')[0]}"
    executable_name = "cmake.exe" if system == "Windows" else "cmake"
    executable = args.install_dir.resolve() / directory_name / "bin" / executable_name
    modules = executable.parent.parent / "share" / f"cmake-{'.'.join(version.split('.')[:2])}" / "Modules/CMake.cmake"
    if not executable.is_file() or not modules.is_file():
        archive = download_archive(f"cmake-{version}-{suffix}", args.cache_dir.resolve())
        extract_archive(archive, args.install_dir.resolve())
    result = subprocess.run([str(executable), "--version"], check=True, text=True, capture_output=True)
    if result.stdout.splitlines()[0] != f"cmake version {version}":
        raise ValueError(f"Unexpected CMake version: {result.stdout}")
    print(result.stdout.strip())
    print(f"CMake bin: {executable.parent}")
    if args.github_actions:
        with Path(os.environ["GITHUB_PATH"]).open("a", encoding="utf-8") as output:
            output.write(str(executable.parent) + "\n")


if __name__ == "__main__":
    main()

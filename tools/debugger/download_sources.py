"""Fetch the pinned LLVM release and extract only projects used by LLDB."""
from __future__ import annotations

import argparse
import hashlib
import shutil
import tarfile
import urllib.request
from pathlib import Path

from build_android import SOURCE_SHA256, VERSION


def download_sources(cache: Path, destination: Path) -> Path:
    name = f"llvm-project-{VERSION}.src.tar.xz"
    archive = cache / name
    cache.mkdir(parents=True, exist_ok=True)
    if not archive.is_file():
        url = f"https://github.com/llvm/llvm-project/releases/download/llvmorg-{VERSION}/{name}"
        partial = archive.with_suffix(".download")
        with urllib.request.urlopen(url, timeout=60) as response, partial.open("wb") as output:
            shutil.copyfileobj(response, output)
        partial.replace(archive)
    with archive.open("rb") as stream:
        actual = hashlib.file_digest(stream, "sha256").hexdigest()
    if actual != SOURCE_SHA256:
        raise ValueError(f"LLVM source SHA-256 mismatch: {archive}")
    destination.mkdir(parents=True, exist_ok=True)
    projects = {"llvm", "clang", "lldb", "cmake", "third-party"}
    with tarfile.open(archive) as source:
        for member in source:
            parts = Path(member.name).parts
            if len(parts) < 2 or parts[1] not in projects:
                continue
            if any(part in {"test", "unittests", "benchmarks"} for part in parts[2:]):
                continue
            source.extract(member, destination, filter="data")
    return destination / f"llvm-project-{VERSION}.src"


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--cache", type=Path, default=Path("build/debugger/downloads"))
    parser.add_argument("--destination", type=Path, default=Path("build/debugger/source"))
    args = parser.parse_args()
    print(download_sources(args.cache, args.destination))


if __name__ == "__main__":
    main()

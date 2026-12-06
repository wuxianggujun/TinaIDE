"""Pinned upstream CMake downloads shared by host and Android builders."""
from __future__ import annotations

import hashlib
import re
import shutil
import tarfile
import urllib.request
import zipfile
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[2]


def cmake_version() -> str:
    catalog = (REPO_ROOT / "gradle/libs.versions.toml").read_text(encoding="utf-8")
    match = re.search(r'^cmake\s*=\s*"(\d+\.\d+\.\d+)"\s*$', catalog, re.MULTILINE)
    if match is None:
        raise ValueError("Missing stable cmake version in gradle/libs.versions.toml")
    return match.group(1)


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as source:
        for chunk in iter(lambda: source.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def download_archive(name: str, cache_dir: Path) -> Path:
    checksums = dict(
        (parts[1], parts[0])
        for line in (Path(__file__).with_name("SHA-256.txt")).read_text(encoding="utf-8").splitlines()
        if len(parts := line.split()) == 2
    )
    expected = checksums[name]
    archive = cache_dir / name
    if archive.is_file() and sha256(archive) == expected:
        return archive
    cache_dir.mkdir(parents=True, exist_ok=True)
    url = f"https://github.com/Kitware/CMake/releases/download/v{cmake_version()}/{name}"
    partial = archive.with_name(archive.name + ".download")
    print(f"Downloading {url}", flush=True)
    with urllib.request.urlopen(url, timeout=120) as source, partial.open("wb") as output:
        shutil.copyfileobj(source, output)
    actual = sha256(partial)
    if actual != expected:
        raise ValueError(f"SHA-256 mismatch for {name}: expected={expected} actual={actual}")
    partial.replace(archive)
    return archive


def extract_archive(archive: Path, destination: Path) -> None:
    destination.mkdir(parents=True, exist_ok=True)
    if archive.suffix == ".zip":
        with zipfile.ZipFile(archive) as content:
            content.extractall(destination)
    else:
        with tarfile.open(archive) as content:
            content.extractall(destination, filter="data")

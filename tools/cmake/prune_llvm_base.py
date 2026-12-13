"""Remove the superseded CMake distribution from the pinned LLVM base archives."""
from __future__ import annotations

import argparse
import hashlib
import json
import posixpath
import tarfile
import tempfile
from pathlib import Path, PurePosixPath

from common import sha256

# Published toolchain-v0.2.4 inputs. Keep the original archives outside assets.
SOURCES = {
    "arm64": ("aarch64", "02cd6c313c682160d833ddd8009c6633adca504feadbb376ad774470d021fcac"),
    "x86_64": ("x86_64", "a51b2306a7ab7bc6d368ea1543654d69e193dc6b51a755d41a621170acd4a94d"),
}
CMAKE_FILES = {
    "bin/cmake", "bin/ctest", "bin/cpack", "CMAKE_VERSION",
    "share/aclocal/cmake.m4",
    "share/bash-completion/completions/cmake",
    "share/bash-completion/completions/ctest",
    "share/bash-completion/completions/cpack",
    "share/emacs/site-lisp/cmake-mode.el",
    "share/vim/vimfiles/indent/cmake.vim",
    "share/vim/vimfiles/syntax/cmake.vim",
}


def is_cmake_member(relative: str) -> bool:
    parts = PurePosixPath(relative).parts
    return relative in CMAKE_FILES or (
        len(parts) >= 2 and parts[0] in ("share", "doc") and parts[1].startswith("cmake-")
    )


def relative_name(entry: tarfile.TarInfo, root: str) -> str:
    name = entry.name.rstrip("/")
    parts = name.split("/")
    if parts[0] != root or any(part in ("", ".", "..") for part in parts):
        raise ValueError(f"Unexpected archive path: {entry.name}")
    if not (entry.isfile() or entry.isdir() or entry.issym() or entry.islnk()):
        raise ValueError(f"Unsupported archive entry: {entry.name}")
    return "/".join(parts[1:])


def snapshot(path: Path, root: str, *, prune: bool) -> tuple[dict, int, int]:
    """Record file contents, permissions, timestamps and link targets without extraction."""
    members = {}
    removed_count = removed_bytes = 0
    with tarfile.open(path, "r|xz") as archive:
        for entry in archive:
            relative = relative_name(entry, root)
            if prune and is_cmake_member(relative):
                removed_count += 1
                removed_bytes += entry.size if entry.isfile() else 0
                continue
            if entry.name in members:
                raise ValueError(f"Duplicate archive entry: {entry.name}")
            digest = None
            if entry.isfile():
                with archive.extractfile(entry) as content:
                    digest = hashlib.file_digest(content, "sha256").hexdigest()
            info = entry.get_info()
            # Header checksums depend on the tar encoding (GNU/PAX); they are
            # regenerated. Compare the decoded metadata and extra PAX fields.
            info.pop("chksum")
            extended = {key: value for key, value in entry.pax_headers.items()
                        if key not in ("path", "linkpath", "size", "mtime", "uid", "gid", "uname", "gname")}
            members[entry.name] = (info, extended, digest)
    for name, (info, _, _) in members.items():
        if info["type"] not in (tarfile.SYMTYPE, tarfile.LNKTYPE):
            continue
        link = info["linkname"]
        target = posixpath.normpath(
            posixpath.join(posixpath.dirname(name), link) if info["type"] == tarfile.SYMTYPE else link
        )
        if target not in members:
            raise ValueError(f"Link would be dangling after pruning: {name} -> {link}")
    return members, removed_count, removed_bytes


def repack(source: Path, destination: Path, expected_sha: str, root: str, *, compression_preset: int = 6) -> dict:
    if source.resolve() == destination.resolve():
        raise ValueError("Source and destination must be different files")
    actual = sha256(source)
    if actual != expected_sha:
        raise ValueError(f"Source SHA-256 mismatch: expected={expected_sha} actual={actual}")
    expected, removed_count, removed_bytes = snapshot(source, root, prune=True)
    if not removed_count:
        raise ValueError("Source contains no superseded CMake distribution")
    for required in ("VERSION", "bin/clang", "bin/clang++", "bin/clangd", "bin/lld", "bin/ld.lld"):
        if f"{root}/{required}" not in expected:
            raise ValueError(f"Source missing required LLVM entry: {required}")
    destination.parent.mkdir(parents=True, exist_ok=True)
    # Validate the complete result before replacing any existing output.
    with tempfile.TemporaryDirectory(prefix=".llvm-base-", dir=destination.parent) as temporary:
        partial = Path(temporary) / destination.name
        with tarfile.open(source, "r|xz") as original, tarfile.open(partial, "w:xz", preset=compression_preset) as output:
            for entry in original:
                if is_cmake_member(relative_name(entry, root)):
                    continue
                if entry.isfile():
                    with original.extractfile(entry) as content:
                        output.addfile(entry, content)
                else:
                    output.addfile(entry)
        result, _, _ = snapshot(partial, root, prune=False)
        if result != expected:
            changed = [name for name in expected.keys() | result.keys() if expected.get(name) != result.get(name)]
            raise ValueError(f"Repacked LLVM contents or metadata differ: {changed[:3]}")
        partial.replace(destination)
    return {
        "source": source.name, "source_sha256": actual,
        "base": destination.name, "sha256": sha256(destination), "archive_root": root,
        "source_compressed_bytes": source.stat().st_size,
        "base_compressed_bytes": destination.stat().st_size,
        "xz_preset": compression_preset,
        "removed_entries": removed_count, "removed_regular_bytes": removed_bytes,
        "retained_entries": len(expected),
        "retained_regular_bytes": sum(info["size"] for info, _, _ in expected.values()
                                      if info["type"] in (tarfile.REGTYPE, tarfile.AREGTYPE)),
        "verification": "All retained file hashes, metadata and link targets match the source",
    }


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--abi", choices=tuple(SOURCES), required=True)
    parser.add_argument("--input", type=Path, required=True)
    parser.add_argument("--output-dir", type=Path, required=True)
    args = parser.parse_args()
    arch, expected_sha = SOURCES[args.abi]
    root = f"tinaide-toolchain-{arch}-v0.2.4-patched"
    destination = args.output_dir / f"tinaide-toolchain-{arch}-v0.2.4-llvm.tar.xz"
    # Match the published inputs' 8 MiB / 64 MiB dictionaries, preserving
    # decoder memory requirements without losing x86_64 compression ratio.
    preset = 6 if args.abi == "arm64" else 9
    report = repack(args.input, destination, expected_sha, root, compression_preset=preset)
    report_path = args.output_dir / f"llvm-base-{arch}.json"
    report_path.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8", newline="\n")
    print(json.dumps(report, indent=2), flush=True)


if __name__ == "__main__":
    main()

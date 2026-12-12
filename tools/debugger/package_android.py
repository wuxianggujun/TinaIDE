"""Validate and package just LLDB's runtime into an ABI-specific APK asset."""
from __future__ import annotations

import argparse
import hashlib
import json
import struct
import tarfile
from pathlib import Path

from build_android import REPO, VERSION


def validate_elf(path: Path, machine: int) -> None:
    data = path.read_bytes()
    if len(data) < 64 or data[:6] != b"\x7fELF\x02\x01":
        raise ValueError(f"Expected a 64-bit little-endian ELF: {path}")
    elf_type, elf_machine = struct.unpack_from("<HH", data, 16)
    if elf_type != 3 or elf_machine != machine:
        raise ValueError(f"Expected a PIE/shared ELF for the selected ABI: {path}")
    phoff = struct.unpack_from("<Q", data, 32)[0]
    phsize, phcount = struct.unpack_from("<HH", data, 54)
    if not phcount or phsize < 56 or phoff + phcount * phsize > len(data):
        raise ValueError(f"Invalid ELF program header table: {path}")
    load_segments = 0
    for i in range(phcount):
        offset = phoff + i * phsize
        if struct.unpack_from("<I", data, offset)[0] == 1:
            load_segments += 1
            align = struct.unpack_from("<Q", data, offset + 48)[0]
            if align < 16384:
                raise ValueError(f"PT_LOAD alignment is below 16KB: {path}")
    if not load_segments:
        raise ValueError(f"ELF has no loadable segments: {path}")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--abi", choices=("arm64-v8a", "x86_64"), required=True)
    parser.add_argument("--install-dir", type=Path, required=True)
    args = parser.parse_args()
    install = args.install_dir.resolve()
    flavor, arch, machine = ("arm64", "aarch64", 183) if args.abi == "arm64-v8a" else ("x86_64", "x86_64", 62)
    selected = [install / "bin/lldb", install / "bin/lldb-server"]
    libraries = sorted(p for p in (install / "lib").glob("liblldb.so*") if p.is_file())
    selected += libraries
    if len(selected) < 3:
        raise FileNotFoundError("Missing LLDB runtime library")
    for path in selected:
        validate_elf(path, machine)
    resource_headers = sorted(p for p in (install / "lib/clang").rglob("*") if p.is_file())
    if not any(p.name == "stddef.h" for p in resource_headers):
        raise FileNotFoundError("Missing Clang resource headers required by LLDB expressions")
    selected += resource_headers
    selected += sorted(p for p in (install / "share/licenses/llvm").rglob("*") if p.is_file())
    if len([p for p in selected if p.name == "LICENSE.TXT"]) != 3:
        raise ValueError("Missing LLVM/Clang/LLDB license texts")
    for name in ("NOTICE", "NOTICE.toolchain"):
        notice = install / "share/licenses/ndk" / name
        if not notice.is_file():
            raise FileNotFoundError(f"Missing NDK static runtime notice: {notice}")
        selected.append(notice)
    selected.append(install / "tinaide-debugger.json")
    assets = REPO / f"app/src/{flavor}/assets/native-debugger"
    assets.mkdir(parents=True, exist_ok=True)
    archive = assets / f"tinaide-lldb-{arch}-v{VERSION}.tar.xz"
    with tarfile.open(archive, "w:xz", preset=6) as output:
        for path in selected:
            info = output.gettarinfo(str(path), path.relative_to(install).as_posix())
            info.uid = info.gid = info.mtime = 0
            info.uname = info.gname = ""
            info.mode = 0o755 if path.parent.name == "bin" else 0o644
            if info.issym():
                if not path.resolve().is_relative_to(install):
                    raise ValueError(f"Library symlink leaves the runtime: {path}")
                output.addfile(info)
            else:
                with path.open("rb") as stream:
                    output.addfile(info, stream)
    with archive.open("rb") as stream:
        digest = hashlib.file_digest(stream, "sha256").hexdigest()
    (assets / "current.properties").write_text(
        f"version={VERSION}\narchive={archive.name}\nsha256={digest}\n", encoding="utf-8", newline="\n")
    print(json.dumps({"archive": str(archive), "size": archive.stat().st_size, "sha256": digest}))


if __name__ == "__main__":
    main()

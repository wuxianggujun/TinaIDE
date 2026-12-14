"""Package Android CMake as the existing toolchain installer's tools layer."""
from __future__ import annotations

import argparse
import io
import json
import struct
import tarfile
from pathlib import Path

from common import REPO_ROOT, cmake_version, sha256

TOOLS = ("cmake", "ctest", "cpack", "ninja", "make")


def verify_executable(binary, tool: str, abi: str) -> None:
    header = binary.read(64)
    machine = {"arm64": 183, "x86_64": 62}[abi]
    if len(header) != 64 or header[:6] != b"\x7fELF\x02\x01" or int.from_bytes(header[18:20], "little") != machine:
        raise ValueError(f"Expected {abi} ELF64 binary: {tool}")
    program_offset = struct.unpack_from("<Q", header, 32)[0]
    entry_size, count = struct.unpack_from("<HH", header, 54)
    if entry_size != 56 or program_offset < 64 or count == 0:
        raise ValueError(f"Invalid ELF program headers: {tool}")
    binary.seek(program_offset)
    found_load = False
    for _ in range(count):
        entry = binary.read(entry_size)
        if len(entry) != entry_size:
            raise ValueError(f"Truncated ELF program header: {tool}")
        kind, _, offset, address, _, _, _, alignment = struct.unpack("<II6Q", entry)
        if kind == 1:
            found_load = True
            if alignment < 16384 or offset % 16384 != address % 16384:
                raise ValueError(f"ELF LOAD segment is not 16KB aligned: {tool}")
    if not found_load:
        raise ValueError(f"Missing ELF LOAD segment: {tool}")


def read_properties(path: Path) -> dict[str, str]:
    return dict(line.split("=", 1) for line in path.read_text(encoding="utf-8").splitlines()
                if line.strip() and not line.lstrip().startswith("#"))


def add_file(archive: tarfile.TarFile, path: Path, name: str, executable: bool = False) -> None:
    entry = tarfile.TarInfo(name)
    entry.size = path.stat().st_size
    entry.mode = 0o755 if executable else 0o644
    entry.mtime = 0
    with path.open("rb") as content:
        archive.addfile(entry, content)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--abi", choices=("arm64", "x86_64"), required=True)
    parser.add_argument("--install-dir", type=Path, required=True)
    parser.add_argument("--output-dir", type=Path, required=True)
    args = parser.parse_args()
    asset_dir = REPO_ROOT / "app/src" / args.abi / "assets/tina-toolchain"
    spec = read_properties(asset_dir / "current.properties")
    base_name = spec.get("full") or spec["base"]
    with tarfile.open(asset_dir / base_name, "r|xz") as base:
        first = next(iter(base))
        root = first.name.split("/", 1)[0]
    version = cmake_version()
    install = args.install_dir.resolve()
    manifest_path = install / "share" / f"cmake-{'.'.join(version.split('.')[:2])}" / "tinaide-build.json"
    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    expected_abi = "arm64-v8a" if args.abi == "arm64" else "x86_64"
    if manifest["version"] != version or manifest["abi"] != expected_abi:
        raise ValueError("CMake installation version/ABI does not match the requested package")
    for tool, expected in manifest["sha256"].items():
        if sha256(install / "bin" / tool) != expected:
            raise ValueError(f"Installed {tool} no longer matches its build manifest")
    for tool in TOOLS:
        with (install / "bin" / tool).open("rb") as binary:
            verify_executable(binary, tool, args.abi)
    for tool in ("ninja", "make"):
        license_path = install / "share/licenses" / tool / "COPYING"
        if not license_path.is_file() or not license_path.stat().st_size:
            raise FileNotFoundError(f"Missing {tool} license: {license_path}")
    for relative in ("Modules/CMake.cmake", "Licenses/LICENSE.rst", "Licenses/Utilities/cmcurl/COPYING"):
        if not (manifest_path.parent / relative).is_file():
            raise FileNotFoundError(f"Missing CMake data or license: {relative}")
    args.output_dir.mkdir(parents=True, exist_ok=True)
    archive_name = f"tinaide-cmake-{spec['arch']}-v{version}.tar.xz"
    archive_path = args.output_dir / archive_name
    with tarfile.open(archive_path, "w:xz", preset=6) as archive:
        for tool in TOOLS:
            add_file(archive, install / "bin" / tool, f"{root}/bin/{tool}", executable=True)
        for directory in ("share", "doc"):
            for path in sorted((install / directory).rglob("*")):
                if path.is_file():
                    add_file(archive, path, f"{root}/{path.relative_to(install).as_posix()}")
        encoded = (version + "\n").encode("utf-8")
        entry = tarfile.TarInfo(f"{root}/CMAKE_VERSION")
        entry.size, entry.mode, entry.mtime = len(encoded), 0o644, 0
        archive.addfile(entry, io.BytesIO(encoded))
    sha_name = f"tinaide-toolchain-{spec['arch']}-v{spec['version']}-cmake-{version}.sha256"
    (args.output_dir / sha_name).write_text(
        f"{sha256(asset_dir / base_name)}  {base_name}\n{sha256(archive_path)}  {archive_name}\n",
        encoding="utf-8", newline="\n",
    )
    print(f"Packaged {archive_path} ({archive_path.stat().st_size} bytes)")
    print(f"Set current.properties: base={base_name}, tools={archive_name}, sha256={sha_name}, cmakeVersion={version}")


if __name__ == "__main__":
    main()

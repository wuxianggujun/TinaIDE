"""Build a relocatable, Python-free LLDB and lldb-server for Android."""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import shutil
import subprocess
from pathlib import Path

from prepare_sources import prepare_sources

VERSION = "21.1.8"
SOURCE_SHA256 = "4633a23617fa31a3ea51242586ea7fb1da7140e426bd62fc164261fe036aa142"
REPO = Path(__file__).resolve().parents[2]


def run(command: list[str]) -> None:
    subprocess.run(command, check=True)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source", type=Path, required=True)
    parser.add_argument("--ndk", type=Path, required=True)
    parser.add_argument("--abi", choices=("arm64-v8a", "x86_64"), required=True)
    parser.add_argument("--host-tools", type=Path, required=True)
    parser.add_argument("--build-dir", type=Path, required=True)
    parser.add_argument("--install-dir", type=Path, required=True)
    parser.add_argument("--cmake", default="cmake")
    parser.add_argument("--ninja", type=Path, required=True)
    parser.add_argument("--jobs", type=int, default=2)
    parser.add_argument("--compiler-launcher", help="Optional compiler cache executable, for example ccache")
    args = parser.parse_args()
    source, build, install = args.source.resolve(), args.build_dir.resolve(), args.install_dir.resolve()
    prepare_sources(source)
    build.mkdir(parents=True, exist_ok=True)
    triple = "aarch64-linux-android" if args.abi == "arm64-v8a" else "x86_64-linux-android"
    options = [
        "-DLLVM_ENABLE_PROJECTS=clang;lldb",
        f"-DLLVM_TARGETS_TO_BUILD={'AArch64' if args.abi == 'arm64-v8a' else 'X86'}",
        f"-DLLVM_HOST_TRIPLE={triple}", f"-DLLVM_DEFAULT_TARGET_TRIPLE={triple}",
        "-DLLVM_INCLUDE_TESTS=OFF", "-DLLVM_INCLUDE_BENCHMARKS=OFF", "-DLLVM_INCLUDE_EXAMPLES=OFF",
        "-DLLVM_ENABLE_ZLIB=OFF", "-DLLVM_ENABLE_ZSTD=OFF", "-DLLVM_ENABLE_LIBXML2=OFF",
        "-DLLVM_ENABLE_TERMINFO=OFF", "-DLLVM_ENABLE_LIBEDIT=OFF", "-DLLVM_ENABLE_CURL=OFF",
        "-DLLVM_ENABLE_HTTPLIB=OFF", "-DLLVM_ENABLE_LIBPFM=OFF", "-DLLVM_ENABLE_BINDINGS=OFF",
        "-DLLVM_ENABLE_EH=ON", "-DLLVM_ENABLE_RTTI=ON", "-DLLVM_BUILD_LLVM_DYLIB=OFF",
        "-DCLANG_INCLUDE_TESTS=OFF", "-DLLDB_INCLUDE_TESTS=OFF", "-DLLDB_ENABLE_PYTHON=OFF",
        "-DLLDB_ENABLE_LUA=OFF", "-DLLDB_ENABLE_LIBEDIT=OFF", "-DLLDB_ENABLE_CURSES=OFF",
        "-DLLDB_ENABLE_LZMA=OFF", "-DLLDB_ENABLE_LIBXML2=OFF", "-DLLDB_ENABLE_FBSDVMCORE=OFF",
        "-DLLDB_ENABLE_INTEL_PT=OFF", "-DLLDB_ENABLE_PROTOCOL_SERVERS=OFF",
        "-DLLDB_BUILD_FRAMEWORK=OFF", "-DLLDB_ENABLE_SWIG=OFF",
        "-DLLDB_LINK_LLVM_DYLIB=OFF",
        "-DCMAKE_BUILD_TYPE=MinSizeRel", "-DANDROID_PLATFORM=android-28", "-DANDROID_STL=c++_static",
        "-DCMAKE_EXE_LINKER_FLAGS=-Wl,-z,max-page-size=16384",
        "-DCMAKE_SHARED_LINKER_FLAGS=-Wl,-z,max-page-size=16384",
        "-DLLVM_PARALLEL_LINK_JOBS=1",
        f"-DCMAKE_TOOLCHAIN_FILE={(args.ndk.resolve() / 'build/cmake/android.toolchain.cmake').as_posix()}",
        f"-DANDROID_ABI={args.abi}", f"-DCMAKE_MAKE_PROGRAM={args.ninja.resolve().as_posix()}",
        f"-DLLVM_NATIVE_TOOL_DIR={args.host_tools.resolve().as_posix()}",
        f"-DLLVM_TABLEGEN={(args.host_tools.resolve() / ('llvm-tblgen.exe' if os.name == 'nt' else 'llvm-tblgen')).as_posix()}",
        f"-DCLANG_TABLEGEN={(args.host_tools.resolve() / ('clang-tblgen.exe' if os.name == 'nt' else 'clang-tblgen')).as_posix()}",
        f"-DLLDB_TABLEGEN={(args.host_tools.resolve() / ('lldb-tblgen.exe' if os.name == 'nt' else 'lldb-tblgen')).as_posix()}",
        f"-DCMAKE_INSTALL_PREFIX={install.as_posix()}",
    ]
    if args.compiler_launcher:
        options += [f"-DCMAKE_C_COMPILER_LAUNCHER={args.compiler_launcher}",
                    f"-DCMAKE_CXX_COMPILER_LAUNCHER={args.compiler_launcher}"]
    run([args.cmake, "-S", str(source / "llvm"), "-B", str(build), "-G", "Ninja", *options])
    run([args.cmake, "--build", str(build), "--target", "lldb", "lldb-server", "--parallel", str(args.jobs)])
    install.mkdir(parents=True, exist_ok=True)
    for target in ("lldb", "lldb-server", "liblldb", "clang-resource-headers"):
        run([args.cmake, "--install", str(build), "--component", target, "--strip"])
    licenses = install / "share/licenses/llvm"
    for project in ("llvm", "clang", "lldb"):
        target = licenses / project / "LICENSE.TXT"
        target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(source / project / "LICENSE.TXT", target)
    ndk_notices = install / "share/licenses/ndk"
    ndk_notices.mkdir(parents=True, exist_ok=True)
    for name in ("NOTICE", "NOTICE.toolchain"):
        shutil.copyfile(args.ndk / name, ndk_notices / name)
    manifest = {
        "version": VERSION, "abi": args.abi, "androidApi": 28,
        "source": f"https://github.com/llvm/llvm-project/releases/tag/llvmorg-{VERSION}",
        "sourceSha256": SOURCE_SHA256, "python": False, "stl": "c++_static", "pageSize": 16384,
        "androidAdaptations": [
            "app-private PIE launch through system linker before ptrace exec",
            "direct linker auxv detection and main PIE rebasing from ELF mappings at linker rendezvous",
            "explicit command completion prompt on App pipes without changing inferior stdio",
            "preserve equal Android app GIDs without the seccomp-blocked setgid syscall",
        ],
        "sha256": {str(p.relative_to(install)).replace('\\', '/'): hashlib.sha256(p.read_bytes()).hexdigest()
                   for p in install.rglob('*') if p.is_file()},
    }
    (install / "tinaide-debugger.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()

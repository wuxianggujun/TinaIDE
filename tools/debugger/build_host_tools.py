"""Build the three native TableGen executables required to cross-compile LLDB."""
from __future__ import annotations

import argparse
import subprocess
from pathlib import Path


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source", type=Path, required=True)
    parser.add_argument("--build-dir", type=Path, required=True)
    parser.add_argument("--cmake", default="cmake")
    parser.add_argument("--ninja", type=Path, required=True)
    parser.add_argument("--cc", type=Path, required=True)
    parser.add_argument("--cxx", type=Path, required=True)
    parser.add_argument("--jobs", type=int, default=2)
    args = parser.parse_args()
    subprocess.run([
        args.cmake, "-S", str(args.source.resolve() / "llvm"), "-B", str(args.build_dir.resolve()), "-G", "Ninja",
        f"-DCMAKE_C_COMPILER={args.cc.resolve().as_posix()}", f"-DCMAKE_CXX_COMPILER={args.cxx.resolve().as_posix()}",
        f"-DCMAKE_MAKE_PROGRAM={args.ninja.resolve().as_posix()}", "-DCMAKE_BUILD_TYPE=Release",
        "-DLLVM_ENABLE_PROJECTS=clang;lldb", "-DLLVM_TARGETS_TO_BUILD=AArch64;X86",
        "-DLLVM_INCLUDE_TESTS=OFF", "-DLLVM_INCLUDE_BENCHMARKS=OFF", "-DLLVM_INCLUDE_EXAMPLES=OFF",
        "-DLLVM_ENABLE_ZLIB=OFF", "-DLLVM_ENABLE_ZSTD=OFF", "-DLLVM_ENABLE_LIBXML2=OFF",
        "-DLLVM_ENABLE_CURL=OFF", "-DLLVM_ENABLE_HTTPLIB=OFF", "-DLLVM_ENABLE_LIBEDIT=OFF",
        "-DLLDB_ENABLE_PYTHON=OFF", "-DLLDB_ENABLE_SWIG=OFF", "-DLLDB_ENABLE_LUA=OFF",
        "-DLLDB_ENABLE_LIBEDIT=OFF", "-DLLDB_ENABLE_CURSES=OFF", "-DLLDB_ENABLE_LZMA=OFF",
        "-DLLDB_ENABLE_LIBXML2=OFF", "-DLLDB_INCLUDE_TESTS=OFF", "-DCLANG_INCLUDE_TESTS=OFF",
    ], check=True)
    subprocess.run([args.cmake, "--build", str(args.build_dir.resolve()), "--target",
                    "llvm-tblgen", "clang-tblgen", "lldb-tblgen", "--parallel", str(args.jobs)], check=True)


if __name__ == "__main__":
    main()

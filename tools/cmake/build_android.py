"""Build relocatable Android CMake binaries and their matching Modules tree."""
from __future__ import annotations

import argparse
import json
import re
import shutil
import subprocess
from pathlib import Path

from common import REPO_ROOT, cmake_version, download_archive, extract_archive, sha256
from prepare_android import prepare_sources


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ndk", type=Path, required=True)
    parser.add_argument("--abi", choices=("arm64-v8a", "x86_64"), required=True)
    parser.add_argument("--api", type=int, default=28)
    parser.add_argument("--source", type=Path)
    parser.add_argument("--cache-dir", type=Path, default=REPO_ROOT / "build/cmake/downloads")
    parser.add_argument("--build-dir", type=Path, required=True)
    parser.add_argument("--install-dir", type=Path, required=True)
    parser.add_argument("--cmake", default="cmake")
    parser.add_argument("--ninja", type=Path)
    parser.add_argument("--jobs", type=int, default=2)
    parser.add_argument("--skip-exec-patch", action="store_true")
    args = parser.parse_args()
    if args.api < 28 or args.jobs < 1:
        parser.error("Android API must be >= 28 and jobs must be positive")
    ndk, build, install = args.ndk.resolve(), args.build_dir.resolve(), args.install_dir.resolve()
    toolchain = ndk / "build/cmake/android.toolchain.cmake"
    if not toolchain.is_file():
        parser.error(f"Missing Android NDK toolchain: {toolchain}")
    version = cmake_version()
    source = args.source.resolve() if args.source else args.cache_dir.resolve() / f"cmake-{version}"
    if not args.source and not (source / "CMakeLists.txt").is_file():
        archive = download_archive(f"cmake-{version}.tar.gz", args.cache_dir.resolve())
        extract_archive(archive, source.parent)
    source_version = (source / "Source/CMakeVersion.cmake").read_text(encoding="utf-8")
    components = dict(re.findall(r"set\(CMake_VERSION_(MAJOR|MINOR|PATCH) (\d+)\)", source_version))
    if ".".join(components.get(key, "") for key in ("MAJOR", "MINOR", "PATCH")) != version:
        parser.error(f"Source version does not match the version catalog ({version}): {source}")
    prepare_sources(source, patch_exec=not args.skip_exec_patch)
    # Versioned build directories are selected by the caller. Always configure
    # and build: an existing executable alone does not prove its version/patches.
    build.mkdir(parents=True, exist_ok=True)
    subprocess.run([
        args.cmake, "-S", str(source), "-B", str(build), "-G", "Ninja",
        f"-DCMAKE_TOOLCHAIN_FILE={toolchain.as_posix()}",
        f"-DANDROID_ABI={args.abi}", f"-DANDROID_PLATFORM=android-{args.api}",
        "-DANDROID_STL=c++_static", "-DCMAKE_BUILD_TYPE=Release",
        "-DCMAKE_EXE_LINKER_FLAGS=-Wl,-z,max-page-size=16384",
        f"-DCMAKE_INSTALL_PREFIX={install.as_posix()}",
        "-DBUILD_TESTING=OFF", "-DBUILD_CursesDialog=OFF", "-DBUILD_QtDialog=OFF",
        "-DCMake_BUILD_PCH=ON",
        "-DCMAKE_USE_OPENSSL=OFF",
    ] + ([f"-DCMAKE_MAKE_PROGRAM={args.ninja.resolve().as_posix()}"] if args.ninja else []), check=True)
    subprocess.run([args.cmake, "--build", str(build), "--target", "cmake", "ctest", "cpack",
                    "--parallel", str(args.jobs)], check=True)
    subprocess.run([args.cmake, "--install", str(build)], check=True)
    strip_line = next(line for line in (build / "CMakeCache.txt").read_text(encoding="utf-8").splitlines()
                      if line.startswith("CMAKE_STRIP:FILEPATH="))
    strip = strip_line.split("=", 1)[1]
    for name in ("cmake", "ctest", "cpack"):
        subprocess.run([strip, "--strip-unneeded", str(install / "bin" / name)], check=True)
    data = install / "share" / f"cmake-{'.'.join(version.split('.')[:2])}"
    if not (data / "Modules/CMake.cmake").is_file():
        raise FileNotFoundError(f"CMake Modules were not installed: {data}")
    # Keep third-party notices even though CMake 4 removed --copyright.
    licenses = data / "Licenses"
    for relative in ("LICENSE.rst", "CONTRIBUTORS.rst", "Source/kwsys/Copyright.txt",
                     "Utilities/KWIML/Copyright.txt", "Utilities/cmzlib/Copyright.txt",
                     "Utilities/cmexpat/COPYING", "Utilities/cmcurl/COPYING",
                     "Utilities/cmbzip2/LICENSE", "Utilities/cmliblzma/COPYING",
                     "Utilities/cmlibarchive/COPYING", "Utilities/cmlibuv/LICENSE",
                     "Utilities/cmjsoncpp/LICENSE", "Utilities/cmlibrhash/COPYING",
                     "Utilities/cmzstd/LICENSE", "Utilities/cmnghttp2/COPYING",
                     "Utilities/cmcppdap/LICENSE", "Utilities/cmllpkgc/LICENSE.rst",
                     "Utilities/cmrapidhash/LICENSE"):
        target = licenses / relative
        target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(source / relative, target)
    manifest = {
        "version": version, "source": f"https://github.com/Kitware/CMake/releases/tag/v{version}",
        "abi": args.abi, "androidApi": args.api, "stl": "c++_static", "pageSize": 16384,
        "tls": False,
        "androidAdaptations": ["64-bit libarchive without legacy shim",
                               "optional Termux PREFIX API header",
                               "libuv Linux backend without librt", "sched_setaffinity",
                               "exclude desktop AppImage factory on Android",
                               "dladdr resource discovery",
                               *(["Ninja/Make shell command launchers", "process-chain linker64 execution"]
                                 if not args.skip_exec_patch else ["exec patch disabled"])],
        "sha256": {name: sha256(install / "bin" / name) for name in ("cmake", "ctest", "cpack")},
    }
    (data / "tinaide-build.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    print(f"Android CMake {version} installed: {install}", flush=True)


if __name__ == "__main__":
    main()

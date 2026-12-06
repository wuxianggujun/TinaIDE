#!/system/bin/sh
set -eu

root="${1:?Usage: run.sh ABSOLUTE_ROOT aarch64|x86_64 [runtime-only]}"
arch="${2:?Missing architecture}"
case "$root" in /*) ;; *) echo 'Smoke root must be absolute' >&2; exit 2 ;; esac
case "$arch" in aarch64|x86_64) ;; *) echo 'Unsupported architecture' >&2; exit 2 ;; esac
bin="$root/tinaide-toolchain-$arch-v0.2.4-patched/bin"
export PATH="$bin:/system/bin"
export TMPDIR="$root"

run_tool() {
    tool="$1"
    shift
    /system/bin/linker64 "$bin/$tool" "$@"
}

run_tool cmake -DTINA_SMOKE_WORK="$root/runtime-check" -P "$root/smoke/runtime.cmake"
run_tool ctest --version
run_tool cpack --version
if [ "${3:-}" = runtime-only ]; then
    exit 0
fi

# Stage only the C++ runtime; sysroot library directories also contain NDK stubs.
runtime_libs="$root/runtime-libs"
mkdir -p "$runtime_libs"
cp "$root/sysroot/android-sysroot/usr/lib/$arch-linux-android/libc++_shared.so" "$runtime_libs/"
export LD_LIBRARY_PATH="$runtime_libs"

run_tool cmake -S "$root/smoke" -B "$root/project-build" -G Ninja \
    -DCMAKE_TOOLCHAIN_FILE="$root/smoke/android-toolchain.cmake" \
    -DCMAKE_SYSTEM_VERSION=28 -DTINA_SMOKE_ROOT="$root" -DTINA_SMOKE_ARCH="$arch"
run_tool cmake --build "$root/project-build"
run_tool ctest --test-dir "$root/project-build" --output-on-failure
cd "$root/project-build"
run_tool cpack -G TGZ --config CPackConfig.cmake

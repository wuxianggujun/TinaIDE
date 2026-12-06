# Run with -DTINA_SMOKE_ROOT=/data/local/tmp/tina-cmake-4.5.1-smoke and
# -DTINA_SMOKE_ARCH=aarch64 or x86_64. This mirrors the native sysroot flags.
if(NOT DEFINED TINA_SMOKE_ROOT OR NOT TINA_SMOKE_ARCH MATCHES "^(aarch64|x86_64)$")
    message(FATAL_ERROR "Set TINA_SMOKE_ROOT and TINA_SMOKE_ARCH")
endif()
list(APPEND CMAKE_TRY_COMPILE_PLATFORM_VARIABLES TINA_SMOKE_ROOT TINA_SMOKE_ARCH)
set(TINA_SMOKE_BIN "${TINA_SMOKE_ROOT}/tinaide-toolchain-${TINA_SMOKE_ARCH}-v0.2.4-patched/bin")
set(CMAKE_SYSTEM_NAME Linux)
set(CMAKE_SYSTEM_PROCESSOR "${TINA_SMOKE_ARCH}")
set(CMAKE_SYSROOT "${TINA_SMOKE_ROOT}/sysroot/android-sysroot")
set(CMAKE_C_COMPILER "${TINA_SMOKE_BIN}/clang")
set(CMAKE_CXX_COMPILER "${TINA_SMOKE_BIN}/clang++")
set(CMAKE_C_COMPILER_TARGET "${TINA_SMOKE_ARCH}-linux-android28")
set(CMAKE_CXX_COMPILER_TARGET "${TINA_SMOKE_ARCH}-linux-android28")
set(CMAKE_AR "${TINA_SMOKE_BIN}/llvm-ar")
set(CMAKE_RANLIB "${TINA_SMOKE_BIN}/llvm-ranlib")
set(CMAKE_MAKE_PROGRAM "${TINA_SMOKE_BIN}/ninja" CACHE FILEPATH "")
set(CMAKE_C_FLAGS_INIT "-I${CMAKE_SYSROOT}/usr/include/${TINA_SMOKE_ARCH}-linux-android")
set(CMAKE_CXX_FLAGS_INIT "${CMAKE_C_FLAGS_INIT} -isystem ${CMAKE_SYSROOT}/usr/include/c++/v1")
set(CMAKE_EXE_LINKER_FLAGS_INIT "-fuse-ld=lld -L${CMAKE_SYSROOT}/usr/lib/${TINA_SMOKE_ARCH}-linux-android/28 -Wl,-z,max-page-size=16384")

# CTest and CMake try_run must launch the test executable with Android's linker.
set(CMAKE_CROSSCOMPILING_EMULATOR /system/bin/linker64)

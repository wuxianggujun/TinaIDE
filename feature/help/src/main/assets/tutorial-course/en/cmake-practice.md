# Lab 6: CMake targets and libraries

Tap **Create / resume chapter project** to open `tina_course_06_cmake` with pricing.h, pricing.cpp, the RAII main.cpp, and the complete CMake below. It builds the [functions lesson](cpp-functions.md) implementation as a library and links it into the executable.

<!-- tutorial-project-file: CMakeLists.txt -->
```cmake
cmake_minimum_required(VERSION 3.22)
project(native_lab LANGUAGES CXX)
add_library(pricing STATIC pricing.cpp)
target_include_directories(pricing PUBLIC "${CMAKE_CURRENT_SOURCE_DIR}")
target_compile_features(pricing PUBLIC cxx_std_17)
add_executable(native_lab main.cpp)
target_link_libraries(native_lab PRIVATE pricing)
```

Save and run; expect `total=30`. A static library contributes code during linking. A shared library also needs a compatible runtime host and loader; an arbitrary `.so` is not an executable.

## Three stages

| Stage | Work | Common errors |
| --- | --- | --- |
| Configure | Read CMake, discover tools and dependencies, generate rules | Conflicting targets or missing package configuration |
| Build | Compile sources and link targets | Syntax errors, duplicate definitions, unresolved symbols |
| Run | Start the executable or graphical host | Wrong target, missing assets, nonzero exit |

Native CMake in TinaIDE already supplies its Android toolchain and sysroot. Do not paste desktop compiler paths or Linux library paths into this project. Bundled CMake 4.5.1 can configure a modern project declaring `3.22`; if an old project or dependency declares below 3.5, resolve its minimum-version and policy compatibility error first.

## Recovery exercise after a tool upgrade

Simulate a tool upgrade or stale configure cache and recover in this order:

1. Save `CMakeLists.txt` and all sources. Confirm the run configuration still uses **native CMake** and `native_lab`.
2. Choose **CMake tools → Reconfigure** from the top bar and wait for configure to finish.
3. If the log still refers to an old tool or package path, choose **Clear and reconfigure**; do not delete the chapter project.
4. Use the first useful build-log error as the guide: fix CMake for a minimum-version error, check installation for a package-config error, and inspect target relationships for a linker error.
5. Build again, then Run, and confirm `total=30`.

`CMakeCache.txt` is generated cache, not project source. Do not edit it by hand to hide a toolchain or dependency problem.

`PRIVATE` affects a target; `PUBLIC` also propagates to its consumers; `INTERFACE` affects consumers only. Prefer target-specific settings over global flags. List new `.cpp` files explicitly and update the list after renaming them. Check the selected run target and build type.

## Your exercise

Remove the link to `pricing`, observe the linker error, restore it, and run again. Then add `fmt` in the next lesson. The manifest installs a dependency, `find_package` loads its CMake definitions, and `target_link_libraries` expresses actual use.

Complete the lesson when a library edit triggers rebuilding, the program runs, and recovery after a deliberate configure or link error works without deleting the project.

## Quick reference

- [CMake reference](../../help/en/cmake-guide.md)

<!-- tutorial-hint -->
The library-based CMake and all three source files are prepared; nothing needs to be copied from the previous chapter. Review the target relationships and run first, then practice deleting and restoring the link. Do not compile pricing.cpp into both the library and executable.

<!-- tutorial-hint -->
The pricing target compiles the rules. The native_lab target compiles main and links pricing. Intentionally deleting the link should produce an unresolved symbol; restore the target relationship instead of including a `.cpp` file.

<!-- tutorial-hint -->
After both targets have been defined, restore this line:

```cmake
target_link_libraries(native_lab PRIVATE pricing)
```

Keep the target definitions and include directory from the complete CMake above. Save, build, and run; expect `total=30`. For a missing source file, check its location and filename case first.

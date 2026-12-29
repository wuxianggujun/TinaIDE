# CMake configuration reference

Use [the CMake lab](../../tutorial-course/en/cmake-practice.md) for practice.

The bundled CMake is **4.5.1** and supports CMake 4.x features. `cmake_minimum_required` declares a project's minimum supported version; upgrading the tool does not require changing every project to 4.x. CMake 4.x removed policy compatibility below 3.5. Update the affected project's or dependency's minimum version and policies when that error occurs.

The toolchain contains one complete CMake distribution, including CTest, CPack, Modules, and licenses. The superseded copy in the LLVM base has been removed. Upgrading prepares the toolchain again while preserving project sources. Archives still ship in the APK for offline extraction. Delaying extraction only reduces initial unpacked storage; reducing APK size requires distributing optional resources through separate downloads or offline imports.

A minimal native executable is:

```cmake
cmake_minimum_required(VERSION 3.22)
project(native_lab LANGUAGES CXX)
add_executable(native_lab main.cpp)
target_compile_features(native_lab PRIVATE cxx_std_17)
```

List implementation files explicitly and keep names consistent with disk. Prefer target-specific settings:

```cmake
add_library(pricing STATIC pricing.cpp)
target_include_directories(pricing PUBLIC "${CMAKE_CURRENT_SOURCE_DIR}/include")
target_link_libraries(native_lab PRIVATE pricing)
```

PRIVATE affects the target, PUBLIC also affects consumers, and INTERFACE affects only consumers. The example include path requires an actual `include/` directory.

## Three stages

| Stage | What CMake does | What to inspect |
| --- | --- | --- |
| Configure | Reads `CMakeLists.txt`, discovers tools and dependencies, and generates rules | First CMake error, package/target names, toolchain/sysroot |
| Build | Compiles sources and links targets | First compiler error, unresolved symbols, ABI |
| Run | Starts the selected executable or graphical host | Run target, working directory, assets, exit code |

The build log is the source of truth for the current build. Language-server diagnostics may lag, and old terminal output does not prove that the latest source was built.

## Tool upgrades and stale caches

After upgrading bundled tools, switching ABI, editing `CMakeLists.txt`, or seeing results that clearly belong to an older setup:

1. Save all sources. Confirm **native CMake** and the intended `native_lab` or graphics target in the run configuration.
2. Choose **CMake tools → Reconfigure** from the top bar and wait for configure to finish before building.
3. If an old compiler, tool, or package path is still reused, choose **Clear and reconfigure**. This clears build cache; it does not delete project sources.
4. Read the first useful error in the build log before deciding whether the issue is CMake, dependency installation, source compilation, or linkage.
5. Do not edit `CMakeCache.txt` by hand, uninstall the app, delete the project, or copy desktop libraries to work around a cache problem.

## Dependencies

Add `fmt` to the selected project in Market and install it, then use:

```cmake
find_package(fmt CONFIG REQUIRED)
target_link_libraries(native_lab PRIVATE fmt::fmt)
```

See [the vcpkg lab](vcpkg-guide.md). TinaIDE supplies tool and installation paths. Do not enter `CMAKE_TOOLCHAIN_FILE`, obsolete `TINA_VCPKG_ROOT`, or a desktop sysroot. For threads use `find_package(Threads REQUIRED)` and `Threads::Threads`, not a copied desktop `-lpthread` flag.

## Troubleshooting matrix

| Symptom | Check first | Fix direction |
| --- | --- | --- |
| Minimum-version or policy compatibility error | `cmake_minimum_required` and the dependency named by the error | Update the affected minimum version and policy with an explicit compatibility boundary |
| `Could not find ...Config.cmake` | Selected project, ABI, installation state, and config name | Install the dependency for this project, then use the upstream `find_package` name |
| Header not found | Header existence and target include paths | Fix `target_include_directories` or link the dependency target; avoid global paths |
| Android native build reports `unable to find library -lpthreads` | Check the project and its dependencies for explicit `pthreads` or `pthread` libraries. Check `LDFLAGS` and `LDLIBS` in project settings | Android provides thread functions in libc. Remove explicit thread libraries, use `Threads::Threads`, then reconfigure and build |
| `undefined reference` | Implementation in a target, library linkage, matching declaration/definition | Fix `add_library` / `add_executable` and `target_link_libraries` |
| CMake changes appear ignored | Saved file, selected target, and cache state | Reconfigure; clear and reconfigure if needed |
| Ninja or command permission error | Tool source and whether the build directory is app-managed | Reconfigure and retry; do not write desktop tool paths into the project |
| Graphics program exits immediately | Host type, entry point, assets, and runtime log | Use the matching SDL/raylib template and target; inspect the program exit code |

CMake 4.x no longer provides policy compatibility below 3.5. When an old minimum-version error appears, update the affected project or dependency and handle the named policy deliberately; do not replace the version with 4.x blindly. Build again and then Run after a fix. Clearing an editor diagnostic alone is not a successful acceptance check.

## Continue learning

- [Multiple files](../../tutorial-course/en/cpp-functions.md)
- [CMake lab](../../tutorial-course/en/cmake-practice.md)
- [Build reference](build-project.md)

# Compiler Settings

The Compiler page controls optimization, parallelism, CMake behavior, formatting, toolchains, sysroots, and optional environment redeployment.

## Compilation options

- Optimization levels: O0, O1, O2, O3
- Compilation threads: 1 to 8

Use O0 while debugging. Lower the thread count if the device overheats or becomes unresponsive.

### Disable child process restrictions

If a parallel build or PRoot terminal exits unexpectedly, save its last output and exit code first. To investigate system child process limits, open **Settings → Compiler → Disable child process restrictions** on Android 12 or later.

1. Start **Shizuku** with wireless debugging or computer ADB. Alternatively, enable Shizuku compatibility in **Stellar** and start its service. Enabling wireless debugging alone does not authorize TinaIDE.
2. Tap **Read current setting**, grant access in the manager, and note the original value. Reading does not change anything.
3. **Android 12 (API 31):** **Raise the child process limit** sets the count to 2147483647. Excessive CPU checks still apply. System configuration sync may later replace the value; TinaIDE does not disable sync. **Android 12L or later (API 32+):** choose **Disable child process monitoring**. Confirm the change and check the value read back. If it cannot be verified, read again rather than assuming success.
4. **Remove override and use system policy** deletes the override rather than restoring an earlier custom value. On Android 12L and later, the global override takes precedence over Developer options; clear it to return control to the system switch. No override does not by itself mean monitoring is on or off.

Without a running manager, **Show manual ADB commands** lists the read, change and delete commands for your device. Some Android 14+ devices also expose the switch in Developer options; it is not the “Background process limit” option.

These changes affect all apps and do not disable low-memory or vendor power management. Exit code 137 alone does not establish that Android restricted a child process. If the device overheats or stalls, try reducing compiler threads or CMake parallel jobs first.

## CMake and tool modes

CMake, Make, and clang-format can use native or proot modes. The proot choice appears only when the optional Linux environment is enabled.

The default compilation host is still the native tina-toolchain with an Android sysroot. Use proot only for workflows that require the Linux guest environment.

Build type is configured by the selected run configuration in the project workspace, so Compiler Settings no longer keeps a competing global value. The first load of an older project copies the legacy global value into that project's run configurations. Generators include Unix Makefiles and Ninja. CMake Parallel Jobs controls CMake build concurrency separately from the global compilation-thread preference.

## Formatting

Format Style chooses the base clang-format layout style. Project or ancestor `.clang-format` / `_clang-format` files take priority. Without one, indentation width, tab display width, and the spaces/tabs policy are shared with Editor Behavior instead of being silently replaced by the preset defaults.

## Toolchain management

The page shows:

- active toolchain;
- active NDK Runtime;
- sysroot installation state;
- import toolchain;
- import sysroot.

The NDK Runtime selects the compiler sysroot and C++ headers, the libc++ version statically linked into command-line C++ executables, the `libc++_shared.so` used by NativeActivity/SDL shared libraries and APK export, and the headers visible to clangd.

Toolchain archives can use tar.gz, tar.xz, or tar. Import extracts, validates, installs, registers, and activates the toolchain. Sysroots are imported separately.
Both imports read the selected document in the background; neither needs all-files access. Import one archive at a time. If the document cannot be read, check access and select it again. If validation fails after copying, check the archive layout. The original file is not deleted.
An imported sysroot must include `libc++_shared.so`, `libc++_static.a`, `libc++abi.a`, and the `libc++.a` linker script in every API directory.

Changing the NDK Runtime does not change the selected run target. An NDK shared-library template may still run its test executable until you select the library target or SDL mode.

## Redeploy development environment

When the optional Linux environment is enabled, **Redeploy development environment** performs a cleanup and initialization flow. Use it for a damaged PRoot environment or when terminal, debugging, and related guest tools fail together. Do not use it to fix one incorrect project flag.

## Troubleshooting

### proot is missing from a mode list

Enable the Linux development environment first.

### A toolchain imported successfully but builds still fail

Confirm the active toolchain, installed sysroot, current NDK Runtime, and project build flags.

### Execution still shows template output

Confirm that files were saved and inspect the selected CMake target and run configuration. Build diagnostics can show target selection and the final launched artifact.

## Related documentation

- [Settings overview](settings-overview.md)
- [Project settings](project-settings.md)
- [Build a project](build-project.md)
- [Linux and storage](linux-storage.md)

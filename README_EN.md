# TinaIDE

[![License: GPL v3](https://img.shields.io/badge/License-GPL%20v3-blue.svg?style=flat-square)](LICENSE)

**Write, run, and debug C++ on an Android phone or tablet.** TinaIDE is an open-source C/C++ IDE for Android. Edit, build, run, and debug a native executable on the device with the bundled Clang toolchain, Android sysroot, and LLDB.

[Download APK](https://github.com/wuxianggujun/TinaIDE/releases) · [Try the example](docs/examples/android-cmake-debug/) · [Debugging guide](feature/help/src/main/assets/help/en/debug-guide.md) · [中文文档](README.md)

[![TinaIDE on an Android emulator. Pause at line 5, change the divisor, and check the result at the same breakpoint.](image/debugger-preview.gif)](feature/help/src/main/assets/help/en/debug-guide.md)

[12-second demo on a landscape phone emulator](feature/help/src/main/assets/help/en/debug-guide.md) · [Pixel 7 in portrait](image/phone-editor.jpg) · [Pixel Tablet debugger](image/tablet-debugger.jpg) · [Test notes](docs/testing/promo-native-debugger-2026-12-14.md)

## Why does the average of 7 and 8 print as 7.0?

1. Install the APK for your device on Android 9 or later. Choose `arm64-v8a` for ARM64 devices or `x86_64` for an x86_64 emulator. First launch verifies and extracts the bundled compiler and Android sysroot. The log icon shows progress.
2. Download [Average-start.zip](docs/examples/Average-start.zip) without extracting it. Go to **Projects → ＋ → Import from Local**, pick a destination, then tap **Choose Archive** and select the ZIP. Open `Average-start` in the project list and run the `Average` target in **Debug** mode. It prints `Average: 7.0`.
3. Tap line 5 to set a breakpoint. Choose **Debug** next to **Run**. If the button is hidden, long-press **Run** and choose **Debug**. The first session unpacks LLDB. Choose **Continue** at `main`, then inspect `result` and the call stack.
4. Stop the session, change `/ 2` to `/ 2.0` on line 4 of `src/main.cpp` and repeat. Integer division discarded the fraction before assignment to `double`. The new value at the same breakpoint is `7.5`. Compare with [Average-fixed.zip](docs/examples/Average-fixed.zip) or [read the corrected source](docs/examples/android-cmake-debug/src/main.cpp).

| Integer division | Floating-point division |
| --- | --- |
| ![Paused with result = 7](image/result-before.jpg) | ![Paused with result = 7.5](image/result-after.jpg) |

On a Pixel 7, follow the [import menu](image/phone-imports.jpg), [archive dialog](image/phone-archive.jpg) and [Android file picker](image/phone-files.jpg). In the editor, long-press **Run** to open the [debug menu](image/phone-debug-menu.jpg). See the [illustrated walkthrough in Chinese](docs/guides/Native-Debug-Walkthrough.md) for the full session.

## Phone and tablet workspaces

On the **Pixel 7 phone emulator**, open a file in the left drawer. Close the drawer to give the editor the full width of the screen. Both emulators use the Chinese interface.

| Imported examples | Project drawer | Corrected source |
| --- | --- | --- |
| ![Pixel 7 projects](image/phone-projects.jpg) | ![Pixel 7 file tree](image/phone-drawer.jpg) | ![Pixel 7 showing main.cpp in portrait](image/phone-editor.jpg) |

On the **Pixel Tablet emulator**, LLDB is paused at line 5 with `result = 7.5`. The file tree stays open on the right. In windows at least 600 dp wide, choose a side in **Settings → Appearance → Tablet sidebar position**.

![Debugging Average-fixed on Pixel Tablet](image/tablet-debugger.jpg)

[Tablet projects](image/projects.jpg) · [Left sidebar](image/tablet-editor.jpg) · [Offline tutorials](image/tutorials.jpg) · [Profile and settings](image/profile.jpg) · [Illustrated guide](docs/guides/Native-Debug-Walkthrough.md)

## Core Features

### Compiler Integration

| Feature | Description |
|---------|-------------|
| Native Toolchain | Bundled `tina-toolchain` for clang / clang++ / lld |
| Android Sysroot | ABI-specific Android headers and runtime libraries |
| Build Modes | Single-file, Make, and CMake project flows |
| Optional PRoot Path | Available only when the Linux distro / PRoot environment is installed |

### Built-in vcpkg

Enable **Use built-in vcpkg** when creating a CMake project, or add dependencies to an existing project through **Market → vcpkg**. The app manages directories and filters libraries for the Android architecture. Declare CMake linkage and build the libraries on your device.

The APK includes a prebuilt Android CLI, helper tools, the port recipes, and a searchable catalog. Creating an empty project downloads no libraries. Updating the catalog, fetching uncached sources, or resolving a pinned revision can require network access.

Follow the [fmt exercise](feature/help/src/main/assets/tutorial-course/en/vcpkg-practice.md) in Tutorials. The [market reference](feature/help/src/main/assets/help/en/vcpkg-guide.md) explains installation modes and troubleshooting.

### Practical learning path

The offline [learning path](feature/help/src/main/assets/help/en/getting-started.md) covers IDE operation, C++ basics and ownership, CMake, vcpkg, SDL3 graphics, and mock AI collaboration. Learn provides ordered exercises; Help provides reference material. Examples use the native Android toolchain. AI lessons use static mock data; real requests use the provider, API, and key configured by the user in TinaIDE AI.

### LSP Language Services

| Feature | Description |
|---------|-------------|
| Code Completion | Semantic-level intelligent completion, supporting member access, headers, macros, etc. |
| Go to Definition | Quickly jump to the definition of functions, variables, and types |
| Find References | Find all usages of a symbol in the project |
| Hover Documentation | Display type information and documentation on cursor hover |
| Real-time Diagnostics | Detect syntax and semantic errors in real-time while editing |

### Editor Features

| Feature | Description |
|---------|-------------|
| Multi-tab Editing | Open multiple files simultaneously with quick switching |
| Tree-sitter Highlighting | C/C++/CMake syntax highlighting |
| Symbol Input Bar | Quick input of programming symbols (brackets, operators, etc.) |
| Undo/Redo | Complete editing history support |
| Auto Indentation | Smart code indentation |
| Line Numbers | Configurable line number area |

### Project Management

| Feature | Description |
|---------|-------------|
| File Tree Navigation | Dock the sidebar on either side in wide windows or open the left drawer in compact windows |
| Project Templates | Single-file / CMake executable / CMake library templates |
| compile_commands.json | Auto-generated to provide compilation configuration for LSP |

### Bottom Panel

| Tab | Function |
|-----|----------|
| Build Log | Search compiler and linker output. Tap a recognized diagnostic to open the source location in the project. |
| Debug Console | Inspect LLDB messages and the exit status after a session. |
| Diagnostics | LSP diagnostic list, click to jump to location |

Installation logs, build logs, and the debug console share a read-only editor with selection, copying, wrapping and search. Find the latest [installation log](feature/help/src/main/assets/help/en/linux-storage.md) in Settings under About.

Outline, Symbols, Bookmarks and Git are available from the panel overflow menu. Program output appears in the terminal or graphics runtime; application logs are available through the logging tools.

### Debugging (LLDB)

| Feature | Description |
|---------|-------------|
| Breakpoints | Enable, disable, set a condition or ignore a number of hits |
| Stepping | Step In / Step Over / Step Out |
| Inspection | Variables, call stack, watch expressions and hit counts |

### Git Integration

| Feature | Description |
|---------|-------------|
| Common Operations | status/diff/commit/log/checkout |
| Remote Operations | clone/fetch/pull/push (including rebase/force/tags options) |
| Credentials & Security | HTTPS credentials (encrypted by Keystore), SSH keys (passphrase supported) |
| Conflict Resolution | merge/rebase conflict workflows (continue/skip/abort) |

### Plugin System

| Feature | Description |
|---------|-------------|
| Plugin Manager | Install/uninstall/enable/disable (local directory) |
| Theme Plugins | Provide editor themes via plugins |
| Snippet Plugins | Show snippets in completion list and insert placeholders |
| Bundled Plugins | `assets/bundled_plugins/*` auto install/update on app start |
| Public Registry | Plugins, packages, and Linux distro metadata are published from `https://github.com/wuxianggujun/TinaIDE-Registry` |

TinaIDE 0.18.11 and later read the full `plugins/index.v3.json` history and
select the highest plugin version compatible with the host Plugin API and
`minAppVersion`. Older clients keep reading the conservative
`plugins/index.v2.json` view, while packages remain on `packages/index.v2.json`.
Marketplace requests do not fall back to legacy `plugins/index.json` /
`packages/index.json`; v2 and v3 reference the same immutable `.tinaplug`
artifacts. The Registry also publishes `linux-distro/manifest.v1.json`. Android uses the bundled Linux catalog while remote manifest verification is pending. Installing the optional Ubuntu 24.04 rootfs still requires a download. The experimental X11 desktop runs in its own `:x11` process. XFCE has yet to be verified on a physical device.

The [AI assistant](ai/README.md) is integrated into the sidebar and settings. Configure your own provider for real requests. The [graphics guide](docs/game-engine-plugin-sdl.md) covers SDL and NativeActivity templates.

### Opening files

Markdown and JSON open as editable text in the code editor. The [read-only viewers](docs/guides/File-Viewer-Guide.md) handle images, large text files, and binary files. Use the hex viewer to inspect individual bytes.

## Build TinaIDE from source

For contributors on Windows, install the Android SDK and NDK, JDK 17+, Git LFS, Python 3 and PowerShell 7. A normal checkout needs the nested submodules and the LFS objects associated with the selected revision.

```powershell
git lfs install
git clone --recurse-submodules https://github.com/wuxianggujun/TinaIDE.git
cd TinaIDE
git lfs pull
py -3 tools/cmake/install_host.py
pwsh ./tools/build-apk.ps1 -Install
```

Use `pwsh ./tools/build-apk.ps1 -Abi x86 -Install` for an x86_64 emulator. For an existing checkout, run `git submodule update --init --recursive` and `git lfs pull`. See the [host CMake setup](docs/toolchain-build-guide.md) before invoking Gradle directly.

```bash
./gradlew :app:assembleArm64Debug --no-daemon --console=plain
./gradlew -Ptina.devAbi=x86_64 :app:assembleX86_64Debug --no-daemon --console=plain
```

### Release side effects

Release tasks are not pure read-only checks. They may:

- increment `version.properties`
- back up R8 mapping files

Mapping files are only archived locally by the public build logic.

## Documentation

- [Quick Start](docs/快速开始.md) - Start using TinaIDE from scratch
- [Architecture Overview](docs/架构概览.md) - Understand project architecture
- [Development Guide](docs/开发指南.md) - Contribute to the project
- [Documentation Center](docs/README.md) - Complete documentation index
- [Linux Distro Runtime](docs/linux-distro-self-hosted-runtime.md) - Optional Linux environment and bundled catalog
- [X11 Desktop Module](core/linux-desktop/README.md) - `:x11` process boundary, socket layout, known issues
- [Third-party Notices](NOTICE.md) - Component and license inventory
- [Changelog](CHANGELOG.md) - Version update history

### Technical Documentation

- [GitHub Registry](docs/registry/GitHub-Registry.md)
- [ProGuard / R8 Rules](docs/proguard-rules-reference.md)
- [Toolchain Build Guide](docs/toolchain-build-guide.md)
- [Remote LSP Guide](docs/guides/Remote-LSP-Guide.md)
- [MT Data Files Provider](docs/guides/MT-Data-Files-Provider.md)

## License

TinaIDE is distributed under **GPL-3.0-or-later**.

- [`LICENSE`](LICENSE) — full GPL-3.0 text
- [`COPYRIGHT.md`](COPYRIGHT.md) — SPDX identifier, rationale, distribution requirements
- [`NOTICE.md`](NOTICE.md) — third-party components and their licenses

The custom "TinaIDE Open Source License Version 1.0" used before `0.18.29` is
superseded; its text is archived at
[`docs/third-party-notices/TinaIDE-Custom-License-v1.0-superseded.txt`](docs/third-party-notices/TinaIDE-Custom-License-v1.0-superseded.txt).
The relicensing was required to integrate the termux-x11 native X server (GPL-3.0).

### Read before distributing: TinaIDE AI AGPL and corresponding source

On 2026-11-01 the fork backported the author's plain **AGPL-3.0** license change,
removing the former non-commercial and user-count restrictions. The GPL-covered
TinaIDE parts and AGPL-covered AI source derived from RikkaHub retain their respective licenses
when combined under section 13. See the [recorded review](docs/licensing/rikkahub-agpl-review.md)
for the upstream commit, exact license hash, and scope. The integrated AI source is included in the repository under `ai/`; the generated source archive contains these files.

Distribution must preserve license, copyright, and modification notices and provide
complete corresponding source and build scripts matching the APK. Meet AGPL's
remote-network source obligations where applicable. Release pages include the
exact commit and recursive checkout instructions for remaining repository submodules; ordinary source ZIPs omit those submodules but include the `ai/` source directory.
Run `python tools/checks/check_distribution.py` before distribution. Passing this
license check does not replace Release device acceptance testing.

## Tech Stack

| Category | Technology |
|----------|------------|
| Languages | Kotlin, C++ |
| UI Framework | Jetpack Compose + Material 3 |
| Editor | Tina Editor (in-house, Compose + Canvas) |
| Syntax Highlighting | Tree-sitter |
| Compiler | native tina-toolchain |
| Sysroot | Android sysroot, installed per ABI |
| LSP Service | native clangd, with remote / PRoot / plugin providers |
| Build System | Gradle + CMake |
| Dependency Injection | Koin |
| Async Processing | Kotlin Coroutines + Flow |
| Optional Linux Environment | PRoot + Ubuntu 24.04 rootfs |
| Optional Graphical Desktop | termux-x11 (`libXlorie.so`) in a separate `:x11` process |

## Supported Architectures

| Architecture | Status | Usage |
|--------------|--------|-------|
| `arm64-v8a` | ✅ Primary | Physical devices |
| `x86_64` | ✅ Supported | Emulators |

- `minSdk`: 28 (Android 9.0+)
- `targetSdk`: 36
- `compileSdk`: 37

These values describe `:app`. Library modules such as `core:*` and `feature:*` use
`TinaVersions`, whose `COMPILE_SDK` constant is currently 36 — it does not match `:app`.

## System Requirements

### Development Environment

- Android Studio (latest stable version)
- JDK 17+
- PowerShell 7+
- Docker Desktop only for maintainers rebuilding runtime assets

### Runtime Environment

- Android 9.0+ (API 28+)
- Recommended 3GB+ RAM
- Recommended 800MB+ available storage (including sysroot)

## Project Structure

```text
TinaIDE/
├── app/                # App shell, startup, navigation, cross-module wiring
├── core/               # Shared runtime: compile, LSP, storage, plugin, security
├── feature/            # User-facing slices: editor, settings, help, workspace
├── editor-kit/         # TinaEditor submodule, mapped to six :core modules
├── ai/                 # Integrated libraries, with :ai:chat wired into :app
├── external/           # Local source dependencies and submodules
├── server/             # Public placeholder; backend moved to a private repo
├── docs/               # Project documentation
├── docker/             # Runtime asset build helpers
├── tools/              # Local development scripts and templates
└── build-logic/        # Gradle convention plugins
```

Architecture reminders:

- `app` handles startup, navigation, DI assembly, and cross-module coordination.
- `feature/*` owns user-facing flows.
- `core/*` owns reusable infrastructure.
- Default compile / LSP depends on native toolchain, not PRoot.
- PRoot is an optional Linux environment, not the default compiler host.
- The X11 desktop runs in a separate `:x11` process, so an X server crash cannot
  take down the IDE.

## Support

If TinaIDE helps you, you can [support ongoing maintenance](https://ifdian.net/a/wuxianggujun).
PRs are also welcome for features, bug fixes, and docs.

| WeChat | Alipay |
|--------|--------|
| <img src="./feature/settings/src/main/res/drawable-nodpi/donation_weixin.png" alt="WeChat donation QR code" width="220"> | <img src="./feature/settings/src/main/res/drawable-nodpi/donation_zhifubao.jpg" alt="Alipay payment QR code" width="220"> |

To quickly measure the project size while excluding third-party code and generated files:

```powershell
cloc . --exclude-dir=.git,build,.gradle,.idea,node_modules,external,temp,tmp,docs/assets
```

## Acknowledgments

- [LLVM Project](https://llvm.org/) - Compiler infrastructure
- [Tree-sitter](https://tree-sitter.github.io/) - Syntax highlighting parser
- [clangd](https://clangd.llvm.org/) - C/C++ language server

---

**Making mobile development more accessible**

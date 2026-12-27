# Settings Overview

Settings is grouped into development, experience, app permissions, and other sections.

## Which permissions do I need?

| Action | Permission |
| --- | --- |
| Create, edit or build a private project | No all-files access, Shizuku, or plugin grant. Export your sources before uninstalling. |
| Import a folder or archive into a private project | The system picker grants access to the selected content. The IDE copies it rather than building in the original folder. |
| Work directly in public `Documents/TinaIDE` | All-files access on Android 11+, legacy storage permissions on Android 9/10. Denying access does not move existing projects or prevent using private projects. |
| Relax system child-process limits | Use Shizuku/Stellar or manual ADB in [Compiler settings](compiler-settings.md). This is optional, not a prerequisite for building. |
| Enable a script plugin or install an exported APK | Plugin Manager handles the plugin's declared capabilities. Android separately manages permission to install from this source. Exporting an APK alone does not require install permission. |
| Use AI voice input or record audio in an SDL program hosted by the IDE | Grant microphone access when requested, or select **App permissions → Microphone**. Editing, building, and debugging programs without recording remain available after denial. An exported APK declares and requests its own permissions. |

**Storage → MT access** exposes TinaIDE-owned directories through the system document picker; it does not give the IDE more access to your device. Turn it off if you do not need this entry.

On first launch, **App permissions** appears before the toolchain is extracted. All permissions are optional. Tap **Continue to toolchain installation** to skip them. Later, open **Settings → App permissions** and tap a row to request or manage access. Status updates when you return from Android settings.

On Android 11 and later, working directly in the public project folder requires All files access, which also covers other shared files. Private projects need no storage permission. Camera access lets you take photos in chat and use the camera in programs run in the IDE. On Android 13 and later, you can allow notifications for background services and tasks.

## Development

### Editor

Fonts, editor theme, line numbers, wrapping, rainbow brackets, folding, whitespace, indentation, Tab behavior, and hardware acceleration.

### Language Server

clangd mode, indexing, Clang-Tidy, completion presentation, Signature Help, Inlay Hints, Semantic Tokens, Remote LSP host and port, synchronization, rsync, and connection tests.

See [LSP settings](lsp-settings.md).

### Compiler

Optimization, build concurrency, CMake/Make/clang-format modes, generator, formatting style, active toolchain, NDK Runtime, sysroot, imports, and optional environment redeployment. Build type belongs to the selected project run configuration.

### Project

Auto-save and backup, default source location, APK export type, native include/library/runtime paths, compiler/linker flags, and CMake arguments.

### Storage

Standard C/C++ projects do not require Linux. With the Linux environment enabled, install Ubuntu 24.04 from the built-in list and inspect installation progress, the active profile, and runtime health. There is no arbitrary URL or local rootfs import. MT access and storage cleanup do not require Ubuntu.

See [Linux environment and storage](linux-storage.md).

### Git

HTTPS credentials and SSH key generation, import, default key, key list, and host bindings.

### Plugins and packages

Plugins manages installed extensions, local .tinaplug imports, permissions, themes, LSP dependencies, logs, and uninstall. Browse new plugins from Marketplace.

Packages manages installed Linux and Android package states, updates, details, dependencies, and platform-specific uninstall. Browse new packages from Marketplace.

## Experience

### Terminal

Terminal theme, font, backend, shell, Linux-tool health, package manager, guest development packages, Zsh, Locale support, cursor behavior, and interaction Locale.

See [Terminal settings](terminal-settings.md).

### TinaIDE AI

TinaIDE AI manages models, providers, MCP, assistants, chat preferences, and provider API keys inside the `ai/` module. The host app owns the entry point, container, and lifecycle; it does not create a second credential store.

For model or provider problems, check TinaIDE AI settings. If the panel fails to mount, export TinaIDE logs and diagnose the host integration.

### Appearance

Change the app theme, tablet sidebar position or debug toolbar position. Dock the tree on the left or right at 600 dp or wider. In a narrow window, swipe from the left. See [Appearance settings](appearance-settings.md).

### Keyboard

Hardware-keyboard shortcuts for saving, tabs, undo/redo, and bookmarks.

## Other

### Help Center

Browse categories, search, and read localized Markdown help.

### Developer Options

When enabled for the current build, tap the version information five times within three seconds on About to unlock diagnostic and test tools. Change these options only when you understand their effect.

### About

Version, GitHub, logs, PRoot logs, crash-report preference, cleanup, and open-source licenses.

## Donate

Open **Profile → Donate**, between **Settings** and **About**, for WeChat and Alipay donation codes and a link to Afdian.

## Where to start

- Completion, navigation, diagnostics → Language Server
- Build, toolchain, formatting → Compiler and Project
- rootfs, environment, storage → Storage
- Terminal, shell, guest tools → Terminal
- Git authentication → Git
- AI models and providers → TinaIDE AI
- Logs and licenses → About

## Related documentation

- [Getting started](getting-started.md)
- [Editor settings](editor-settings.md)
- [Compiler settings](compiler-settings.md)
- [Project settings](project-settings.md)
- [Git settings](git-settings.md)
- [Plugin settings](plugins-settings.md)
- [Package management](package-manager.md)
- [Appearance settings](appearance-settings.md)
- [Keyboard settings](keyboard-settings.md)
- [About and logs](about-and-logs.md)

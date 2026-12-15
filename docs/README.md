# TinaIDE 文档中心

第一次使用 TinaIDE，可以先[安装并运行一个 CMake 项目](快速开始.md)，再跟着[图文示例](guides/Native-Debug-Walkthrough.md)设置断点。开发者可以直接查下面的模块入口。

| 我想做什么 | 打开哪篇文档 |
| --- | --- |
| 看安装进度、检查环境、导出记录 | [安装日志](../feature/help/src/main/assets/help/linux-storage.md) · [日志与反馈](../feature/help/src/main/assets/help/about-and-logs.md) |
| 调试自己的 C++ 程序 | [LLDB 实战与截图](guides/Native-Debug-Walkthrough.md) · [Average 工程](examples/android-cmake-debug/) · [断点条件与观察](../feature/help/src/main/assets/help/debug-guide.md) |
| 对照手机抽屉和平板侧栏 | [Pixel 7 与 Pixel Tablet 截图](快速开始.md#在手机和平板上找到同一个文件) · [外观设置](../feature/help/src/main/assets/help/appearance-settings.md) |
| 了解哪些操作需要网络 | [vcpkg 与依赖源码](vcpkg.md) · [内置包与共享库](../feature/help/src/main/assets/help/package-manager.md) |
| 复核实录结果 | [模拟器实录验收](testing/promo-native-debugger-2026-12-14.md) · [测试索引](testing/README.md) |

## 优先阅读

- [快速开始](快速开始.md)涵盖安装 APK、首次运行、源码构建与常见问题。
- [架构概览](架构概览.md)：启动入口、模块分层、编辑器语言服务分流、进程边界
- [模块功能说明](模块功能说明.md)：当前 Gradle 模块、外部本地模块与复合构建职责
- [开发指南](开发指南.md)：本地开发、验证命令、提交与协作约束
- [文档状态与生命周期](documentation-status.md)：文档可信层级、历史参考边界与后续清理规则
- [项目 README](../README.md)：项目定位、功能概览、仓库结构
- [English README](../README_EN.md)：与中文首页同步维护的英文项目入口

## 许可证（先读这一节）

自 `0.18.29` 起 TinaIDE 以 **GPL-3.0-or-later** 分发。

- [`LICENSE`](../LICENSE)：GPL-3.0 全文
- [`COPYRIGHT.md`](../COPYRIGHT.md)：SPDX 标识符、变更原因与分发要求
- [`NOTICE.md`](../NOTICE.md)：第三方组件与许可证清单
- [`TinaIDE AI 许可审查`](licensing/rikkahub-agpl-review.md)：纯 AGPL-3.0 同步依据、GPL / AGPL 组合义务及发布校验

新增第三方依赖前必须确认许可证与 GPL-3.0 兼容，并同步 `NOTICE.md`。

## 当前事实源

当文档和代码冲突时，以下文件优先：

- 模块清单与 included builds：`settings.gradle.kts`
- App 构建、ABI flavor、工具链校验任务：`app/build.gradle.kts`
- 首页与主编辑器入口：`app/src/main/java/com/wuxianggujun/tinaide/ui/MainPortalActivity.kt`、`app/src/main/java/com/wuxianggujun/tinaide/MainActivity.kt`
- 本地构建脚本：`tools/build-apk.ps1`
- 首次启动与依赖安装：`app/src/main/java/com/wuxianggujun/tinaide/startup/StartupFlowManager.kt`
- 依赖安装页状态机：`feature/workspace/src/main/java/com/wuxianggujun/tinaide/ui/workspace/DependencyInstallViewModel.kt`
- Native 工具链与 sysroot：`core/ndk/src/main/java/com/wuxianggujun/tinaide/core/ndk/AndroidNativeToolchainManager.kt`、`core/ndk/src/main/java/com/wuxianggujun/tinaide/core/ndk/AndroidSysrootManager.kt`
- 编译与运行主流程：`core/compile/src/main/java/com/wuxianggujun/tinaide/core/compile/CompileProjectUseCase.kt`
- 原生调试由 [core/debug](../core/debug/) 维护。安装、构建与调试输出共用 [OutputLogPanel](../feature/output/src/main/java/com/wuxianggujun/tinaide/ui/compose/components/LogViewer.kt)。
- 编辑器语言服务分流：`core/editor-lsp/src/main/java/com/wuxianggujun/tinaide/core/editorlsp/LspEditorManager.kt`
- 内建 CMake / Make 语言服务：`core/editor-lsp/src/main/java/com/wuxianggujun/tinaide/core/editorlsp/BuiltinLanguageServiceSession.kt`、`core/editor-lsp/src/main/java/com/wuxianggujun/tinaide/core/editorlsp/CMakeLanguageServiceSession.kt`、`core/editor-lsp/src/main/java/com/wuxianggujun/tinaide/core/editorlsp/MakeLanguageServiceSession.kt`
- LSP 会话与连接提供者：`core/lsp/src/main/java/com/wuxianggujun/tinaide/core/lsp/LspClientSession.kt`
- 插件 LSP：`core/plugin/src/main/java/com/wuxianggujun/tinaide/plugin/lsp/LspPluginManager.kt`
- TinaIDE AI：`app/src/main/java/com/wuxianggujun/tinaide/ui/compose/components/DrawerContent.kt`、`app/src/main/java/com/wuxianggujun/tinaide/settings/SettingsActivity.kt`、`ai/chat`
- 帮助文档入口：`feature/help/src/main/java/com/wuxianggujun/tinaide/core/help/HelpRepository.kt`、`feature/help/src/main/assets/help/*.md`、`feature/help/src/main/assets/help/en/*.md`
- PRoot / Linux 环境：`core/proot/src/main/java/com/wuxianggujun/tinaide/core/proot/PRootBootstrap.kt`、`core/proot/src/main/java/com/wuxianggujun/tinaide/core/proot/LinuxDistroCatalogRepository.kt`、`core/proot/src/main/java/com/wuxianggujun/tinaide/core/proot/RemoteLinuxDistroManifestSource.kt`、`core/linux-distro/src/main/assets/linux-distro/manifest.json`
- X11 图形桌面与 `:x11` 进程边界：`core/linux-desktop/src/main/AndroidManifest.xml`、`core/linux-desktop/src/main/java/com/wuxianggujun/tinaide/core/linuxdesktop/LinuxDesktopServiceImpl.kt`、`core/linux-desktop/src/main/java/com/wuxianggujun/tinaide/core/linuxdesktop/X11SocketLayout.kt`、`core/linux-desktop/README.md`
- 许可证与第三方清单：`LICENSE`、`COPYRIGHT.md`、`NOTICE.md`

## 文档导航

### 入门

- [快速开始](快速开始.md)
- [开发指南](开发指南.md)
- [国际化规范](i18n.md)
- [CMake 与 vcpkg 实践课](../feature/help/src/main/assets/tutorial-course/vcpkg-practice.md)讲解添加依赖、链接和运行。市场显示的状态见 [vcpkg 速查](../feature/help/src/main/assets/help/vcpkg-guide.md)。
- [vcpkg 集成与维护](vcpkg.md)：内置运行时、工具快照、目录更新和应用管理的项目 / 共享模式
- [实践学习路线](../feature/help/src/main/assets/help/getting-started.md)：IDE、C++、CMake、vcpkg、图形与 AI 模拟练习；帮助页补充速查
- [项目约定](project-conventions.md)

### 架构与设计

- [架构概览](架构概览.md)
- [模块功能说明](模块功能说明.md)
- [文档状态与生命周期](documentation-status.md)
- [设计文档索引](design/README.md)

### 功能与实现

- [Android-hosted LLVM 工具链对比与风险分析](android-hosted-llvm-toolchain-analysis.md)
- [Clang Android 执行权限修复](clang-android-exec-fix.md)
- [Toolchain 构建与同步指南](toolchain-build-guide.md)
- [ProGuard / R8 规则参考](proguard-rules-reference.md)
- [自研 Linux 发行版运行时](linux-distro-self-hosted-runtime.md)
- [遥测与自托管上报（AegisHub）](telemetry.md)：上报内容、配置项、自建实例与排查入口
- [X11 图形桌面模块说明](../core/linux-desktop/README.md)：`:x11` 进程边界、socket 布局、已知问题（尚未在真机验证）
- [游戏引擎插件图形运行（SDL / NativeActivity）](game-engine-plugin-sdl.md)

### 使用指南

- [原生程序调试](guides/Native-Debug-Walkthrough.md)涵盖断点、变量、单步与调用栈。
- [LSP 语言服务排障](guides/LSP-Debug-Guide.md)用于补全、诊断与连接问题。
- [远程 LSP 指南](guides/Remote-LSP-Guide.md)
- [PC LSP 代理配置](guides/PC-LSP-Proxy-Setup-Guide.md)
- [MT Data Files Provider](guides/MT-Data-Files-Provider.md)
- [文件预览指南](guides/File-Viewer-Guide.md)
- [Hex Viewer 设计说明](guides/Hex-Viewer-Design.md)
- [分支管理与正式发布指南](guides/Branch-Management-Guide.md)（`main` 仅正式发版时更新，先合并 `main` 再打 Tag）

### 测试与排障

- [测试文档索引](testing/README.md)
- [LSP 明文通信错误](troubleshooting/LSP-CLEARTEXT-ERROR.md)：`docs/troubleshooting/` 当前唯一条目

### 插件与规划

- [插件文档索引](plugins/README.md)
- [插件 API 契约](plugin-api-contract.md)
- [GitHub Registry](registry/GitHub-Registry.md)
- [规划文档索引](planning/README.md)

## 当前文档口径

为了避免继续沿用旧叙事，先明确以下口径：

- 默认编译 / 运行链路依赖的是 `Android sysroot + native tina-toolchain`，不是 PRoot。
- Android 原生程序直接使用内置 LLDB。选装 PRoot 后，可在 Ubuntu 环境使用其工具和调试器。
- Linux 发行版只剩 Ubuntu 24.04；Alpine 支持已在 `0.18.29` 整体移除。
- 编辑器语言服务不是单一路径：C/C++ 走 `clangd`，CMake / Make 走内建语言服务，其他语言可走插件 LSP。
- App 首次启动默认只安装内置运行资产；只有显式进入 Linux 环境相关流程时，才会通过自研 Linux 发行版管理器安装 rootfs 与 guest toolchain。
- X11 图形桌面代码路径完整，但**尚未在真机验证 XFCE 桌面**；它跑在 `:x11` 独立进程，不要按已交付功能对待。
- 项目以 GPL-3.0-or-later 分发；TinaIDE AI 集成源码采用纯 AGPL-3.0，旧附加限制已解除。分发仍需许可全文和对应源码，依据见 [许可审查](licensing/rikkahub-agpl-review.md)。
- 设计、规划、Docker 与工具脚本文档的可信层级，以 [文档状态与生命周期](documentation-status.md) 为准。

## 说明

- 遇到运行时、构建或模块边界问题，优先回到“当前事实源”校对。
- 版本变更请以 [CHANGELOG.md](../CHANGELOG.md) 为准。

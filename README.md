# TinaIDE

[![License: GPL v3](https://img.shields.io/badge/License-GPL%20v3-blue.svg?style=flat-square)](LICENSE)
[![爱发电](https://img.shields.io/badge/%E7%88%B1%E5%8F%91%E7%94%B5-%E6%94%AF%E6%8C%81%E5%BC%80%E6%BA%90-946ce6?style=flat-square)](https://ifdian.net/a/wuxianggujun)

**在 Android 手机和平板上编写、运行和调试 C++。** TinaIDE 是开源的 C/C++ IDE，内置 Clang、CMake、clangd 和 LLDB。你可以在同一台设备上从新建项目一直做到断点调试。

[下载 APK](https://github.com/wuxianggujun/TinaIDE/releases) · [快速开始](docs/快速开始.md) · [调试实战](docs/guides/Native-Debug-Walkthrough.md) · [文档中心](docs/README.md) · [English](README_EN.md)

[![TinaIDE 在 Android 模拟器上运行 C++，在第 5 行检查变量，修改除数后再次命中断点](image/debugger-preview.gif)](docs/guides/Native-Debug-Walkthrough.md)

[12 秒横屏手机模拟器实录](docs/guides/Native-Debug-Walkthrough.md) · [Pixel 7 竖屏](image/phone-editor.jpg) · [Pixel Tablet 调试大图](image/tablet-debugger.jpg) · [验证记录](docs/testing/promo-native-debugger-2026-12-14.md)

## 从一道平均数题开始

7 和 8 的平均数为什么打印成了 `7.0`？下载 [Average-start.zip](docs/examples/Average-start.zip)，保留 ZIP 格式。在 **项目 → ＋ → 从本地导入** 选择保存位置，点 **选择压缩包**，选中刚下载的文件。

从项目列表打开 `Average-start`，用 **Debug** 运行 `Average`。点 `src/main.cpp` 第 5 行 `return result;` 左侧的行号，再点 **调试 → 继续**。程序还没返回，变量窗口里已经能看到 `result = 7`。

| 整数除法 `/ 2` | 浮点除法 `/ 2.0` |
| --- | --- |
| ![断点处 result 为 7](image/result-before.jpg) | ![同一断点处 result 为 7.5](image/result-after.jpg) |

停止调试，把第 4 行的 `/ 2` 改为 `/ 2.0`。再次运行，输出为 `Average: 7.5`。在同一行暂停，确认 `result` 的值也变成了 `7.5`。可以导入 [Average-fixed.zip](docs/examples/Average-fixed.zip) 对照，或直接[查看示例源码](docs/examples/android-cmake-debug/src/main.cpp)。

## 快速开始

1. Android 9 及以上，在 [Releases](https://github.com/wuxianggujun/TinaIDE/releases) 选择匹配设备的 APK。常见 ARM64 手机和平板选 `arm64-v8a`，x86_64 模拟器选 `x86_64`。
2. 首次打开时可按需授权，也可直接点 **继续安装工具链**。等待内置 Android sysroot 和 Clang 工具链校验、解压，点击安装页左上角的日志图标查看过程。
3. 从 **项目 → ＋** 选单文件或 **CMake Executable**。编辑 `main.cpp` 并运行。普通终端程序的输出会出现在 **运行输出**。
4. 点击 **运行** 右边的 **调试**。如果顶栏空间不足，长按 **运行** 选择 **调试**。首次调试会单独校验和解压内置 LLDB。

### 在 CMake 中使用 vcpkg

创建项目时可勾选 **使用内置 vcpkg**，已有项目也可从 **市场 → vcpkg** 添加依赖。APK 包含 Android 版预编译 CLI、辅助工具、离线目录和 ports 快照。新建的纯空清单不下载第三方库。主动更新目录、首次获取库源码或补齐指定版本的 Git 对象时可能需要网络。

[用 fmt 构建第一个带依赖的项目](feature/help/src/main/assets/tutorial-course/vcpkg-practice.md) · [离线范围与安装模式](docs/vcpkg.md)

## 工作区与学习路线

| 想做的事 | 从这里开始 |
| --- | --- |
| 编辑与导航 | 自研 [Tina Editor](editor-kit/) 支持多标签、增量高亮和会话恢复。clangd 提供补全、诊断、跳转、查找引用和重命名。状态栏可检查编译数据库、头文件路径与实际编译参数。 |
| 调试本机程序 | [原生 LLDB](feature/help/src/main/assets/help/debug-guide.md) 支持断点、单步、变量、调用栈和观察表达式。窗口宽度达到 600 dp 时，可从 **我的 → 设置 → 外观 → 平板侧边栏位置** 切换左右停靠。 |
| 排查问题 | 安装日志、构建日志和调试控制台复用只读编辑器，支持搜索、换行和选择复制。编译诊断可定位到项目内源码。 |
| 学习 C++ | [内置课程](feature/help/src/main/assets/help/getting-started.md) 包括 C++、多文件、标准库、RAII、CMake、vcpkg、SDL3 和 AI 模拟练习。中英文正文可离线阅读。 |
| 管理项目 | Git 支持分支、提交、同步、差异对比和冲突处理。Markdown 和 JSON 可直接编辑。用[只读查看器](docs/guides/File-Viewer-Guide.md)打开图片、大文本和二进制文件。 |
| 扩展工作区 | 通过[插件](docs/plugins/README.md)添加主题、片段、菜单与语言服务。侧栏内的 TinaIDE AI 支持模型、渠道与 MCP，真实请求需配置提供商。 |
| 开发图形程序 | 查看 [SDL 和 NativeActivity 指南](docs/game-engine-plugin-sdl.md)了解图形入口与模板。需要 Linux 工具时可选装 Ubuntu 24.04 / PRoot。 |

## 手机和平板上的工作区

在 **Pixel 7 手机模拟器**上，从左侧抽屉打开文件。收起抽屉后，代码占满竖屏宽度。

| 导入两份示例 | 展开文件树 | 编辑修正版 |
| --- | --- | --- |
| ![手机项目列表](image/phone-projects.jpg) | ![手机项目抽屉](image/phone-drawer.jpg) | ![手机竖屏打开 main.cpp](image/phone-editor.jpg) |

在 **Pixel Tablet 平板模拟器**上，文件树可以一直展开。下图中 LLDB 停在第 5 行，底部的变量面板显示 `result = 7.5`，右边可以看到项目名和构建产物。

![Pixel Tablet 上的 Average-fixed 调试工作区](image/tablet-debugger.jpg)

[平板项目列表](image/projects.jpg) · [左侧停靠](image/tablet-editor.jpg) · [内置教程](image/tutorials.jpg) · [我的与设置](image/profile.jpg) · [更多截图与日志说明](docs/guides/Native-Debug-Walkthrough.md)

## 插件、包与 Linux distro Registry

插件市场与依赖包市场的发布内容已经独立到公开仓库：

```text
https://github.com/wuxianggujun/TinaIDE-Registry
```

该仓库承载插件 `plugins/index.v3.json` 完整视图、`plugins/index.v2.json` 旧宿主兼容视图、
依赖包 `packages/index.v2.json`、`linux-distro/manifest.v1.json`、单项详情、发布包和构建脚本。
`0.18.11+` 客户端从 v3 按 Plugin API 与 `minAppVersion` 选择最高兼容插件版本；旧客户端
继续读取只包含 `0.17.11 + Plugin API v1` 兼容版本的 v2。市场请求不回退旧的
`plugins/index.json` / `packages/index.json`；v2/v3 共用同一套不可覆盖的 `.tinaplug` 制品。
Linux 发行版目录使用随包 manifest。远程 manifest 和此前的未签名缓存当前停用。安装可选 Ubuntu 环境时仍需获取 rootfs。详见 [Registry 说明](docs/registry/GitHub-Registry.md)。

## 从源码构建 APK

普通用户直接安装 APK 即可。贡献者需准备 Android Studio、Android SDK/NDK、JDK 17+、Git LFS、Python 3 和 PowerShell 7。首次检出要包含编辑器和嵌套子模块。

```powershell
git lfs install
git clone --recurse-submodules https://github.com/wuxianggujun/TinaIDE.git
cd TinaIDE
git lfs pull
py -3 tools/cmake/install_host.py
pwsh ./tools/build-apk.ps1 -Install
```

模拟器构建使用 `pwsh ./tools/build-apk.ps1 -Abi x86 -Install`。已有工作目录请先执行 `git submodule update --init --recursive` 和 `git lfs pull`。多设备选择、Gradle 命令与常见错误见[快速开始](docs/快速开始.md)。

## 当前运行时模型

### 默认开发链路

默认链路覆盖编译、运行、调试和语言服务。

- `core:debug` 管理随包 LLDB、断点和调试会话
- `core:ndk` 管理 native toolchain 与 Android sysroot
- `core:compile` 负责编译策略与运行流程
- `core:lsp` 提供 native / PRoot / remote clangd 连接

### 可选 Linux 环境

用于终端与 Linux 工具，当前唯一支持的发行版是 Ubuntu 24.04：

- `core:linux-distro` 提供发行版 manifest、下载校验与安装描述
- `core:proot` 通过 `SelfHostedLinuxDistroRuntime` 管理 rootfs 安装与 PRoot 生命周期
- `feature:terminal` 提供终端 UI 与会话管理

### 可选 X11 图形桌面（尚未在真机验证）

- `core:linux-desktop` 管理 X server 状态机、`$TMPDIR` socket 布局、guest 桌面组件安装与会话启动
- `:termux-x11-lorie`（`external/termux-x11/lorie`）提供 `libXlorie.so`，即编译为单个 `.so` 的完整 X.Org 栈
- X server 与渲染 UI 同处 `:x11` 进程，与主进程隔离：lorie 把 libc 的 `exit()`/`abort()` 覆盖成 `_exit()`，放在主进程会让 X server 崩溃连带杀死 IDE

### 维护者可选资产重建

日常构建使用当前提交的 Git LFS 资产。需要重建或同步时，请按[工具链指南](docs/toolchain-build-guide.md)分别处理 LLVM、Android CMake 与 sysroot，按[调试器运行时说明](docs/licensing/native-debugger-runtime-review.md)核对 LLDB 归档。

## Release 注意事项

Release 任务不只是“生成 APK”，还可能触发以下副作用：

- 自动递增 `version.properties`
- 备份 R8 mapping 文件
- mapping 文件仅由公开构建逻辑做本地归档

另外，脚本方式的 Release 构建会同时检查本地签名配置：

- `keystore.properties`（可从 `keystore.properties.example` 复制）
- `keystore/release.jks`（或 `storeFile` 指向的本地 keystore）

## 文档

- [快速开始](docs/快速开始.md)
- [架构概览](docs/架构概览.md)
- [开发指南](docs/开发指南.md)
- [文档中心](docs/README.md)
- [Linux distro 运行时](docs/linux-distro-self-hosted-runtime.md)
- [X11 图形桌面模块说明](core/linux-desktop/README.md)
- [GitHub Registry](docs/registry/GitHub-Registry.md)
- [第三方组件与许可证清单](NOTICE.md)
- [更新日志](CHANGELOG.md)

## 许可证

TinaIDE 以 **GPL-3.0-or-later** 分发。

- [`LICENSE`](LICENSE)：GPL-3.0 全文
- [`COPYRIGHT.md`](COPYRIGHT.md)：SPDX 标识符、许可证变更原因与分发要求
- [`NOTICE.md`](NOTICE.md)：第三方组件与许可证清单

`0.18.29` 之前使用的自定义许可证 "TinaIDE Open Source License Version 1.0" 已废弃，
文本备份在 [`docs/third-party-notices/TinaIDE-Custom-License-v1.0-superseded.txt`](docs/third-party-notices/TinaIDE-Custom-License-v1.0-superseded.txt)。
改用 GPL-3.0 的直接原因是集成 termux-x11 提供的 Android 原生 X server（GPL-3.0）。

### 分发前必读：AI 集成源码的 AGPL 许可与对应源码

`ai/` 内集成的上游来源代码保留纯 **AGPL-3.0-only** 许可及版权声明；TinaIDE 自有代码继续适用 GPL-3.0-or-later。两部分依 GPL / AGPL 第 13 条组合，各自保留原许可。来源、提交与哈希核验见 [`RikkaHub 许可审查`](docs/licensing/rikkahub-agpl-review.md) 与 [`ai/README.md`](ai/README.md)。分发时须保留 `ai/LICENSE` 并提供对应源码。

对外分发 APK 时须保留许可/版权与修改记录，提供匹配该产物的完整源码和构建脚本；
适用时履行 AGPL 远程网络交互的源码提供义务。Release 页给出精确提交与递归检出命令，
普通 source ZIP 不含子模块。`python tools/checks/check_distribution.py` 校验真实许可及随包全文，
通过许可门禁不代替 Release 真机验收。

## 技术栈

| 类别 | 技术 |
|------|------|
| 语言 | Kotlin, C++ |
| UI | Jetpack Compose, Material 3 |
| 编辑器 | Tina Editor（Compose + Canvas） |
| 高亮 | Tree-sitter |
| 编译 | native tina-toolchain |
| Sysroot | Android sysroot（按 ABI 安装） |
| LSP | native clangd，支持 remote / PRoot provider |
| 构建 | Gradle + CMake |
| 依赖注入 | Koin |
| 并发 | Kotlin Coroutines + Flow |
| 可选 Linux 环境 | PRoot + Ubuntu 24.04 rootfs |
| 可选图形桌面 | termux-x11（libXlorie.so），`:x11` 独立进程 |

## 支持架构

| 架构 | 状态 | 用途 |
|------|------|------|
| `arm64-v8a` | ✅ 主支持 | 真机 |
| `x86_64` | ✅ 支持 | 模拟器 |

- `minSdk`: 28
- `targetSdk`: 36
- `compileSdk`: 37

以上是 `:app` 的口径。`core:*`、`feature:*` 等 library 模块走 `TinaVersions`，其中
`COMPILE_SDK` 常量当前是 36，与 `:app` 不一致。

## 项目结构

```text
TinaIDE/
├── app/                # 应用壳、导航、启动流程、跨模块装配
├── core/               # 编译、LSP、工具链、Git、插件、存储等复用能力
├── feature/            # 编辑器、终端、设置、帮助、预览、工作区等用户功能
├── editor-kit/         # TinaEditor 子模块，映射六个编辑器模块
├── ai/                 # 随宿主构建的 AI 库，应用直接依赖 :ai:chat
├── external/           # 本地源码依赖与子模块
├── server/             # 公开占位说明；后端已迁入私有仓库
├── docs/               # 项目文档
├── docker/             # 运行资产构建脚本
├── tools/              # 本地开发脚本与模板
└── build-logic/        # Gradle 约定插件
```

## 架构要点

- `app` 负责启动流程、导航和跨模块编排
- `feature/*` 负责用户可见功能切片
- `core/*` 负责复用能力与运行时基础设施
- 默认编译 / LSP 依赖 native toolchain，不要求 PRoot
- PRoot 是可选 Linux 环境，而不是默认编译宿主
- X11 桌面跑在 `:x11` 独立进程，X server 崩溃不影响主进程

## 系统要求

### 开发环境

- Android Studio、Android SDK/NDK、Git LFS、Python 3
- JDK 17+
- PowerShell 7+（推荐）
- Docker Desktop（仅维护者需要）

### 运行环境

- Android 9.0+（API 28+）
- 推荐 3GB+ RAM
- 推荐预留至少 800MB 可用空间

## 支持项目

TinaIDE 已决定彻底开源，后续精力会优先放在稳定维护和社区协作上。
如果这个项目对你有帮助，欢迎通过赞赏支持持续维护。
如果更习惯在线赞助，也可以通过 [爱发电支持无相孤君继续开源](https://ifdian.net/a/wuxianggujun)。
也欢迎直接提交 PR，一起补功能、修 bug、改文档。

| 微信赞赏码 | 支付宝收款码 |
|------------|--------------|
| <img src="./feature/settings/src/main/res/drawable-nodpi/donation_weixin.png" alt="微信赞赏码" width="220"> | <img src="./feature/settings/src/main/res/drawable-nodpi/donation_zhifubao.jpg" alt="支付宝收款码" width="220"> |

你也可以用下面的命令快速统计当前项目源码规模，默认排除第三方库和生成物：

```powershell
cloc . --exclude-dir=.git,build,.gradle,.idea,node_modules,external,temp,tmp,docs/assets
```

## 致谢

- [LLVM Project](https://llvm.org/)
- [clangd](https://clangd.llvm.org/)
- [Tree-sitter](https://tree-sitter.github.io/)

---

更多设计与实现细节请从 [docs/README.md](docs/README.md) 进入。

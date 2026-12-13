# TinaIDE

[![License: GPL v3](https://img.shields.io/badge/License-GPL%20v3-blue.svg?style=flat-square)](LICENSE)
[![爱发电](https://img.shields.io/badge/%E7%88%B1%E5%8F%91%E7%94%B5-%E6%94%AF%E6%8C%81%E5%BC%80%E6%BA%90-946ce6?style=flat-square)](https://ifdian.net/a/wuxianggujun)

> 最后人工核验：2026-09-09
>
> 运行在 Android 设备上的 C/C++ IDE，默认使用 `native tina-toolchain + Android sysroot`；可选提供自研 Linux distro / PRoot 环境。
>
> 自 `0.18.29` 起，本项目以 **GPL-3.0-or-later** 分发，详见 [许可证](#许可证)。

[English](README_EN.md)

---

TinaIDE 是面向手机和平板的移动端 IDE。运行时按职责分层：

- 默认开发链路：内置 `native tina-toolchain`、`Android sysroot`、native clangd/LSP
- 可选 Linux 环境：基于 `core:linux-distro + PRoot` 的 Ubuntu 24.04 终端与 Linux 工具链路
- 可选图形桌面（开发中）：基于 `core:linux-desktop` + termux-x11 的 X11 桌面，跑在 `:x11` 独立进程

这意味着：

- 基础编译、运行、clangd 补全不再依赖 PRoot
- PRoot 主要服务终端、Linux 工具、部分插件 / 调试扩展能力
- X11 桌面是最上面一层可选能力，尚未在真机验证

## 特性

- 原生 C/C++ 工具链：内置 `tina-toolchain`，提供 clang / clang++ / clangd 等能力
- Android sysroot：按 ABI 安装与校验运行时必需的头文件和库
- 代码智能：native clangd + LSP，支持补全、诊断、按实际可用性展示 Quick Fix、跳转定义、查找引用、重命名与悬浮信息
- C++ 编译上下文诊断：从编辑器状态栏查看当前文件实际使用的编译数据库、编译器、语言标准、Target、Sysroot、头文件路径、宏和完整参数，并可刷新 clangd 连接
- 自研编辑器：Tina Editor（Compose + Canvas），支持多标签、增量高亮、会话管理
- Tree-sitter 高亮：支持 C/C++/CMake 及扩展语言
- 终端与 Linux 环境：可选 Ubuntu 24.04 rootfs + PRoot 终端
- Git 集成：状态、提交、分支、拉取、推送、冲突处理、SSH / HTTPS 凭据
- 文件预览：Markdown、图片、Hex、Diff、大文件文本，JSON 等文本类文件可走文本预览
- 集成式 AI 助手：聊天、模型、渠道和 MCP 由 TinaIDE 的 `ai/` 模块提供（GPL / AGPL 分发要求见 [许可证](#许可证)）
- 插件系统：主题、代码片段、LSP / 菜单扩展
- X11 图形桌面（开发中）：集成 termux-x11 的 Android 原生 X server，在 `:x11` 独立进程运行 Ubuntu 桌面。**尚未在真机验证 XFCE 桌面**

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
Linux distro manifest 使用独立协议，并按“新鲜缓存 → Registry 多端点 → 过期缓存 →
内置 asset”回落。Android 主仓库只保留客户端、内置兜底资产和文档口径。

## 界面预览

<table>
  <tr>
    <td align="center"><img src="./image/projects.jpg" alt="项目页" width="220"><br>项目页</td>
    <td align="center"><img src="./image/marketplace.jpg" alt="市场" width="220"><br>市场</td>
    <td align="center"><img src="./image/tutorials.jpg" alt="教程" width="220"><br>教程</td>
  </tr>
  <tr>
    <td align="center"><img src="./image/profile.jpg" alt="我的" width="220"><br>我的</td>
    <td align="center"><img src="./image/code-editor.jpg" alt="代码编辑器" width="220"><br>代码编辑器</td>
    <td align="center">更多界面持续更新</td>
  </tr>
</table>

## 快速开始

### 1. 开发环境

- Android Studio 最新稳定版
- JDK 17+
- Git
- PowerShell 7+（推荐）
- Docker Desktop（可选，仅维护者重建运行资产时需要）

### 2. 构建 APK

推荐使用仓库脚本：

```powershell
# 默认构建 arm64 Debug 并安装
pwsh ./tools/build-apk.ps1 -Install

# 模拟器构建（x86_64）
pwsh ./tools/build-apk.ps1 -Abi x86 -Install

# Release 构建
pwsh ./tools/build-apk.ps1 -Variant release

# 所有 ABI 的 Release
pwsh ./tools/build-apk.ps1 -Variant release -AllAbi
```

高级用法可直接调用 Gradle：

```bash
./gradlew :app:assembleArm64Debug
./gradlew :app:installArm64Debug
./gradlew -Ptina.devAbi=x86_64 :app:assembleX86_64Debug
./gradlew -Ptina.devAbi=x86_64 :app:installX86_64Debug
./gradlew :app:assembleDebugAllAbi
./gradlew :app:assembleReleaseAllAbi
```

### 3. 首次启动

首次启动时，应用会校验并安装默认运行资产：

1. `Android sysroot`
2. `native tina-toolchain`

完成后即可创建项目并编译 / 运行。

如需 Linux 终端环境，再从设置或工作区入口安装：

1. `Linux distro rootfs`
2. `PRoot guest toolchain`

详细说明见 [docs/快速开始.md](docs/快速开始.md)。

### 4. 在 CMake 项目中使用 vcpkg

新建 CMake 项目时可勾选 **使用内置 vcpkg**，已有项目也可从 **市场 → vcpkg** 添加依赖时自动启用。工具与安装目录由应用管理，市场按 Android 架构筛选库；依赖需在 CMake 中声明链接并在手机上编译。

完整 `fmt` 示例见 [使用教程](feature/help/src/main/assets/help/vcpkg-guide.md)，应用内的 **教程** 和 vcpkg 市场也可直接打开。

### 5. 按实践路线学习

应用内 **教程** 提供[完整学习路线](feature/help/src/main/assets/help/getting-started.md)：IDE 操作、C++ 基础与多文件、标准库与 RAII、CMake、vcpkg、SDL3 图形、AI 协作模拟练习。课程使用 Android 原生工具链，中英文正文离线提供；帮助页保留参数速查和排错。AI 练习使用静态模拟数据，真实服务由用户在 TinaIDE AI 中配置自己的模型提供商和 API Key。

## 当前运行时模型

### 默认开发链路

用于基础编译、运行、LSP：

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

只有在维护运行资产时才需要：

```powershell
# 重建 proot 运行时 / sysroot
pwsh ./docker/proot-build/build-proot.ps1 -CopyToJniLibs -CopyToAssets
pwsh ./docker/proot-build/build-proot.ps1 -BuildSysroot

# 默认从 external/termux-proot 源码直接编译 PRoot
.\gradlew.bat :app:assembleArm64Debug

# 如需临时使用 Docker 预编译产物
.\gradlew.bat :app:assembleArm64Debug '-Ptina.buildProotFromSource=false'

# 同步 tina-toolchain / sysroot 资产到 app/src/<abi>/assets
pwsh ./tools/sync-tina-toolchain-assets.ps1 -Abi arm64

# 刷新自研 Linux 发行版 manifest（可选，维护发行版元数据时使用）
pwsh ./tools/linux-distro/generate-linux-distro-manifest.ps1
```

当前 `tina-toolchain` 资产由 `app/src/<abi>/assets/tina-toolchain/current.properties` 描述，构建时会执行 `verifyTinaToolchainAssets` 校验。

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

- Android Studio 最新稳定版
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

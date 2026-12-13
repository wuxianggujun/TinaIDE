# PRoot 与自研 Linux 发行版运行时设计说明

> 更新日期：2026-12-09

本文替代旧 PRoot 阶段性分析稿，只记录当前仍有效的运行时边界。
历史 rootfs 下载器、历史镜像源设置、历史发行版管理器和编译包装均不再作为当前入口。

## 当前定位

- PRoot 提供可选 Linux shell、guest 命令执行、插件/调试扩展，以及 X11 桌面会话的 guest 侧宿主命令行。
- Linux 环境是插件门控能力：由 `PluginCapabilities.LINUX_ENVIRONMENT` 控制。插件关闭时设置页不暴露 `proot` 运行模式。
- 默认编译与运行链路走 Android sysroot 与 native tina-toolchain，不依赖 PRoot。
- Linux rootfs 安装统一走 :core:linux-distro 的官方 manifest 与 `SelfHostedLinuxDistroRuntime`。
- 内置 manifest（`core/linux-distro/src/main/assets/linux-distro/manifest.json`）当前只收录 Ubuntu 24.04 base（APT）；`RootfsPackageManager` 侧同时支持 APK / APT / DNF，具体取决于已安装 rootfs。
- 设置页和工作区安装页只暴露自研 Linux 发行版管理器，不再提供旧镜像源或旧 rootfs 导入入口。

## 模块边界

- :core:linux-distro：维护 manifest schema、官方 rootfs 元数据、下载、校验、解包和安装状态机。
- :core:proot：负责 profile 注册、PRoot 启动、guest 命令执行、rootfs 健康检查、安装进度桥接；并通过 `PRootDesktopHostProcessPlanner` 把 guest 桌面命令包成 host 命令行。
- :core:linux-desktop：承载 X11 桌面链路（`X11ServerService`、`X11ServerLauncher`、`UbuntuDesktopProvisioner`、`LinuxDesktopSessionSupervisor` 等）。X server 与桌面渲染 UI 都跑在独立 `:x11` 进程，与主进程隔离；依赖方向是 `:core:proot` → `:core:linux-desktop`，反向由 `LinuxDesktopHostProcessPlanner` 接口回调打断。
- :feature:settings：展示发行版安装入口、profile 切换、重命名、删除与状态展示。
- :feature:workspace：在显式安装 Linux 环境时串联 Linux distro runtime、rootfs 与 guest toolchain。

## 安装流程

1. 用户显式请求安装 Linux 环境。
2. RootfsDistroRuntime 从 :core:linux-distro assets 读取可安装发行版。
3. SelfHostedLinuxDistroRuntime 调用 LinuxDistroManager 下载并校验 rootfs。
4. LinuxDistroRootfsProfileMapper 将安装结果写入 RootfsProfileStore。
5. PRootBootstrap 将进度同步给安装页。
6. PRootEnvironment 基于活动 profile 创建 PRootManager。

## 启动与路径

[`PRootManager`](../../core/proot/src/main/java/com/wuxianggujun/tinaide/core/proot/PRootManager.kt) 负责校验工作目录、提供环境变量和选择启动方式；[`init-proot.sh`](../../core/proot/src/main/assets/proot/init-proot.sh) 是唯一构造 bind 参数的地方。脚本由 Android mksh 读取，用参数数组传递路径，不能拼成字符串再拆分。脚本与随包资产有差异时才在同目录原子替换，终端、构建和后台进程不会互相截断脚本。

探测 direct / Android linker 只执行无副作用的 guest 命令。必须由 `/bin/true` 成功返回、shell 在标准输出写出单独的标记行且以 0 退出，才缓存该模式。旧探测缓存不沿用。普通 Ubuntu 命令不需要 Shizuku；系统子进程设置与 Linux 运行时是两个独立功能。

## uProot 是否可以替换 PRoot？

**目前保留 PRoot，不提供切换选项，不给 APK 增加第二份运行时。** [uProot v0.3.3](https://github.com/wahyuzero/uproot/releases/tag/v0.3.3) 是独立的静态 ELF，不能通过给 `libproot.so` 改名或更换 bionic linker 路径接入。它即使能运行也只影响 guest，不改变默认 Android native 构建。

评估使用[随包清单](../../core/linux-distro/src/main/assets/linux-distro/manifest.json)中校验过 SHA-256 的 Ubuntu Base 24.04.4 amd64 的 dash、true、动态加载器与 libc。测试 bind 带空格目录，在 guest 工作目录读取标记文件，并运行 16 次 `/bin/true`；不对用户的 rootfs 执行安装脚本。

| x86_64 模拟器 | 实际观察 | 能得出的结论 |
| --- | --- | --- |
| Android 14 / 4 KiB，ADB shell UID | uProot 返回 0，读到了标记且 16 个子进程成功。普通应用探针因模拟器可用存储不足未能安装。 | 仅说明该配置的 shell UID 能执行这个最小用例，不能代表应用 UID 或 ARM64。 |
| Android 15 / 16 KiB，普通应用 UID | 从 APK 的 nativeLibraryDir 直接启动 uProot；guest shell 退出 127：`libc.so.6: ELF load command address/offset not page-aligned`。 | runner 能启动不等于 Ubuntu 用户态可运行。16 KiB 兼容性取决于 guest ELF 及加载路径，不能只检查 runner 对齐。 |

这两个实验用来探测兼容性，**没有得到可比较的性能数据**；对照是预编译 PRoot 夹具，并非当前源码构建的正式包。上游成绩不能用于承诺 TinaIDE 编译提速。

下一步门槛：同一应用 UID、同一 rootfs 和同一发布配置下，对比源码构建的 PRoot 与候选 runner；覆盖 ARM64 / x86_64、4 / 16 KiB，测试目录绑定、子进程、APT、PTY、取消与 X11。仅在功能通过后比较冷启动、热启动和同一项目的 guest 构建中位耗时。若以后开放实验选项，应先在**当前 profile** 成功执行真实探针；失败保留 PRoot，不重装系统、不自动重放用户命令。

## 已删除边界

- 旧脚本模块与旧运行时类。
- 旧 runtime mode 配置和开发者灰度开关。
- 历史 rootfs 下载器。
- 旧镜像源设置页和旧镜像组件。
- PRoot 内编译工具链 manifest / symlink 兼容包装。

## 当前验证重点

- :core:linux-distro:compileDebugKotlin
- :core:proot:compileDebugKotlin
- :core:linux-desktop:compileDebugKotlin
- :feature:settings:compileDebugKotlin
- :feature:workspace:compileDebugKotlin
- :core:proot:compileDebugUnitTestKotlin
- :core:linux-desktop:testDebugUnitTest
- :feature:settings:compileDebugUnitTestKotlin

## 不再恢复

- 不恢复旧 rootfs 下载链路。
- 不恢复旧镜像源设置页。
- 不恢复旧运行时模式开关。
- 不把 Linux 环境作为默认首次启动必装项。
- 不在 PRoot 内重新承担主编译链职责。

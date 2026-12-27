# PRoot 与自研 Linux 发行版运行时设计说明

> 更新日期：2026-12-26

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

## 手动检查 Ubuntu 编译与调试工具

终端设置中的 **Ubuntu 编译与调试自检** 调用 [GuestToolchainCheck](../../core/proot/src/main/java/com/wuxianggujun/tinaide/core/proot/GuestToolchainCheck.kt)。一次自检固定使用同一个 profile 的 PRootManager。切换配置或关闭对话框会取消正在运行的检查。自检不参与应用启动、安装或默认 native 编译。

1. 检查运行时兼容性与 bootstrap 标记，执行 shell 和子进程探针。失败时停止，避免将 guest 启动故障误报成多个工具缺失。
2. 分别检查 APT、Clang、CMake 和 LLDB 的版本。调试启动与自检共用 LLDB 探针，启动时直接使用检查过的路径。缺失、执行失败、超时和没有预期输出分别报告。
3. 在工作区独立临时目录编译运行固定 C 示例。LLDB 批处理必须依次报告断点暂停、独立的 `(int) argc = 1` 变量行、完整的示例输出行和状态码为 0 的退出行。命令回显和栈帧中的参数摘要不计入变量读取。缺少前置能力时明确标记跳过。
4. 使用相同的 Clang 和示例源码，分别验证 CMake 配置、构建和运行。生成物放在独立的 `cmake-out` 目录，运行结果必须与示例输出匹配。缺少 LLDB 不会阻断 CMake 检查。清理临时目录时不跟随符号链接。

自检共 9 项，最多等待 55 秒，每项完成后更新一次可滚动的报告。直接编译和 CMake 两条路径都会区分构建失败与程序运行失败。超时或出错时保留前面各项的结果。自检不访问 APT 网络源。

### 验证范围

2026-12-26 在 Android 14、x86_64、4 KiB 页的模拟器上，使用[独立测试包](../../tools/debugger/README.md)和带编译工具的 Ubuntu Base 24.04.4 目录验证了以下行为。

- 正式自检入口会拒绝缺少 bootstrap 完成标记的目录。Debug 测试入口在同一目录运行全部九项检查并核对进度顺序，检查后没有残留样例目录，也没有写入安装标记。
- 通过交互式 LLDB 调试含空格路径下的 CMake 程序。程序直接执行返回 42，暂停后修改局部变量，输入一行并发送 EOF，继续执行返回 43。
- 原生和 Ubuntu 用例都检查 259 项数组翻页、末页赋值后的刷新，以及旧页请求失效。Ubuntu 另验证主动取消、命令超时和停止交互会话都会回收 PRoot、shell 和子进程，随后仍可执行新命令。
- 程序因 `SIGABRT` 暂停后继续执行，LLDB 最终返回退出码 6。会话结束后仍能从异常线程的栈中找到 `main` 的完整源码路径。

Android 15、x86_64、16 KiB 页的模拟器验证了原生调试、无 rootfs 的 PRoot shell 与子进程，以及当前 amd64 Ubuntu Base 镜像会因 ELF 段对齐不兼容而被拒绝。该结果只覆盖拒绝路径。

从下载到首次安装的完整流程、ARM64 真机和 X11 桌面仍待验证。

## uProot 是否可以替换 PRoot？

**目前保留 PRoot，不提供切换选项，不给 APK 增加第二份运行时。** 本轮候选为 [uProot v0.3.4](https://github.com/wahyuzero/uproot/releases/tag/v0.3.4)；它是独立的静态 ELF，不能通过给 `libproot.so` 改名或更换 bionic linker 路径接入。它即使能运行也只影响 guest，不改变默认 Android native 构建。

以下为此前 v0.3.3 的观察，不能替代新版本实测。评估使用[随包清单](../../core/linux-distro/src/main/assets/linux-distro/manifest.json)中校验过 SHA-256 的 Ubuntu Base 24.04.4 amd64 的 dash、true、动态加载器与 libc。测试 bind 带空格目录，在 guest 工作目录读取标记文件，并运行 16 次 `/bin/true`；不对用户的 rootfs 执行安装脚本。

| x86_64 模拟器 | 实际观察 | 能得出的结论 |
| --- | --- | --- |
| Android 14 / 4 KiB，ADB shell UID | uProot 返回 0，读到了标记且 16 个子进程成功。普通应用探针因模拟器可用存储不足未能安装。 | 仅说明该配置的 shell UID 能执行这个最小用例，不能代表应用 UID 或 ARM64。 |
| Android 15 / 16 KiB，普通应用 UID | 从 APK 的 nativeLibraryDir 直接启动 uProot；guest shell 退出 127：`libc.so.6: ELF load command address/offset not page-aligned`。 | runner 能启动不等于 Ubuntu 用户态可运行。16 KiB 兼容性取决于 guest ELF 及加载路径，不能只检查 runner 对齐。 |

这两个历史实验用来探测兼容性，**没有得到可比较的性能数据**；当时对照是预编译 PRoot 夹具，并非当前源码构建的正式包。上游成绩不能用于承诺 TinaIDE 编译提速。

### v0.3.4 设备对照（2026-12-20）

候选二进制与上游 Release 的 [`SHA256SUMS`](https://github.com/wahyuzero/uproot/releases/download/v0.3.4/SHA256SUMS) 一致；rootfs 压缩包与随包 manifest 的校验值一致：

| 夹具 | SHA-256 |
| --- | --- |
| uProot v0.3.4 AArch64 | `6b6e0f7c1ca8690294880bef8225eac61c0f4adf4da2f306e81c3c2bc942fd88` |
| uProot v0.3.4 x86_64 | `9d72af2652db44d97e5e32856c86cb177ffe4008d42d0774c3ac8458c145ebe7` |
| Ubuntu Base 24.04.4 arm64 | `04207713ece899c3740823d33690441ad3a7f0ded1101aca744e2b0f37ac7ff2` |
| Ubuntu Base 24.04.4 amd64 | `c1e67ef7b17a6300e136118bd1dc04725009cb376c1aad10abcf8cd453628d58` |

使用独立的应用私有探针目录，没有操作用户已安装的发行版或 profile。同一设备上的两个 runner 共用同一份解包目录。Android `toybox tar` 在应用 UID 下创建 `perl5.38.2` 和 `uncompress` 两个硬链接失败；仅在探针 rootfs 中将这两项补成目标文件的副本，不把有报错的解包直接判为成功。

| 环境 | uProot v0.3.4 | 已安装 TinaIDE 随包 PRoot |
| --- | --- | --- |
| PMS110 真机，Android 17 / API 37，AArch64，实际页大小 4096 | 退出 0，全部基础探针通过 | 退出 0，全部基础探针通过 |
| x86_64 模拟器，Android 15，实际页大小 16384 | runner 可启动，但 guest `/bin/sh` 加载 `libc.so.6` 报 `ELF load command address/offset not page-aligned`，退出 127 | guest `/usr/bin/env` 加载同一 `libc.so.6` 报相同错误，退出 127 |

两组测试均通过 `run-as com.wuxianggujun.tinaide` 发起：**UID 相同，但 SELinux 域是 `runas_app`，且 supplementary groups 也不同，不能标为普通应用进程验证通过。** 尝试用该身份经 `am start` 发起普通 App 终端时，ActivityManager 拒绝了 `com.android.shell` 与调用 UID 不匹配的启动请求；这不是 guest 测试失败，也没有因此修改组件导出或权限配置。

随后尝试补普通应用域证据：androidTest APK 以及改为无界面的独立探针 APK 后，在这台 PMS110 / Android 17 上都停在 `PackageInstallerSession` 的 commit 阶段（`mProgress=0.90000004`、`mSessionApplied=false`、`appPackageName=null`），`adb install` / `pm install` 不返回。`install-abandon` 可以返回成功，但会话仍留在 Active Session，预计需要重启系统清理。这些探针都没有进入应用进程，也没有安装到 TinaIDE 正式包；本轮仍不能给出普通 App 域结论，不改变“保留 PRoot、不开放自动切换”的判断。

基础探针源文件为 [`tools/testing/linux_guest_smoke.sh`](../../tools/testing/linux_guest_smoke.sh)，覆盖：

- 带空格的 bind 目录与 guest 工作目录；文件读取、写入及 host 侧回读。
- 带空格的参数和环境变量。
- `/bin/true`、glibc 版本、guest 页大小与架构。
- 16 个串行子进程、4 个并行子进程。
- guest 内使用 `script` 创建 PTY，检查 stdin/stdout 均为终端。该项**不是** TinaIDE 终端端到端验证。
- 只读执行 `apt-get --version` 与 `dpkg-query`，**没有**执行 APT 更新、安装或升级。

复现时在临时 rootfs 之外准备 `probe/work dir/marker.txt`（内容为单独一行 `TINA_BIND_MARKER`），将探针复制为 `probe/smoke.sh`，再在 Android host shell 中执行下面的候选命令。`SMOKE` 必须指向独立探针目录，不能指向用户的发行版 profile；调用方应设置总超时并检查退出码：

```sh
/system/bin/toybox timeout -k 2 20 "$SMOKE/bin/uproot" \
  -r "$SMOKE/rootfs" \
  -b "$SMOKE/probe:/tina-probe" -b /dev -b /proc \
  -w '/tina-probe/work dir' \
  -e 'TINA_SMOKE_VALUE=environment with spaces' \
  --kill-on-exit -- /bin/sh /tina-probe/smoke.sh 'argument with spaces'
```

只有退出码为 0 且每项都有 `PASS` 才计为基础用例通过；`SKIP guest_pty` 不能计入 PTY 覆盖。日志与下载夹具留在本地 `core/proot/build/uproot-smoke/`，不打包到 APK。

**本轮结论**：AArch64 / 4 KiB 的基础 guest 功能已有正向证据；当前 Ubuntu rootfs 的 x86_64 / 16 KiB 加载失败在两个 runner 上都能复现，直接替换运行时不会自动修复它。没有建立性能优势。普通 App 域、ARM64 / 16 KiB、真实 APT 操作、取消后的子进程回收，以及 X11 仍未完成验证，不开放自动切换或实验开关。

### PRoot 挂起与停止语义（2026-12-20）

代码审查发现三种可能表现为“命令卡住”的生命周期问题：

1. 一次性命令先把 stdin 同步写完、之后才开始排空 stdout/stderr。若 guest 在读取 stdin 前先写满输出 pipe，host writer 与 guest writer 互相等待。
2. `execute()` 用协程超时包住阻塞式 `Process.waitFor()`。阻塞等待不主动检查协程取消，超时后无法保证走到 kill 分支。
3. guest 子进程继承 stdout/stderr 时，PRoot 父进程已经退出但 pipe 仍保持打开，裸 `join()` 会一直等读线程。

现在由 [`PRootProcessRunner`](../../core/proot/src/main/java/com/wuxianggujun/tinaide/core/proot/PRootProcessRunner.kt) 统一负责启动、双流并行排空、stdin 并行写入、有限 drain、超时和协程取消。超时/取消先给 PRoot `SIGTERM` 清理 traced guest tree，再在有界宽限后强制结束；直接进程结束但输出 pipe 未关闭时返回 `timedOut=true`，stderr 标明 `Process output drain timed out`。流式命令保存有限尾部，避免子进程输出量随运行时间无限增长；用户终端仍使用自己的交互式流，不由该一次性命令 runner 接管。

`startInteractive()` 不能被任意超时包裹，因为交互终端本来就需要常驻；关闭时改为先 graceful destroy / `SIGTERM`，最多等待 300 ms，再 force kill 并额外有限等待。`:x11` 中的 `HostInteractiveProcess` 也采用相同顺序，避免停止桌面会话时强杀 PRoot 父进程而跳过 guest 子进程清理。此逻辑为静态实现与单元测试覆盖，**不表示 X11 桌面已在真机验证**。

回归测试位于 `core/proot/.../PRootProcessRunnerTest.kt`，覆盖 stdin 与输出反向填满、命令超时、协程取消、子进程延迟关闭 pipe、流式尾部限长，以及交互停止的 graceful→force 顺序。Linux desktop 模块也有 host process graceful stop 测试。APT / distro 下载及桌面 provisioning 继续使用它们自己的 HTTP/操作超时，不会因此重新执行用户命令。

### 失败命令不自动重放（2026-12-20）

`execute()` 与 `executeWithOutput()` 原先在启动模式缓存失效、`SIGSEGV/139` 或 `ENOSYS` 后递归重试。失败不代表命令没有执行：安装脚本、构建或用户程序可能已经修改了文件，自动重放会重复副作用，流式回调也可能被触发两轮。

现在两个入口共用失败策略处理，**每次调用只启动一次用户命令，返回本次的退出码、输出和超时状态**：

- 疑似启动模式失效时只清除缓存，下次调用再用无副作用的探针重新选择模式。
- 符合兼容性错误特征且没有显式兼容开关、没有传入 `PROOT_NO_SECCOMP` 时，只为同一 manager 的后续调用开启兼容模式。
- 超时、成功或普通业务错误不会自动修改兼容策略。流式输出不插入重试提示，也不会重发进程启动通知。

`PRootManagerTest` 通过注入 host 进程启动函数统计真实执行路径，覆盖普通/流式入口的启动次数、原始失败输出、回调次数、下一次调用的探针与兼容环境、超时及显式配置边界。本轮 `:core:proot:testDebugUnitTest` 共 84 项通过（含 manager 15 项）；这属于 JVM/Robolectric 回归，不代替 Android App 域下的真实 APT、进程回收或 X11 验收。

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

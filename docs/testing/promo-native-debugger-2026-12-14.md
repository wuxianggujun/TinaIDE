# 原生 C++ 调试、手机与平板工作区实录验收

2026-12-14 整理。本次用 [Average 示例](../examples/android-cmake-debug/)验证了构建、运行、断点调试和文件树右侧停靠。用户操作步骤与图片见[实战指南](../guides/Native-Debug-Walkthrough.md)。

## 手机和平板截图（2026-12-15 补测）

分别创建两个 Android SDK 虚拟设备，运行同一份 TinaIDE 0.19.18 Debug，系统镜像为 Android 14（API 34）x86_64，内存页大小 4096 字节。使用系统文件选择器导入两份 ZIP。用 `wm size`、`wm density` 和 `cmd activity get-config` 核对各自的原生显示配置，未覆盖尺寸或密度。以下图片从各自设备的 `adb exec-out screencap -p` 全屏截图转为 JPEG，保留原始像素尺寸。

| SDK 设备配置 | 系统报告 | 对应画面 |
| --- | --- | --- |
| Pixel 7（`pixel_7`） | 1080 × 2400，420 dpi，`sw411dp`，竖屏 | [项目](../../image/phone-projects.jpg) · [抽屉](../../image/phone-drawer.jpg) · [编辑器](../../image/phone-editor.jpg) |
| Pixel Tablet（`pixel_tablet`） | 2560 × 1600，320 dpi，`sw800dp`，`xlarge` | [项目](../../image/projects.jpg) · [左侧停靠](../../image/tablet-editor.jpg) · [外观设置](../../image/sidebar-settings.jpg) · [右侧停靠](../../image/tablet-right.jpg) · [教程](../../image/tutorials.jpg) · [我的](../../image/profile.jpg) |

两台设备上分别核对了两个项目的 `src/main.cpp`，SHA-256 均与 ZIP 中对应文件一致。

Pixel 7 上从[项目菜单](../../image/phone-imports.jpg)点[选择压缩包](../../image/phone-archive.jpg)，在[系统文件选择器](../../image/phone-files.jpg)中依次导入两个项目。首次返回项目列表时只看到一个项目，切换到教程再返回后两个都出现了，原因尚未确定。打开修正版可见 LSP 就绪，长按运行可见[调试入口](../../image/phone-debug-menu.jpg)。

Pixel Tablet 上修正版运行输出 `Average: 7.5`，退出码 0。从编辑器菜单进入设置，切换到右侧停靠，调试先停在入口，继续至 [main.cpp:5，result = 7.5](../../image/tablet-debugger.jpg)，再继续至[正常退出](../../image/tablet-exit.jpg)。模拟器启动期间出现过系统界面和 Google 服务的 ANR，需与下文的 TinaIDE 焦点超时分开看。

## 首页动图和 ZIP 对照的录制环境（2026-12-14）

- TinaFilm 手机模拟器，API 35，x86_64，16 KB 页，调整为横屏 1920 × 1200，用于宽窗口演示和兼容性复测。平板布局见上方独立 Pixel Tablet 记录。
- [首页的 12 秒动图](../../image/debugger-preview.gif)节选自约 92 秒的模拟器实录，省略了构建等待和部分操作。复现时按[实战指南](../guides/Native-Debug-Walkthrough.md)逐步操作。
- TinaIDE 0.19.18 Debug，应用版本码 19201。使用 Android 原生编译环境、CMake 可执行目标、Debug 配置及内置 LLDB。
- 录制与 ZIP 复测使用手动换入的 16 KB 对齐 Ninja。录制机上的 Make 与旧基础包哈希一致。本次 CMake 构建用的是 Ninja。新版 Make 另在同一应用私有目录独立验证。

## 实际观察

| 操作 | 结果与证据 |
| --- | --- |
| 打开安装日志 | [显示了归档名、校验、解压进度与安装完成记录](../../image/installation-log.jpg) |
| 新建 CMake 项目并选择内置 vcpkg | 生成纯空依赖清单。[内置目录可查看](../../image/marketplace.jpg)，项目没有第三方库依赖 |
| 使用整数除法构建并运行 | [构建成功](../../image/build-log.jpg)，[输出 Average: 7.0，退出码 0](../../image/run-before.jpg) |
| 在返回语句加断点并继续 | 命中 `main.cpp:5`。[参数为 7、8](../../image/debugger.jpg)，[result 为 7](../../image/result-before.jpg) |
| 展开调用栈并单步执行 | [栈中可见 average 与 main](../../image/call-stack.jpg)，单步返回调用方 |
| 将除数改为 `2.0` 并重跑 | [输出 Average: 7.5，退出码 0](../../image/run-output.jpg) |
| 从外观设置选择右侧并重新打开项目 | [文件树靠右，运行与调试入口相邻](../../image/sidebar-right.jpg)。再次运行并调试到相同位置，[result 为 7.5](../../image/debugger-right.jpg) |
| 调试结束 | [控制台保留退出状态 0](../../image/debug-console.jpg) |

## ZIP 导入复测

两份 ZIP 都已在 Windows 上通过 CMake / MSVC Debug 构建。模拟器实录走新建项目流程，随后另从[本地导入](../../image/zip-source.jpg)，在[系统文件选择器](../../image/zip-documents.jpg)依次选中两个 ZIP，导入私有目录。[两个项目与原项目并存](../../image/zip-list.jpg)。设备下载目录的 ZIP、导入后的 `src/main.cpp` 均逐份与仓库对应数据核对过 SHA-256。

| 导入项目 | Debug 运行，退出码均为 0 | LLDB 暂停在 `main.cpp:5` |
| --- | --- | --- |
| [Average-start](../examples/Average-start.zip) | ![Average: 7.0](../../image/zip-start-output.jpg) | [result = 7](../../image/zip-start-result.jpg) |
| [Average-fixed](../examples/Average-fixed.zip) | ![Average: 7.5](../../image/zip-fixed-output.jpg) | [result = 7.5](../../image/zip-fixed-result.jpg) |

修正版继续执行后，调试控制台记录进程退出状态 0。页大小为 16384 字节。在应用私有目录通过系统 linker 分别启动两个版本的 Ninja、Make，逐个校验输入哈希。旧版均报 `empty/missing DT_HASH/DT_GNU_HASH`，重编版分别返回 `1.11.1` 与 `GNU Make 4.4.1`。重编 Make 还执行了带 shell 命令的最小 Makefile。

## 首页慢启动与 ANR

设备事件时间使用 UTC。2026-12-14 08:29:45，系统记录首页用时 44.750 秒。08:32:04 记录了 `wm_relaunch_resume_activity`。08:34:11，首页等待焦点事件 5014 ms 触发 ANR。此时进程已存活 323.656 秒。两次抓取都显示主线程处于 `futex_wait_queue`，debuggerd 超时，未获得应用主线程调用栈。现有记录无法确定等待的锁，也无法把这次 ANR 直接归因于冷启动或导入。

在同一模拟器保留项目与已安装工具链，连续用 `am start -S -W -n com.wuxianggujun.tinaide/.ui.MainPortalActivity` 启动三次。系统 `wm_activity_launch_time` 分别为 14.714、13.757、5.295 秒。第二次命令在 11.084 秒返回 timeout，随后系统记录了首帧。三次进程号各不相同，首页均获得焦点。再从横屏切换为竖屏并切回，确认同一进程内两次重建并恢复焦点。上述复测未新增 `am_anr` 或 `am_crash`，完成后关闭了专用模拟器。

慢启动仍可观察到。若再次发生焦点超时，应在重建前开始系统跟踪，按同一 PID 关联主线程调度、锁等待、首帧与焦点事件。当前数据只覆盖已初始化的 Debug 环境，未确认 ANR 根因或正式包启动性能。

## 验证范围

- 本记录仅覆盖上述开发环境。ARM64 真机、正式 Release、不同厂商进程限制及其他内存页配置需独立验证。随包 LLDB 的独立测试见 [12 月 12 日记录](native-debugger-2026-12-12.md)。
- 未做断网抓包或全量 ports 安装。普通包市场和插件市场的在线加载曾失败，不能用本次 vcpkg 目录画面证明在线服务可用。
- 本次实录没有覆盖可选 Ubuntu、X11 桌面、AI 真实模型调用、条件断点和观察表达式。其他功能的验证范围以[测试索引](README.md)中的对应记录为准。

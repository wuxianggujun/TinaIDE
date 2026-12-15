# 原生调试验收记录（2026-12-12）

本次验证对应独立 Android LLDB 21.1.8，最终 native 适配源码提交为 `40f96e8822965cfc8f01a5da08bbfb214a0d1e28`，随包资产与离线 vcpkg 修复提交为 `22b1040ba03fb897fd051e1d75d81b3ab2c7a0d4`。已在 PMS110 真机原位覆盖安装 `0.19.15` / `19172` 的 ARM64 Debug 包，证书与原来的正式签名一致；没有卸载主包或清除用户数据。

## 真机安装与后台调试

真机环境为 API 37、arm64-v8a、4 KB 页。系统记录的更新时间为北京时间 `2026-12-12 21:16:48`，安装后麦克风仍为未授权。已交付 APK 大小为 387,952,782 字节，SHA-256 为 `c908ad9076a47d1f50116f9bad7336fa62641af048ab3ef3a2d2dde064751faa`；再次读取设备实际安装的 `base.apk` 哈希，与本地交付包完全一致。这是正常主应用 `com.wuxianggujun.tinaide` 的最新开发版，尚未执行 Release / R8 运行验收。

## 原生运行验证

通过 `tools/debugger/device_smoke.py` 在真机 App UID 内运行最终 Android LLDB，使用 NDK 29.0.14206865 编译的 `-g -O0` Android PIE 示例。C 和 C++ 各完成以下 13 项；两组均加载已安装主包的 TinaExec preload，并输出带空格的完整源码路径。

| 验证内容 | C | C++ |
| --- | --- | --- |
| main 断点、源码行断点 | 通过 | 通过 |
| 局部变量、调用栈 | 通过 | 通过 |
| next、step、finish | 通过 | 通过 |
| 表达式求值 | 通过 | 通过 |
| 带空格参数、环境变量、中文及 emoji | 通过 | 通过 |
| SIGINT 暂停、停止、重新启动、退出 | 通过 | 通过 |

C++ 示例包含用户类型和重载运算符，静态链接 C++ 运行库。原始结果来自本地 `build/debugger/native-debugger-smoke-*/result.json`，去除设备临时路径后的记录见 [runtime-results.json](evidence/native-debugger-2026-12-12/runtime-results.json)。该文件还保留了此前 Android 15 / API 35 / x86_64 / 16 KB 模拟器的两组记录，并单独标注其当时的资产哈希。上述检查直接运行 Android 客户端，不经过桌面 LLDB 远程代理。

## zygote / seccomp 回归

`run-as` 进程与 App UID 相同，但不保证继承 App 的 seccomp。此前脚本通过后，真实 App 会话仍报告 `Could not sync with inferior process`。logcat 证实 `lldb-server` 的 Android 子进程执行 `setgid(getgid())`，被 zygote 继承的 seccomp 以 SIGSYS 终止；x86_64 记录的系统调用号为 106。

最终修复在 Android real/effective GID 相同时直接继承凭据；若不同则明确以 EPERM 失败，其他平台保留原逻辑。适配脚本加入回归检查并重新构建两个 ABI。

Android 15 / API 35 / x86_64 / 16 KB 模拟器上的 `NativeDebugSessionSmokeTest` 已通过，使用最终 x86_64 APK 归档、真实 App 进程、默认 native factory 和 `DebugSessionService`，验证首次安装、入口及源码断点、变量、完整源码路径、表达式、单步跳出、暂停、停止、重启、UTF-8 输出和退出码，无 Linux rootfs。运行日志为本地 `build/debugger/seccomp-app-session-and-vcpkg.txt`；同一轮中后续 vcpkg 测试崩溃，不能将 runner 整体计为通过。

## 资产与构建

[最终双 ABI 构建记录](https://github.com/wuxianggujun/TinaIDE/actions/runs/48976727415)已成功，包括动态 PIE、ABI、16 KB ELF 对齐、Clang resource headers 和随包许可检查。

| APK flavor | 归档 SHA-256 | 压缩大小 | 生成来源 |
| --- | --- | --- | --- |
| arm64 | `9deb93b2d9c8139709cc615b57aac7e74dc725afbe843a089d361f3b1d306f12` | 19,531,328 字节 | 上述 CI 的 ARM64 artifact；已在真机运行 |
| x86_64 | `5a910b076ac695ca315621e55e619a78d4c7e14520f74a3327cf09f9a6401175` | 21,820,188 字节 | 同一适配源码的本地构建；已在真实 App 会话中运行 |

两个 flavor 只打包各自 ABI 的归档。首次调试才校验并解压到 App 私有目录，不安装 Linux rootfs。真机安装前已核对 APK 包名、ABI、版本、证书、最终 LLDB 归档和 vcpkg 源归档哈希，并通过 `check_distribution.py --apk`。最终主包本地构建成功，耗时 5 分 31 秒。

## 内置 vcpkg 与权限

vcpkg 预编译 CLI、辅助工具和固定 revision `bdadb1e1a5feceeaf1040dbdd5180dce2ecad61d` 的完整 ports 归档均已随包分发，首次准备只校验、解压，之后复用。公共 ports 归档为 5,495,684 字节，SHA-256 为 `84bf6683e2ff8a7c3c56a55eb14d3c4c2d3a689e65825cf1dff0e6d54f27ab33`。不在手机上重新下载、编译 vcpkg CLI；第三方库源码、Git 版本对象、指定 baseline 和主动更新的 ports 仍可能联网。

`VcpkgCatalogStoreTest` 13 项全部通过，覆盖首次离线安装、复用、损坏内置资产失败时不联网，以及主动更新版本使用对应归档。模拟器上的首次 vcpkg 设备用例发生 native 崩溃，栈包含 ART JIT 中的 `CombinedContext.get` / `ensureActive`；此后模拟器断开，尚不能据此确认其根因，也不能算设备验收通过。独立测试包复现命令见 [调试组件说明](../../tools/debugger/README.md#检查与设备验收)。

ARM64 独立包及测试 APK 已构建成功，但手机的 `OplusPackageInstallInterceptManager` 拦截了独立包的新应用安装，安装会话停在等待确认阶段。为避免继续打断用户小窗口，已撤回本任务的额外安装会话并结束其 ADB 客户端；独立包未安装，主 IDE 的覆盖更新不受影响。补充的 `run-as app_process` 后台探测在执行准备逻辑前被系统终止，也不计为通过。因此本次不声明 ARM64 App instrumentation 或 vcpkg 设备准备验收通过。

录音权限已在宿主声明；麦克风是可选硬件。设置页提供按需授权及系统管理入口，状态在返回页面时刷新；安装与启动时不统一申请，也未通过 ADB 代为授权。中英文资源、维护检查和分发许可检查均已通过。调试模块 25 项、vcpkg 13 项、麦克风权限 2 项定向 JUnit 全部通过；Python 调试适配 7 项、资产恢复 10 项通过。交互弹窗和实际录音仍需单独验收。

## 验证边界

- 输入程序由 NDK 预编译，当前原生测试不代替“App 安装完整工具链 → 编译项目 → 调试”的端到端检查。
- 不代表所有 Android 版本、厂商 SELinux / ptrace 策略或 Release 包均已验证。
- PRoot 只保留为显式选择的 Linux 后端；PRoot 运行中暂停未验证。
- Python LLDB 扩展、交互输入和图形程序调试未纳入本次验收。
- 未直接启动真机 Activity、旋转、修改分辨率或停止其他 App。系统拦截额外安装后撤回该测试安装。App 会话测试只接受独立包名，复现命令要求仅在独立包中禁用崩溃页面，防止测试失败自动抢前台。
- 本轮不调整正式版本号，不创建 Tag，不发布 Release。

# PRoot 设备 smoke 冷启动 ANR 修复

## 结论

`PRootRuntimeSmokeTest.nativeBinaryLaunchesSystemShellAndChildWithoutRootfs` 的失败来自 instrumentation 冷启动被系统按 startup ANR 杀死，并非 `libproot.so` 的 `SIGSEGV` 或 ELF 回归。裸二进制、loader、system shell 与两层子进程链在修复后的设备运行中均通过。

新增 `TinaAndroidJUnitRunner` 后，不依赖宿主 DI 的原生测试可以传入 `-e tina.lightweightApplication true`，跳过 `TinaApplication.onCreate()` 的 Koin、插件、WorkManager、崩溃采集等初始化。普通 instrumentation 测试不传参数时仍执行完整宿主初始化。

## 复现与根因

环境为 Android 15、API 35、x86_64、16 KiB page size 的 `emulator-5584`。最初日志显示测试进程冷启动约 22 秒后才开始执行用例，系统随后以 `failed to complete startup` 终止进程并报告 ANR。PRoot 子进程在测试开始后才出现，crash buffer 与 tombstone 中没有该包的 `SIGSEGV`。

同一最小命令在 `run-as` 域已能输出 `OK_PROOT_ROOT` 与 `OK_PROOT_CHILD`，说明 PRoot 二进制和 guest shell 链正常。问题集中在原生 smoke 被完整宿主启动拖过了 instrumentation startup deadline。

`AndroidJUnitRunner.newApplication()` 早于 `onCreate(arguments)`。因此即使参数传入，替换 Application 的时机也已经过去。runner 改为在参数读取完成后的 `callApplicationOnCreate()` 决策。轻量模式跳过 `TinaApplication.onCreate()`，保留 manifest 中的 Application 类型和 ContentProvider 装配。

## 设备验证

一次性测试包为 `com.wuxianggujun.tinaide.nativedebugtest`，runner 为：

```text
com.wuxianggujun.tinaide.nativedebugtest.test/com.wuxianggujun.tinaide.testing.TinaAndroidJUnitRunner
```

单测命令：

```powershell
adb -s emulator-5584 shell am instrument -w -r `
  -e tina.lightweightApplication true `
  -e class com.wuxianggujun.tinaide.core.proot.PRootRuntimeSmokeTest#nativeBinaryLaunchesSystemShellAndChildWithoutRootfs `
  com.wuxianggujun.tinaide.nativedebugtest.test/com.wuxianggujun.tinaide.testing.TinaAndroidJUnitRunner
```

- 连续 5 次强制结束并重启测试进程，5 次均为 `OK (1 test)`，方法耗时 1.04～1.45 秒，主机侧总耗时 5.8～9.3 秒。
- 5 次运行日志中 startup ANR、`Process crashed`、该包 `Fatal signal` 与 `SIGSEGV` 的数量均为 0。
- 轻量日志仍有 `newApplication TinaApplication`，但没有 `TinaApplication.onCreate`、插件初始化与 PRoot bootstrap。
- 不传轻量参数时仍观察到 `PluginManager.onCreate` 与 `TinaApplication` 初始化，随后用例通过。
- 整类运行时，裸二进制用例真实执行并通过。设备未安装 rootfs，其余 4 个需要 guest 环境的用例按 `assumeTrue` 跳过。

## 质量门禁

- `:core:debug:testDebugUnitTest` 通过，覆盖暂停刷新、变量请求、表达式求值与线程选择的并发回归。
- `:core:debug:ktlintCheck` 通过。
- `:core:proot:testDebugUnitTest` 通过，覆盖 16 KiB 预编译 PRoot 的校验与启动参数。
- `:core:proot:ktlintCheck` 通过。
- `:app:ktlintCheck` 仍被既有 `app/build.gradle.kts:66:55` 格式问题拦截，该位置不属于本轮改动。

## 边界

轻量参数只用于不依赖 Koin、插件与完整宿主状态的设备 smoke。需要全局 Koin 容器的用例，例如 `NativeDebugSessionSmokeTest`，应继续使用默认完整启动。

本轮设备证据覆盖 APK 内无 rootfs PRoot、system shell、两层子进程与 instrumentation 启动稳定性。已安装 rootfs 后的 APT、guest clang/CMake、LLDB 与 X11 桌面仍需要对应环境单独验收。

## 本地 Release 候选

`assembleReleaseAllAbi` 构建了包含暂停刷新竞态修复与 16 KiB PRoot 的本地候选包，未执行 Git 提交、推送、main 合并、Tag 或 GitHub Release。

| ABI | versionCode | APK 字节数 | SHA-256 |
|---|---:|---:|---|
| arm64-v8a | 19252 | 204278537 | `54701E3BECD2BA60992EF132A97E0ADBC5847F8E7DAF99C0EAB184659C48B8F4` |
| x86_64 | 19251 | 204775497 | `7F14A0889A790CDCB1FEEA2DB93065E18CE6212491CC0BBA0AA5FE33811DE215` |

两个 APK 的 `versionName` 均为 `0.19.23`，targetSdk 为 36，已通过 v2 签名、16 KiB zipalign、原生运行时与 ELF 架构检查、分发策略、PRoot ELF `0x4000` PT_LOAD 对齐和 mapping 归档一致性核验。R8 mapping 位于 `app/mappings/0.19.23-nogit-20261225004626/`。

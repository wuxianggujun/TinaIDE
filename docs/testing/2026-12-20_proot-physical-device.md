# PRoot 物理真机验收（2026-12-20）

## 设备与安装

- 设备：`PMS110`，Android 17 / API 37，`arm64-v8a`，实际页大小 4096；序列号 `192.168.2.185:33199`。
- 应用：`com.wuxianggujun.tinaide`，Debug ARM64，`0.19.19 / 19212`。
- 本地包：`app/build/outputs/apk/arm64/debug/TinaIDE-0.19.19-arm64-v8a-debug.apk`，SHA-256 `DDBA59DF1C49C726CE77A7F6DA4F3F35F2E8D2648373754CD5867CF434DF7373`。
- 只使用 `adb -s 192.168.2.185:33199 install -r --no-streaming` 覆盖安装；没有卸载、清数据、启动或操作用户窗口。
- 安装包内 `assets/proot/init-proot.sh` 与源码相同，SHA-256 `03aec9e0350bd9acd99d584cec381095fab2a478ce9bb4c6509097b87a883552`。

## 真机验证

为不触碰用户 profile，使用应用私有目录中已有的独立 Ubuntu 24.04 探针 rootfs，并只绑定临时探针目录。真实应用 UID 为 `10524`，`libproot.so --version` 返回 `proot-android-ndk`，启用 `process_vm` 与 `seccomp_filter`。

| 用例 | 结果 |
| --- | --- |
| APK 内 `libproot.so` 直接运行独立 Ubuntu 探针（普通模式） | 退出 0；绑定目录/空格路径、环境变量与参数、glibc 2.39、16 个串行子进程、4 个并行子进程、PTY、只读 `apt-get --version`/`dpkg-query` 全部 PASS |
| 同上，`PROOT_NO_SECCOMP=1` 兼容模式 | 退出 0，全部 PASS |
| 真实 APK 内 `init-proot.sh` + APK 内 `libproot.so`，含空格的 `/external-projects/work dir` 绑定和工作目录 | 退出 0，全部 PASS |
| 启动 guest 写入标记后执行 `sleep 60`，2 秒超时 | 返回 124；PRoot 收到 `SIGTERM`；guest 标记已写入；没有残留 `libproot`/guest `sleep` 进程 |

## 测试 APK 边界

`app-arm64-debug-androidTest.apk` 可以推送到设备，但 ColorOS/厂商 PackageInstaller 在 `install-commit` 阶段持续等待；`dumpsys package` 显示会话处于 `mSessionReady=true / mProgress=0.9 / appPackageName=null / mSessionApplied=false`，最后已用 `pm install-abandon` 清理本次创建的空会话。因此本轮**没有**把 `PRootRuntimeSmokeTest` 标记为执行通过。

本轮真机证据覆盖 APK 内 PRoot 二进制和启动脚本、真实应用 UID、基础 guest 功能以及超时回收；不覆盖 Android 应用 UI 内的终端/调试交互、真实 APT 安装、X11 桌面或性能对比。`PRootRuntimeSmokeTest` 的 instrumentation 入口仍需在未被厂商安装器拦截的设备上补跑。

# 系统子进程设置入口与编译中断排查

## 新入口的验收边界

入口位于 **设置 → 编译器 → 停止限制子进程**，不依赖 PRoot 或 TinaIDE 自己的开发者选项。按系统支持的命令选择操作，不以开发者选项是否有开关为门槛。

| 条件 | 预期 |
| --- | --- |
| Android 11 及以下 | 不显示此项，不请求权限。 |
| Android 12 / API 31 | 仅调整 `device_config` 的 `activity_manager/max_phantom_processes` 数量上限；不声称关闭监控，不关闭配置同步。 |
| Android 12L / API 32 及以上 | 读写 `settings global settings_enable_monitor_phantom_procs`。写入 `false` 后须读回 `false`；清除后须读回 `null`。没有覆盖值时不能据此推断最终策略。 |
| 未启动 Shizuku 或关闭 Stellar 的 Shizuku 兼容层、拒绝授权、绑定失败 | 不报告成功；提示重试或使用可复制的手动 ADB 命令。打开入口不发起授权或写入，写入前需单独确认。 |
| 开发者选项 Activity 不存在或被设备策略拦截 | 回退到系统设置首页并提示搜索开发者选项；若首页也不可用，则提示手动进入。 |
| 厂商提供开发者选项页，但隐藏了开关 | 不妨碍尝试授权命令；设置页跳转、配置回读和构建是否中断是三个不同的验收点。 |

依据：[Android 12 ActivityManagerConstants](https://github.com/aosp-mirror/platform_frameworks_base/blob/android-12.0.0_r1/services/core/java/com/android/server/am/ActivityManagerConstants.java)、[12L FeatureFlagUtils](https://github.com/aosp-mirror/platform_frameworks_base/blob/android-12.1.0_r1/core/java/android/util/FeatureFlagUtils.java)、[12L PhantomProcessList](https://github.com/aosp-mirror/platform_frameworks_base/blob/android-12.1.0_r1/services/core/java/com/android/server/am/PhantomProcessList.java)、[Android 14 开发者选项控制器](https://github.com/aosp-mirror/platform_packages_apps_settings/blob/android-14.0.0_r1/src/com/android/settings/development/PhantomProcessPreferenceController.java)。全局值优先于开发者选项所写的系统属性，移除覆盖才能把控制权交还给系统。

使用官方 [Shizuku UserService API](https://github.com/RikkaApps/Shizuku-API)；[Stellar](https://github.com/roro2239/Stellar#shizuku-兼容层) 通过其 Shizuku 兼容层提供授权。仅有受签名权限保护的 ShizukuProvider，非 daemon 的特权服务不是导出的 Android Service。它只提供读取、放宽、清除三个设置操作；没有接受任意命令的 IPC、终端或插件入口。

## 本地验证结果

策略测试覆盖版本、参数、幂等、错误和回读不一致；客户端测试模拟管理器的授权、取消及服务绑定；跳转测试验证系统 Activity 回退。模拟授权或回读不等于已在真实管理器或 OEM 手机上验收。

```powershell
.\gradlew.bat :feature:settings:compileDebugKotlin :feature:settings:testDebugUnitTest --tests "*ChildProcess*Test" --tests "*CompilerSettingsSectionSupportTest" --tests "*SettingsScreenSupportTest" --no-daemon --console=plain
py -X utf8 tools/i18n/check_all.py --java-root feature/settings/src/main/java
```

## 下一轮优先处理

| 优先级 | 已有证据 | 建议及验收方法 |
| --- | --- | --- |
| P1：让反馈包能解释最近一次构建 | [OutputManager](../../feature/output/src/main/java/com/wuxianggujun/tinaide/output/OutputManager.kt) 保存有界内存历史；[LogExportUtils](../../core/logging/src/main/java/com/wuxianggujun/tinaide/core/logging/LogExportUtils.kt) 收集 `filesDir/build_logs/*.log`。未在 app、core、feature 的生产 Kotlin 源码找到该目录对应的写入端。其他日志源可能有片段，不等于构建输出一定已导出。 | 优先复用 [BuildProcessRunner](../../core/compile/src/main/java/com/wuxianggujun/tinaide/core/compile/BuildProcessRunner.kt) 的退出码、耗时和超时信息，区分主动取消；通过既有脱敏和大小限制导出最近摘要。分别制造语法错误、取消和超时，从导出的包判断三者，不默认记录源码或完整命令行。 |
| P1：导入大工具链或 sysroot 时界面有阻塞风险 | [CompilerSettingsSection](../../feature/settings/src/main/java/com/wuxianggujun/tinaide/ui/compose/screens/settings/sections/CompilerSettingsSection.kt) 的两个文件选择回调在界面协程里查询 URI 并同步 `copyTo`；临时归档未在 `finally` 中清理。 | 参考同模块 [LogArchiveUpload](../../feature/settings/src/main/java/com/wuxianggujun/tinaide/ui/compose/screens/settings/sections/LogArchiveUpload.kt) 的 IO 和取消处理。用慢速文件提供器验证界面继续响应；模拟读流中断、校验失败和取消，确认没有残留本次导入的临时文件。 |
| P2：Sysroot 状态看起来可操作 | 同一编译器设置页使用带箭头的 `SettingsClickableItem`，但 `onClick` 为空。 | 改用已有的 `SettingsDisplayItem`。检查此行没有点击语义，且上方真正用于切换 NDK Runtime 的入口仍可用。 |

[Issue #23](https://github.com/wuxianggujun/TinaIDE/issues/23) 的 [PRoot 记录](2026-12-08_proot-bootstrap-recovery.md) 和 [Git/Python 记录](2026-12-08_git-python-toolchain-recovery.md) 已区分修复与待复验项。原反馈缺少构建命令、退出码和同时段的系统终止记录；上述分析不能证明此次卡顿或编译中断由 Android 子进程限制造成。

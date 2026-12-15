# 0.19.18 本地 Release 与真机安装记录

本次完成 AI 侧栏改动的 ARM64 签名 Release 构建与 PMS110 真机覆盖安装。用户自行打开应用进行界面实测；本次记录不代表横屏、输入法、对话请求或图片导出已完成真机交互回归。

## 构建与源码范围

构建基于主仓库 `785a70dff4d613b594aba87598ec0b5d1044ff49`，加入本轮 RikkaHub 修改及自动递增的版本号。RikkaHub 对应源码随后提交为 `2a34ff305c1556522a1f2699f062ebeabdcb1c16`，并先于主仓库推送到 fork 的 `codex/fix-embedded-chat-insets` 分支。

本轮修改集中在 RikkaHub 的聊天顶栏、当前会话模型信息、图片导出主题、文案与内嵌资源裁剪，以及对应 UI 测试。未修改终端模块源码；日志中 `feature:terminal` 的 Kotlin/Java 编译及 Termux 终端模拟器、视图的 Java 编译均为 `UP-TO-DATE`。

```powershell
$env:Path = [Environment]::GetEnvironmentVariable('Path', 'Machine') + ';' +
    [Environment]::GetEnvironmentVariable('Path', 'User')
& ./gradlew.bat ':app:assembleArm64Release' `
    --no-daemon --console=plain --max-workers=1 --no-parallel --no-watch-fs
```

若重试同一候选版本，追加 `-Ptina.autoIncrementReleaseVersion=false`，避免再次递增。

北京时间 `2026-12-13 10:21:19` 启动，Gradle 报告 `BUILD SUCCESSFUL in 36m 6s`。3081 个任务中，98 个实际执行、4 个命中构建缓存、2979 个为最新。R8 阶段约 17 分钟，随后完成 `lintVital`、资源优化和签名打包；`lintVital` 无错误或警告，日志另有现有 baseline 条目未命中及 Gradle 弃用提示。

线程采样显示构建当时正在执行 R8，未据此认定死锁。10:52 左右机器可用物理内存约 1 GiB，JVM 累计垃圾回收耗时约 112 秒；这些是单次采样，不能据此判定主要性能瓶颈，也不能保证后续代码改动的 Release 构建会很快。

## 产物与检查

| 项目 | 结果 |
| --- | --- |
| 包名 | `com.wuxianggujun.tinaide` |
| 版本 | `0.19.18` / `19202`，基础 versionCode 为 `1920` |
| ABI | `arm64-v8a` |
| APK | `app/build/outputs/apk/arm64/release/TinaIDE-0.19.18-arm64-v8a-release.apk` |
| 大小 | 202,710,005 字节，约 193.32 MiB |
| SHA-256 | `fb0851f4b083e0a3f57fd55fdcab4a28c4395206624a14c3d4c69868d619543e` |
| 签名证书 SHA-256 | `e1ef5c24ca8349376e6f3ebf0d9b93a7c44c20d7bb9ae2144f053abb649fd45c` |

`apksigner verify --verbose --print-certs` 通过，v2 签名有效且证书与旧版一致。`aapt2 dump badging` 确认版本与 ARM64 ABI，未启用 debuggable。

```powershell
python tools/checks/verify_release_inputs.py `
    --ref 785a70dff4d613b594aba87598ec0b5d1044ff49 `
    --apk app/build/outputs/apk/arm64/release/TinaIDE-0.19.18-arm64-v8a-release.apk `
    --flavor arm64
```

许可分发、原生运行库/ELF 架构及内置 vcpkg 检查全部通过。此处 `--ref` 用于读取本轮未修改的门禁输入，并非表示本轮 UI 源码已经包含在该主仓库提交中。

新 APK 资源表已确认移除 `drawable/afdian`、`drawable/kofi`、`drawable/patreon`、`xml/shortcuts` 和 `xml/remote_config_defaults`。

本轮先前完成 embedded Kotlin 与单测 Kotlin 编译；`ChatTopBarTest` 2 项、`ChatSidebarPreviewTest` 1 项、`ChatNavigationLayoutTest` 5 项通过，无跳过。另有 10 项 embedded 资源检查、宿主 i18n 检查及分发源码检查通过。中文资源和本文使用 UTF-8 无 BOM。

## 真机安装

明确指定 PMS110 无线 ADB 真机执行 `install -r`，返回 `Success`。未安装到同时在线的模拟器。

- 安装前为 `0.19.17 / 19192`，安装后系统显示 `0.19.18 / 19202`。
- 系统更新时间为北京时间 `2026-12-13 10:59:03`。
- 用户 0 的初次安装时间保持为 `2026-11-01 13:10:17`，未卸载应用或清除数据。
- 对设备实际安装的 `base.apk` 执行 `sha256sum`，结果与上表本地 APK 完全一致。
- 录音权限仍为 `granted=false`，未通过 ADB 自动授权。
- 安装后未主动启动 Activity、旋转屏幕或操作用户窗口。

用户验收入口：打开项目后进入 AI 侧栏，重点检查顶栏标题与模型名称、更多菜单中的历史与设置入口、横屏显示，以及键盘弹出后的输入区。

这是开发分支上的本地 Release 候选包，未更新 `main`、创建版本 Tag 或发布 GitHub Release。

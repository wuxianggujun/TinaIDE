# 0.19.17 本地 Release 与真机安装记录

本次完成 ARM64 签名 Release 构建与 PMS110 真机覆盖安装，同时将 Windows 默认 CMake 从 `4.2.3-msvc3` 升级到 `4.5.1`。这是开发分支上的本地候选包，未更新 `main`、创建版本 Tag 或发布 GitHub Release。

## 构建与产物

应用变更提交为 `c6cca4a931af10db205ef351cff2bc2d1d59d4b0`，RikkaHub 子模块为 `2b10459bc639d2cc57a9505ad11cbcd45cca6e8a`。后续 `92adf0fca`、`9b6aeb697`、`e32a6a45b` 修改 Windows 构建、安装脚本及文档；产物检查以 `e32a6a45bf8ec65a6daeac4dc9461d0fd1b75d42` 的已提交输入为准。

构建命令如下；重试保持同一版本号，不再次递增：

```powershell
$env:Path = [Environment]::GetEnvironmentVariable('Path', 'Machine') + ';' +
    [Environment]::GetEnvironmentVariable('Path', 'User')
& ./gradlew.bat ':app:assembleArm64Release' '-Ptina.autoIncrementReleaseVersion=false' `
    --no-daemon --console=plain --max-workers=1 --no-parallel --no-watch-fs
```

本轮构建成功，耗时 51 分 4 秒，包含 R8、资源压缩、签名、工具链资产检查及 `lintVital`。`lintVital` 未报告错误或警告；日志另有 Gradle 弃用提示与现有 baseline 条目未命中的说明。

| 项目 | 结果 |
| --- | --- |
| 包名 | `com.wuxianggujun.tinaide` |
| 版本 | `0.19.17` / `19192`（基础 versionCode `1919`） |
| ABI | `arm64-v8a` |
| APK | `app/build/outputs/apk/arm64/release/TinaIDE-0.19.17-arm64-v8a-release.apk` |
| 大小 | 202,599,346 字节，约 193.21 MiB |
| SHA-256 | `a86bf3efeaa1d0ad650a3ac87a63b38fe509660b2a419679aff033846de1393f` |
| 签名证书 SHA-256 | `e1ef5c24ca8349376e6f3ebf0d9b93a7c44c20d7bb9ae2144f053abb649fd45c` |

`apksigner verify --verbose --print-certs` 通过，证书与此前安装包一致；manifest 未启用 debuggable，录音权限已声明，麦克风硬件为可选。

```powershell
python tools/checks/verify_release_inputs.py `
    --ref e32a6a45bf8ec65a6daeac4dc9461d0fd1b75d42 `
    --apk app/build/outputs/apk/arm64/release/TinaIDE-0.19.17-arm64-v8a-release.apk `
    --flavor arm64
```

上述检查通过，覆盖随包许可资源、ARM64 原生运行库及 ELF 架构、内置 vcpkg CLI 和辅助资产。R8 mapping 已由现有构建逻辑在本地归档。

## 真机安装

目标为 PMS110、Android API 37、`arm64-v8a`。明确指定无线调试真机后执行 `adb -s <真机序列号> install -r <APK>`，返回 `Success`。

- 安装前为 `0.19.16 / 19182`，安装后为 `0.19.17 / 19192`。
- 系统记录的更新时间为北京时间 `2026-12-13 09:03:25`。
- 用户 0 的初次安装时间保持为 `2026-11-01 13:10:17`，未卸载应用或清除数据。
- 重新读取设备实际安装的 `base.apk`，其 SHA-256 与上表本地 APK 一致。
- 录音权限仍为 `granted=false`；本次未通过 ADB 授权。
- 未请求启动 Activity、旋转屏幕或切换窗口；未安装到同时在线的模拟器。

本轮验证覆盖构建、验包和安装，不代表新版交互界面、实际录音或全部调试功能已经在此 Release 上通过真机回归。此前原生调试验收范围见 [2026-12-12 记录](native-debugger-2026-12-12.md)。

## Windows CMake 与脚本

官方 Windows x86_64 压缩包已重新下载，并与 Kitware 发布的校验清单核对：

```text
bfe6eadb245dc8213e0d3feea316b520cb2aae92f5667ffd76059ba6b05c430c  cmake-4.5.1-windows-x86_64.zip
```

完整安装位于 `D:\Programs\CMake-4.5.1`，系统 Machine PATH 优先选择其 `bin` 目录。旧版 `D:\Programs\CMake` 保留给当时正在运行的其他项目构建使用，未终止该构建。通过新终端进程验证 `cmake`、`ctest`、`cpack` 均为 `4.5.1`，并完成独立工程的配置、Ninja 构建、CTest 与 CPack 检查。

`tools/build-apk.ps1` 的定向验证还覆盖：

- PowerShell AST 语法检查、单设备选择、明确指定真机、多设备歧义及指定设备离线。
- ARM64、x86_64、双 ABI 产物选择；同目录旧 APK 不被选中。
- 元数据版本错误、变体错误、包名错误、产物缺失、越界路径和 unsigned 文件均拒绝继续。

脚本覆盖安装默认不启动应用，需要启动时显式传入 `-Launch`；安装重试不再重启全局 ADB server。修改的脚本与文档均检查为 UTF-8 无 BOM，`git diff --check` 通过。

# PRoot 引导修复与证据（2026-12-08）

## 故障证据

输入为 `TinaIDE_logs_20261207_124401-5204811603012482981.zip`，设备信息为 realme RMX3888、Android 15 / API 35、arm64-v8a、TinaIDE 0.19.14。

| 证据 | 观察 | 对应原因 |
| --- | --- | --- |
| `proot_logs/session_2026-12-07_123421.log` | `No system certificates available`、`Certificate verification failed`、`Some index files failed to download` | rootfs 未准备可用 CA bundle，首次 HTTPS 索引更新失败；默认 APT 更新行为仍可返回成功 |
| `proot_logs/session_2026-12-07_123434.log`、`123435.log` | `apt-cache show` 输出被丢弃 | 仅退出码不能证明索引中有有效包记录 |
| `proot_logs/session_2026-12-07_123437.log` | `xz-utils`、`ca-certificates` 没有安装候选 | 索引失败的后续表现，不能据此判断 Ubuntu 不提供这些包 |
| Issue #23 的终端报告 | `Guest workDir not allowed: /storage/emulated/0/Documents/TinaIDE/...` | 公有项目目录缺少与白名单匹配的 guest 映射 |
| Issue #23 的 vcpkg 报告 | 读取 `/data/data/com.termux/files/usr/etc/gitconfig` 被拒绝 | Termux helper Git 的编译时系统配置路径属于其他应用 |

日志包没有有效构建日志，无法据此确认卡顿或编译中断的根因。包内 tombstone 属于 0.18.31 的历史记录，不作为本次 0.19.14 安装故障的证据。Issue #23 的 Git GUI 和 Python 插件反馈也不因此视为已解决。

## 修复数据流

1. 保持默认的 native tina-toolchain + Android sysroot 编译链。以下改动仅处理可选 Ubuntu / PRoot 和原生 vcpkg 的 Git 包装器。
2. 在执行 guest 引导前撤销旧完成标记；缺少或损坏 CA bundle 时，使用 Android 默认 `X509TrustManager` 的信任锚写入 PEM bundle，并设置 guest 包下载进程所需的读取权限，保留现有可解析 bundle。TLS 验证继续启用。
3. APT 索引更新使用 `APT::Update::Error-Mode=any`。包探测除成功退出外还要求精确的 `Package:` 记录。索引失败时保留原始输出并停止，避免继续安装。
4. 基础命令全部验证后原子写入 `/.tinaide/bootstrap-complete`；只有 shell 和完成标记都存在才报告就绪。未完成的 rootfs 可重新进入引导，取消异常继续向上传播。普通重试直接复用发行版、架构和请求 release 匹配的已解包环境；明确重装才重新进入镜像安装器，避免远端摘要变化导致已有包和文件被替换。启动修复使用随包目录，不依赖远端目录刷新。
5. 复用 `ProjectPaths.getPublicProjectsRoot` 和现有 `bind_storage_dir`，将公有项目映射为 `/external-projects`。执行、交互终端和 host launch plan 共用工作目录映射；不把整个 `/storage` 加入路径白名单。
6. vcpkg 的 Git wrapper 导出 `GIT_CONFIG_NOSYSTEM=1`；用户和仓库级配置继续生效。复用现有 runtime wrapper 重写机制，已下载工具无需为此重新下载。

新增 Kotlin、脚本、文档和字符串资源使用 UTF-8；证书 PEM 与完成标记使用 ASCII。证书准备和完成标记写入失败时使用中英文资源提示，原始异常保留在 cause 中供安装日志定位。

行为依据为 [Issue #23](https://github.com/wuxianggujun/TinaIDE/issues/23)、[APT 2.7.14 的严格更新错误模式](https://github.com/Debian/apt/blob/2.7.14/apt-pkg/update.cc) 和 [Git 的系统配置环境变量说明](https://github.com/git/git/blob/v2.47.0/Documentation/git.txt)。PRoot 模块测试启用 Android resources，让安装进度文案使用真实资源验证。

## 回归入口

```powershell
./gradlew :core:proot:testDebugUnitTest :core:security:testDebugUnitTest :core:packages:testDebugUnitTest --no-daemon --console=plain
./gradlew :app:compileArm64DebugKotlin --no-daemon --console=plain
git diff --check
bash -n core/proot/src/main/assets/proot/init-proot.sh
```

自动回归覆盖：CA bundle 可解析、有效 bundle 保留、损坏 bundle 替换；首条 guest 命令前的 CA 准备；完成状态发布时机；失败重试保留文件并复用安装、明确重装调用安装器及取消；证书准备或完成标记写入失败时的国际化提示与原始错误保留；APT 空包记录与索引失败；公有项目工作目录映射、路径前缀伪装与越界；Git 子进程实际接收到的 `GIT_CONFIG_NOSYSTEM`。

## 本地验证结果（2026-12-08）

| 验证 | 结果 |
| --- | --- |
| `:core:proot:testDebugUnitTest` | 60 项通过，0 失败、0 错误、0 跳过 |
| `:core:security:testDebugUnitTest` | 35 项通过，0 失败、0 错误、0 跳过 |
| `:core:packages:testDebugUnitTest` | 172 项通过，0 失败、0 错误、0 跳过 |
| `:app:compileArm64DebugKotlin` | 通过最终源码的 ARM64 Debug 宿主集成编译；包含 RikkaHub embedded 依赖解析与编译任务 |

合计 267 项模块测试通过，数量来自本轮 Gradle JUnit XML 报告。PRoot 回归对测试任务设置 60 秒执行超时；Gradle 配置和编译耗时单独计算。

`git diff --check`、`init-proot.sh` 的 Shell 语法检查和变更文件的 UTF-8 无 BOM 检查均通过；`py -X utf8 tools/i18n/check_all.py --java-root core/proot/src/main/java` 通过中英文资源同步与硬编码文案检查。没有新增第三方依赖、子模块源码修改或 gitlink 变更。

## 设备验收清单

- 新 rootfs：首次安装能通过 HTTPS 索引更新并安装所需基础命令，完成标记在全部验证后出现。
- 既有半成品：保留用户文件，重试后验证基础命令和完成标记；中途取消或断网不能显示为已完成。
- 公有项目：从 `Documents/TinaIDE` 打开项目，进入 PRoot 终端后 `pwd` 应位于 `/external-projects/<项目>`，并能读取原项目源码。
- vcpkg：重新准备已有 runtime 后，Git 版本探测不再访问 Termux 系统配置；仓库和用户配置仍可读取。
- 性能与编译中断：在反馈设备上记录项目、命令、退出码、构建日志及同一时间段的进程或系统终止原因后再归因。

本轮不更新版本号，不创建正式 Tag 或 Release。设备验收结果须另行记录，不能用 JVM/Robolectric 通过或宿主编译通过代替。

# Git 工作区与 Python 工具链修复（2026-12-08）

## 反馈与证据范围

本轮继续处理 [Issue #23](https://github.com/wuxianggujun/TinaIDE/issues/23) 的 Git GUI 与 Python 扩展安装反馈。PRoot 引导、公共项目目录和 vcpkg 的前一批修复见 [引导修复记录](2026-12-08_proot-bootstrap-recovery.md)。

用户提供的 `TinaIDE_logs_20261207_124401-5204811603012482981.zip` 未包含可定位这两条反馈的 JGit、pip 或 pylsp 错误。以下修复依据实际源码和可重复的回归用例；不能据此断言反馈者设备的全部 Git、Python、卡顿或编译中断问题均已解决。

## Git：固定工作区并保留读取错误

原实现将项目下的 `.git` 直接作为目录交给 JGit，既未要求仓库实际存在，也未显式指定工作区。由此存在三个可验证的错误路径：

- `.git` 为 `gitdir:` 文件时不能正确解析分离的元数据目录。
- 复制仓库后 `.git/config` 留有旧 `core.worktree` 时，状态、暂存和提交可能使用原目录。
- 损坏的 index 导致状态读取失败时，服务吞掉异常并返回“不是仓库”，界面丢失错误原因；空 `.git` 也能被旧检测流程误判为仓库。

`GitRepositoryOpener` 显式指定当前项目的工作区，让 JGit 解析该目录中的 `.git`，并要求对象数据库存在。没有向上寻找父仓库，也没有读取 `GIT_DIR`、`GIT_WORK_TREE` 等进程环境覆盖项目路径。

API 行为已对照项目使用的 [JGit 7.1 BaseRepositoryBuilder 源码](https://github.com/eclipse-jgit/jgit/blob/v7.1.0.202411261347-r/org.eclipse.jgit/src/org/eclipse/jgit/lib/BaseRepositoryBuilder.java) 核对：`setupGitDir()` 能从工作区解析 `.git` 文件；显式工作区避免进入 `guessWorkTreeOrFail()` 的旧配置猜测；`setMustExist(true)` 要求对象数据库存在。

使用相同 JGit 依赖执行旧构建器和新构建器的独立对照，结果如下。测试目录在仓库内 `.tmp`，没有操作真实项目：

| 场景 | 旧构建器 | 新构建器 |
| --- | --- | --- |
| `core.worktree` 指向原项目 | 工作区仍为原目录 | 工作区为用户选中的项目 |
| 项目 `.git` 是 `gitdir:` 文件 | 对象数据库不存在 | 能访问实际对象数据库 |
| 项目仅有空 `.git` | 构建器仍返回 Repository | 拒绝打开无对象数据库的目录 |

`GitService.getStatus()` 返回已有的 `GitResult<GitStatus>`：无仓库是成功的空状态；读取失败是错误；协程取消继续传播。`GitViewModel` 直接消费结果并保留上一次成功状态；通用错误经 `GitUiState`、`MainActivityDrawerContentHost`、`DrawerContent` 传给抽屉面板。面板显示错误与重试，首次检查尚未完成时显示加载状态，避免读取失败或未完成检查时提示初始化仓库。

回归使用真实临时 JGit 仓库，覆盖正常非空仓库、空 `.git`、分离 gitdir 文件、缺失或无效元数据时不得发现父仓库、复制仓库后的状态/暂存/提交、损坏 index，以及 ViewModel 错误传播。Compose 用例验证错误显示、重试回调、重试加载期间隐藏初始化，以及成功确认无仓库后才提供初始化按钮。分离 gitdir 用例不是对 Git linked worktree 所有布局的完整验收。

## Python：依赖、验证和启动使用一致的约定

Python 插件声明的系统工具链包含 `python3`、`python3-pip`，但原就绪检查只执行 `python3 --version`。现在复用 `GuestSystemPackageManager.queryInstalledVersions()` 检查当前包管理器对应的所有声明包，再运行版本验证，避免漏装 pip。APT 查询同时核对 `db:Status-Status=installed` 与 `db:Status-Eflag=ok`：只有版本记录、已卸载但保留配置、unpacked、half-configured 或 reinstreq 状态均不能算已安装，避免中断重试时再次跳过依赖。字段约定已对照 [dpkg-query 官方手册源码](https://github.com/guillemj/dpkg/blob/main/man/dpkg-query.pod) 核对。

pip 使用 `--user` 将入口放进 `/root/.local/bin`；原验证没有该 PATH，而启动前的 `sh -lc` 又可能通过登录脚本重置 PATH。本轮抽取插件模块内的小型 `LspGuestEnvironment`，统一安装、验证、探测和启动默认的 `HOME`、`PATH`。探测与启动都使用 `sh -c`；插件自身声明的环境覆盖仍在服务器启动时生效。

索引更新失败后停止系统工具链安装，保留 stdout/stderr。pip 仅在明确报告不认识 `--break-system-packages` 时去掉该选项重试；网络、证书或包错误直接返回。两次尝试都失败时保留两次输出。

没有修改 Registry 插件包、manifest schema、默认 native 编译链或 PRoot 全局 PATH。没有新增依赖或子模块变更。新增可见错误通过现有 `Strings` / `strOr(context)` 读取中英文资源，源码、资源和文档均为 UTF-8 无 BOM。

## 验证命令

```powershell
./gradlew :core:git:testDebugUnitTest :core:plugin:testDebugUnitTest --no-daemon --console=plain
./gradlew :core:proot:testDebugUnitTest --no-daemon --console=plain
./gradlew :app:testArm64DebugUnitTest --tests "com.wuxianggujun.tinaide.ui.GitViewModelCommitHistoryTest" --tests "com.wuxianggujun.tinaide.ui.compose.components.DrawerGitPanelErrorTest" :app:compileArm64DebugKotlin --no-daemon --console=plain
py -X utf8 tools/i18n/check_all.py --java-root core/plugin/src/main/java/com/wuxianggujun/tinaide/plugin/lsp
git diff --check
```

后台测试任务设置 60 秒执行超时；Gradle 配置和编译不计入测试任务执行时限。

## 本地回归结果

| 验证 | 结果 |
| --- | --- |
| `:core:git:testDebugUnitTest` | 52 项通过，0 失败、0 错误、0 跳过 |
| `:core:proot:testDebugUnitTest` | 63 项通过，0 失败、0 错误、0 跳过 |
| `:core:plugin:testDebugUnitTest` | 219 项通过，0 失败、0 错误、0 跳过 |
| App 定向单元测试 | ViewModel 2 项、Compose 错误面板 1 项，共 3 项通过，0 失败、0 错误、0 跳过 |
| `:app:compileArm64DebugKotlin` | 最终源码通过 ARM64 Debug 宿主集成编译；Java 与测试源码也编译通过 |
| JGit 新旧构建器独立对照 | 三个问题路径均确认前后差异 |
| i18n 检查 | 插件 LSP 与抽屉组件目录通过中英文资源同步和硬编码文案检查 |

测试数量来自本轮 JUnit XML 报告，模块与 App 定向测试合计 337 项。安装器用例 20 项、连接器用例 7 项均包含在插件模块数量内。新增 APT 安装状态判断后，重新运行 PRoot、插件、App 定向测试及 ARM64 宿主集成编译，最终验证命令返回 `BUILD SUCCESSFUL`。

首次模块回归暴露了测试声明和 Windows 测试路径问题，修正后重新运行全量插件测试：`runBlocking` 用例显式返回 `Unit`，避免 Truth 的链式断言使 JUnit 方法返回非 void；两项数据库测试生成的 Robolectric SQLite 路径分别为 285、268 个字符，缩短用例名称后通过。数据库测试内容与生产数据库实现没有变化，构建产物仍使用模块下标准 `build/` 目录。

## 设备验收

- 在反馈设备上打开有实际提交的原项目和复制项目，查看修改、暂存并提交一个可撤销的测试文件，确认改动属于当前项目。
- Python 插件安装前后记录 `python3 --version`、`pip3 --version`、`pylsp --version`；安装后打开 Python 文件检查语言服务就绪。分别检查首次安装、已有 Python 但未装 pip、安装中断后重试。
- 断网或索引证书错误时应显示原始原因，不能继续报告就绪。
- 对仍存在的卡顿或编译中断，补充具体项目、执行命令、退出码、构建日志及对应时间段系统终止原因，再继续归因。

本轮不更改版本号或发布正式版。真机未连接时，JVM/Robolectric 和宿主编译结果不能代替反馈设备验收。

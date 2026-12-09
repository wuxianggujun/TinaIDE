# 原生构建输出与进程回收（2026-12-08）

## 范围与复现

继续处理卡顿和编译中断反馈。此前的 [PRoot 引导修复](2026-12-08_proot-bootstrap-recovery.md) 与 [Git/Python 修复](2026-12-08_git-python-toolchain-recovery.md) 已单独记录。

用户日志缺少具体构建命令、退出码和对应系统终止证据，本轮不能据此判定反馈设备发生了 OOM、系统杀进程或其他特定故障。本轮依据源码及可重复用例修复原生构建路径中的输出增长与取消清理问题。

修改前，`BuildProcessRunnerTest` 的 11 项用例中有 3 项失败，分别确认：

- 默认捕获 512 Ki 字符输出时未限制结果大小。
- 设置尾部保留上限并提供输出回调时，仍通过 `readLine` 累积整条长行，回调可收到超过 256 Ki 字符的字符串；原始输出末尾还被补上换行。
- `onTerminate` 抛出异常会打断直接进程的销毁逻辑。

另经源码检查确认：Make 和单文件编译再次把回调输出追加到无上限 `StringBuilder`；普通 CMake/Make/单文件编译未接入 vcpkg 已有的独立进程组清理，取消或超时只销毁直接进程，无法保证编译器、链接器子进程一并停止。

## 修复设计

- 在 `core:compile` 内引入小型 `BoundedBuildOutput` 环形字符缓冲，默认保留最后 256 Ki 个 UTF-16 code unit；追加时不反复移动完整缓冲。尾部切在 emoji 中间时跳过孤立低代理字符。
- `BuildProcessRunner` 使用 UTF-8 分块读取，按原样保存换行和结尾；回调仍按行发送，超过 16 Ki code unit 的行分段发送，避免无换行输出持续扩大单次分配。分段不会拆开代理对，CRLF、CR、LF 和空行均有回归覆盖。
- Make 直接复用 runner 的结果；单文件编译的附加诊断使用同一有界缓冲，移除无限副本。
- 格式化器的 stdout 是替换源码或配置内容，显式选择完整捕获；环形缓冲按实际需求渐进分配，避免为该模式预先申请 `Int.MAX_VALUE` 容量。超过诊断上限的中文/emoji 源码有完整往返测试，不能把诊断尾部作为格式化结果写回文件。
- CMake、Make 和单文件编译统一复用 `NativeBuildProcessGroup`；配置、编译、清理和重试均通过该入口。保留原有 native tina-toolchain、Android sysroot 与环境装配方式。
- 进程组清理回调最多调用一次；回调异常记录后仍销毁直接进程。输出读取/回调失败会终止生产者并向上返回原因，避免子进程等待已无人读取的管道。
- 完成日志常规记录命令类别、退出码、超时、单调时钟耗时、保留字符数及是否截断；取消单独记录。日志不新增命令参数、环境变量值或用户输出内容。

默认结果仅保留尾部，较早诊断可能被移出该副本；已有 OutputManager 与 UI 日志继续接收实时输出，并沿用各自的保留上限。没有增加无限日志文件或绕过既有缓冲规则。

## Android 会话与退出码

[Android 9 的 Toybox setsid 源码](https://android.googlesource.com/platform/external/toybox/+/android-9.0.0_r1/toys/other/setsid.c) 只有 `-t`，没有较新系统的 `-w`。项目最低支持 API 28，因此包装器不能直接增加 `setsid -w`。

包装器先关闭 shell job control，再以后台子进程执行 `setsid`，由父 shell `wait` 并传回其退出码。该子进程不是进程组组长，`setsid` 可直接进入新会话并 exec；会话 shell 将实际组 ID 写入当前命令独有的缓存目录。终止时复用 `Os.kill(-groupId, SIGKILL)`。外层 shell 的 HUP/INT/TERM trap 同时清理子进程和进程组，覆盖直接销毁包装进程、组 ID 文件尚未准备好时的清理路径。命令和路径保持独立 argv，不拼接用户参数到 shell 程序中。

## 自动化验证

```powershell
./gradlew :core:compile:testDebugUnitTest --tests "*BuildProcessRunnerTest" --tests "*BoundedBuildOutputTest" --tests "*NativeMakeBuildStrategyTest" --tests "*NativeCMakeBuildExecutorConfigTest" --tests "*SingleFileStrategyDiagnosticsTest" --tests "*FormatStyleResolverTest" --tests "*FormatterIndentationTest" :core:compile:compileDebugKotlin -I .tmp/proot-validation.init.gradle --no-daemon --console=plain
git diff --check
```

本地 init script 将每个 Test 任务的执行超时设为 60 秒。构建产物仍写在模块自己的 `build/`，未改变版本号、依赖、ABI 或子模块指针。

上述 `.tmp/proot-validation.init.gradle` 内容如下，可在本地按需创建；它没有进入发布配置：

```groovy
allprojects {
    tasks.withType(org.gradle.api.tasks.testing.Test).configureEach {
        timeout = java.time.Duration.ofSeconds(60)
    }
}
```

尝试整个模块的全量测试时超过上述 60 秒执行上限，Gradle 中止该任务，因此不能计为全量通过。最终验证限定到受影响的进程、输出、CMake/Make/单文件策略及格式化回归，保留同一超时限制。

定向测试包括真实子进程的默认上限、尾部保留、超长单行、换行、中文/emoji、stdin 堵塞超时、取消后子进程消失、清理回调异常以及输出回调失败；缓冲用固定随机序列比较不同块边界下的尾部结果。

在 API 34 x86_64 模拟器以 adb shell 执行当前源码中的包装命令，确认等待实际命令结束并传回退出码 37；中文、引号、空格和 shell 特殊字符参数按原样传递。另启动命令与 `sleep` 子进程，先核对两者 PGID，再分别验证组 SIGKILL 和外层 SIGTERM：子进程均停止，包装进程分别返回 137、143。该检查验证 shell/会话语义，没有验证 App UID 下的完整工具链、LD_PRELOAD 或实际项目构建。

最终定向回归从 JUnit XML 核对，共 7 个测试类、74 项，0 失败、0 错误、0 跳过：

| 测试范围 | 项数 | 结果 |
| --- | ---: | --- |
| 进程输出、超时与取消 | 16 | 通过 |
| 有界缓冲与容量增长 | 6 | 通过 |
| CMake 配置与命令 | 33 | 通过 |
| Make | 3 | 通过 |
| 单文件策略诊断 | 4 | 通过 |
| 格式化风格与缩进 | 12 | 通过 |

最终命令返回 `BUILD SUCCESSFUL in 5m 5s`，包含 `:core:compile:compileDebugKotlin` 和测试源码编译。此前超时的全量运行不计入通过数量。UTF-8 无 BOM、文档本地链接、`git diff --check` 与暂存差异检查均通过。

## 设备验证边界

已连接设备为 x86_64 模拟器，反馈真机未连接。本轮不构建或安装 APK，不把 JVM 或 adb shell 结果算作真机工程验收。后续在反馈设备上需检查：

1. 使用原工程执行一次成功构建及一次有明确错误的构建，保存退出摘要与诊断尾部。
2. 持续输出较多日志时观察 App 内存与交互，核验结果缓冲不随输出总量增长。
3. 分别取消 CMake、Make、单文件构建后检查编译器/链接器是否消失，再启动下一次构建，确认无遗留资源竞争。
4. 若仍中断，结合该次退出码、时间及系统进程退出信息归因；退出码 137 本身不能证明 OOM。

源码、测试与文档保持 UTF-8 无 BOM；测试的 Windows 子进程显式使用 UTF-8 输入和输出。本轮没有新增用户可见字符串。

## 后续：输出完成超时与取消线程（2026-12-08）

继续检查 `BuildProcessRunner` 时发现：直接进程已经退出后，若输出线程未在 `readerJoinTimeoutMs` 内结束，旧实现只记录警告，仍按进程退出码返回成功。取消协程只终止进程并关闭流，没有中断正在执行的输出回调。

新增两条使用真实子进程与受控阻塞回调的用例，先在修复前运行：2 项执行、2 项断言失败、无错误或跳过，确认等待输出超时后 `timedOut` 仍为 `false`，以及取消后输出回调仍未结束。该复现验证的是 runner 的完成与线程生命周期，不等同于已复现反馈设备的卡顿或系统杀进程。

修复继续复用现有 runner、有界缓冲和一次性进程组终止回调：

- 成功返回同时要求进程与输出读取完成。输出等待超时返回 `exitCode=-1`、`timedOut=true`；诊断日志保留直接进程退出码和输出等待上限，区分进程退出与输出读取完成。
- 超时后在缓冲锁内设置停止标记，固定结果快照，再中断输出线程并有界等待。后续读取块和回调分发检查停止标记，不再继续累积输出。
- 协程取消时采用同样的输出停止流程，再回收进程并等待输出线程；恢复调用线程的中断状态，保留取消语义。清理时若再次被中断，将其作为原异常的 suppressed exception 保留。
- 清理造成的输出线程中断不覆盖超时结果；其他读取异常仍记录，正常等待完成的路径继续向调用方传播原始回调或读取异常。进程组终止钩子仍最多执行一次。
- `NativeCodeFormatter` 的完整捕获模式保留；runner 不再将输出尚未完成的状态当成成功返回，避免调用方使用这类结果替换源码。

新增用例覆盖等待输出超时的失败状态、阻塞回调被中断、终止钩子调用次数，以及取消任务后的回调结束。既有用例继续覆盖完整中文/emoji 源码、长行、换行、诊断尾部、正常退出、进程超时、回调异常和取消后的子进程状态。

验证命令仍使用本文件前述 7 个测试类与 60 秒 Test 任务上限，并包含 `:core:compile:compileDebugKotlin`。本轮没有新增依赖、用户文案、版本号或子模块改动，文件维持 UTF-8 无 BOM。

本次命令返回 `BUILD SUCCESSFUL in 5m 35s`。从本次 JUnit XML 核对：7 个测试类共 76 项，0 失败、0 错误、0 跳过；其中 `BuildProcessRunnerTest` 为 18 项，两条新增回归均实际执行并通过。模块 Kotlin 与测试源码编译通过。上文 74 项为首次修复的历史记录，本次增加 2 项；未再次运行整个模块的全量测试。

修复前的运行日志和 XML 保留在本地忽略目录 `.tmp/process-output-completion-before.log`、`.tmp/process-output-completion-before.xml`；本次日志与 runner XML 为 `.tmp/process-output-completion-verified.log`、`.tmp/process-output-completion-after.xml`。差异、UTF-8 无 BOM 与新增文档链接检查通过。

边界：中断采用 Java 线程的协作机制；外部回调若主动忽略中断，有界等待结束后会记录警告并返回失败，无法保证这类回调本身已经退出。应用完整构建与反馈设备验收仍按上文设备清单单独执行。

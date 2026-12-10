# 教程控制台检查的进程与输入（2026-12-08）

## 现象与范围

继续检查 [原生构建输出与进程回收](2026-12-08_native-build-output-lifecycle.md) 后，发现 `CompileProjectUseCase.checkConsoleOutput()` 仍直接启动 shell，没有接入其他原生构建入口已有的进程组回收。该方法用于教程的控制台验收；待验收程序可以创建子进程，直接进程结束不能保证子进程停止。

本轮没有重新归因用户日志中的所有卡顿或编译中断。此前日志缺少原工程的实际命令、退出码和系统终止证据，不能凭本轮夹具推断反馈设备发生 OOM。

## 复现与原因

在 API 34 x86_64 模拟器通过 adb shell 运行受控程序：shell 创建一个关闭标准流的后台 `sleep`，记录两个 PID 并等待。只终止直接 shell 后，后台 `sleep` 仍活跃；使用当前 `NativeBuildProcessGroup` 包装并终止其组后，两者均停止。夹具结束时清理所有记录的进程和本轮临时文件。

接入进程组之前，同时检查了输入传递。原包装器使用后台 `setsid`，Android shell 将该异步任务的标准输入重定向到 `/dev/null`。中文和 emoji 的 `read` 探针返回退出码 1、空输出。直接运行同一探针则完整读取输入并返回 0。

最小输入探针如下。在设备 shell 中通过管道执行旧包装方式时返回 1、空输出；保存输入描述符后返回 0 并输出 `stdin-check`。这里省略进程组 PID 文件和终止 trap，只用于隔离异步 shell 的输入行为：

```sh
printf 'stdin-check\n' | /system/bin/sh -c '
  set +m
  /system/bin/toybox setsid /system/bin/sh -c '\''IFS= read -r value; status=$?; printf "%s" "$value"; exit "$status"'\'' &
  wait "$!"
'

printf 'stdin-check\n' | /system/bin/sh -c '
  set +m
  exec 3<&0
  /system/bin/toybox setsid /system/bin/sh -c '\''IFS= read -r value; status=$?; printf "%s" "$value"; exit "$status"'\'' <&3 3<&- &
  child=$!
  exec 3<&-
  wait "$child"
'
```

仅在异步命令上增加 `<&0` 仍返回空输入，因此最终修复先保存原输入描述符，再在子进程中恢复它。该中间方案未作为通过结果。

## 修复设计

- 教程检查复用 `NativeBuildProcessGroup`，将其终止钩子交给 `BuildProcessRunner`，由现有 runner 处理超时、取消和读取失败时的进程回收。
- 每次检查复用 `BuildResourceCleaner` 创建独立缓存目录，在 `finally` 清理；文件操作放在 `Dispatchers.IO`，正常、超时、取消或启动失败均释放临时状态。
- 进程组 shell 在启动后台任务前用 `exec 3<&0` 保存原始输入；子进程通过 `<&3 3<&-` 恢复输入并关闭副本，父 shell 启动后同样关闭描述符 3。保留 Android 9 可用的后台 `setsid` 与 `wait`，继续传回目标退出码。
- 运行命令仍以独立 argv 传入，不向包装器脚本拼接项目命令或路径；本轮保持原来的 5 秒进程上限、32 Ki 字符输出上限及 native 运行环境。
- 继续仅接受准备好的 HOST 终端目标；缺少验收命令或使用 PRoot 的目标在分配资源之前被拒绝。

没有新增依赖、用户可见文案、运行后端或进程管理框架。源码、测试和文档使用 UTF-8 无 BOM；runner 仍按 UTF-8 读写，设备探针同样显式使用 UTF-8。

## 定向验证

```powershell
./gradlew :core:compile:testDebugUnitTest --tests '*CompileProjectUseCaseConsoleCheckTest' --tests '*TerminalRunShellCommandTest' --tests '*LocalizedTerminalExitPromptTest' :core:compile:compileDebugKotlin -I .tmp/proot-validation.init.gradle --no-daemon --console=plain
git diff --check
```

init script 内容与 [原生构建验证记录](2026-12-08_native-build-output-lifecycle.md#自动化验证) 相同：每个 Test 任务上限 60 秒，不改变模块的标准 `build/` 目录。

新增 6 条用例在 runner 边界使用 MockK，核验完整 shell 命令、输入、输出和非零退出码映射，超时与取消时向整个组发送 SIGKILL，正常／超时／取消／启动失败后的临时状态释放，以及无效后端和缺少命令的提前拒绝。这些测试核验调用和资源生命周期；实际异步 shell 的标准输入、退出码和进程行为由独立设备探针验证。

首轮合并 `CompileProjectUseCaseLaunchEnvironmentTest` 的回归任务触及 60 秒上限，不能计为通过；该次模块与测试源码编译完成。随后将新增用例改为普通 JUnit，使用 MockK 隔离 Android 系统调用，限定到上方三个测试类重新验证。首轮日志保留在本地忽略目录 `.tmp/console-check-process-group-validation.log`。

第二轮实际执行 22 项，21 项通过，启动失败用例的对象身份断言失败：协程堆栈恢复复制了 `IOException`，并将原始异常保留为 cause。将该断言改为核对消息和原始 cause 后重新运行，未因此修改业务异常处理。该轮日志和失败 XML 保留在 `.tmp/console-check-focused-validation.log`、`.tmp/console-check-assertion-before.xml`。

最终源码的 API 34 x86_64 shell 探针确认：中文与 emoji 的单行输入完整返回；20,000 行输入通过管道原样回显并正常到达 EOF；目标退出码 37 正确返回。参数中的引号、空格、中文和 shell 特殊字符保持原样。分别发送组 SIGKILL 和外层 SIGTERM 后，命令和嵌套 `sleep` 均停止，包装器分别返回 137、143。这些数字来自受控终止，不构成反馈设备 OOM 的证据。

最终命令返回 `BUILD SUCCESSFUL in 4m 6s`。本次 JUnit XML 核对结果如下，共 22 项，0 失败、0 错误、0 跳过；模块 Kotlin 与测试源码编译通过。

| 测试类 | 实际执行 | 结果 |
| --- | ---: | --- |
| `CompileProjectUseCaseConsoleCheckTest` | 6 | 通过 |
| `TerminalRunShellCommandTest` | 12 | 通过 |
| `LocalizedTerminalExitPromptTest` | 4 | 通过 |

最终日志和新增测试类报告保留在本地忽略目录 `.tmp/console-check-verified-validation.log`、`.tmp/console-check-verified.xml`；输入探针摘要为 `.tmp/console-check-shell-probe.log`。本文件的最小 shell 复现命令也已在模拟器逐条执行，旧方式退出 1、空输出，修复方式退出 0、输出 `stdin-check`。

本轮没有重跑此前已通过的 76 项进程／构建／格式化回归，也没有把首轮超时或第二轮失败计入通过数量；没有运行整个模块的全量测试。

## 设备验收边界

本轮设备检查只连接三个 x86_64 模拟器，反馈真机 realme RMX3888 未连接。adb shell 的独立夹具没有运行在应用 UID 下，不等同于 App 内教程、完整工具链或用户原工程的真机验收。

后续需在实际反馈设备上检查带标准输入的教程验收、主动取消、超时后重试，以及原工程构建中断的命令、时间、退出码和系统进程退出证据。JVM 与 shell 探针通过不能扩展为所有卡顿问题已解决。

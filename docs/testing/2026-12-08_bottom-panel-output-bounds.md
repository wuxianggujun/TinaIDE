# 构建与运行日志面板保留与刷新（2026-12-08）

## 证据与范围

继续处理卡顿和编译中断反馈的日志显示路径。此前的 [原生构建输出与进程回收](2026-12-08_native-build-output-lifecycle.md) 已限制 runner 的结果副本，本轮检查 `OutputManager → BottomPanelViewModel → 日志面板`。

源码确认三个仍需处理的开销：

- 界面只限制 3,000 条记录，没有限制记录文本总量。3,000 条、每条 16 Ki 字符的记录仍代表 49,152,000 个字符；这不是设备实测的堆占用值。
- 恢复历史时，先把 `OutputManager` 的完整缓冲解析为所有条目，再保留最后 3,000 条；级别检测、字符串分配和条目构造发生在裁剪之前。实时刷新也在主线程执行解析。
- 待刷新缓冲先 `append` 整个回调文本、再删除前缀，单次超大输出会扩张 `StringBuilder` 底层容量，后续删除或清空不会缩小该容量。

反馈日志缺少原工程构建退出与系统终止证据，本轮不能据此判定真实设备卡顿或编译中断的全部原因。退出码 137 本身也不能证明 OOM。

在旧实现上执行 4 项保留测试，原有 2 项通过、新增 2 项失败：3,000 条长记录实际保留 49,152,000 字符，单条超大记录保留 1,048,590 字符，分别超过 512 Ki 与 16 Ki 的目标上限。这是可重复的源码行为，不等同于反馈设备的实际内存采样。

## 修复设计

- 复用已有 `OutputManager` 通道、32 ms 批处理、`BuildLogLevel.detect` 与 `BuildLogEntry`。保留逻辑集中在 App 内部的 `BottomPanelLogRetention.kt`，不引入新依赖或公共框架。
- 每个 UI 通道最多保留 3,000 条、合计 512 Ki 个 UTF-16 code unit；单条最多保留末尾 16 Ki 个 code unit。先满足最新内容，必要时裁剪较早条目，保留已有级别与时间戳。
- 历史解析先选择末尾 512 Ki 字符范围，再从后往前选择至多 3,000 条非空记录，最后按正常顺序构造条目。不会为已舍弃的历史逐行创建条目。
- 待刷新文本在追加前限制长度，避免单个巨大回调扩张缓冲；截断起点跳过孤立低代理字符，避免把 emoji 从中间切开。
- 实时解析通过 `Dispatchers.Default` 执行，完成后发布 UI 状态。同一面板一次只处理一个批次，期间到达的新输出进入下一批，避免前后批次乱序。
- BUILD、RUN 各自维护清空代次。后台解析前记录代次，提交前在同一锁内核验；清空后的旧批次不再提交，另一通道和清空后新到达的内容继续处理。
- ViewModel 清理时复用原有生命周期取消与监听器移除，后台解析不再发布到已销毁的面板。

## 验证

```powershell
./gradlew :app:testArm64DebugUnitTest --tests "*BottomPanelLogRetentionTest" --tests "*BottomPanelOutputTest" :app:compileArm64DebugKotlin -I .tmp/proot-validation.init.gradle --no-daemon --console=plain
git diff --check
```

本地 init script 将每个 Test 任务的执行超时设为 60 秒，内容与 [原生构建验证记录](2026-12-08_native-build-output-lifecycle.md#自动化验证) 相同。产物保留在模块自己的 `build/`。

最终命令返回 `BUILD SUCCESSFUL in 10m 47s`，ARM64 宿主 Kotlin 与测试源码编译通过。已核对本次 JUnit XML 的时间戳（`2026-12-08T10:42Z`），两类合计 20 项，0 失败、0 错误、0 跳过：

| 测试类 | 项数 | 结果 |
| --- | ---: | --- |
| `BottomPanelLogRetentionTest` | 13 | 通过 |
| `BottomPanelOutputTest` | 7 | 通过 |

UTF-8 无 BOM、文档引用路径、`git diff --check` 与暂存差异检查通过。本轮没有构建或安装 APK，也没有执行全量 App 测试。

首轮修复后 13 项保留逻辑测试通过；7 项面板测试停在夹具直接调用 `ViewModelStore.put` 的 `NoSuchMethodError`，未执行日志行为断言。夹具改用公开的 `ViewModelProvider` 后重新运行，不把这次失败算作通过或归因到生产日志逻辑。

覆盖跨批次总量、超大单条、历史尾部选择、CR/LF/CRLF、日志等级、中文/emoji、固定随机块边界、追加前容量限制；Robolectric 使用独立的主线程与解析调度器，检查后台发布、解析期间新输出、两个通道的清空隔离和生命周期取消。

## 设备验收

本轮开始时仅连接 API 34 x86_64 与 16K x86_64 模拟器，反馈 realme RMX3888 未连接。本轮结果属于源码、JVM/Robolectric 与 ARM64 宿主编译验证，不能代替反馈设备原工程的验收。

设备上应持续输出、切换面板并重新进入编辑器，检查日志仍可操作、最近输出与计数一致；在输出期间清空单个通道并确认旧批次不重新出现。编译中断仍需结合原工程命令、时间、退出码、系统进程退出信息及取消后的子进程状态定位。

源码、测试及文档使用 UTF-8 无 BOM；本轮不新增用户可见文案、依赖、版本号、ABI 或子模块指针变更。

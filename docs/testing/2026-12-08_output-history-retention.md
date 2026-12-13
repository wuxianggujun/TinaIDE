# 输出历史内存与截断（2026-12-08）

## 证据与范围

接续 [日志面板保留与刷新](2026-12-08_bottom-panel-output-bounds.md)。界面已经按总字符数和记录数量限量，本轮沿 `OutputManager → BottomPanelViewModel` 检查上游历史。

源码核验：

- `OutputManager` 原来为 BUILD、RUN 各保留最多 `10 * 1024 * 1024` 个 UTF-16 code unit。这是字符上限，不是 10 MB 的堆占用测量。
- 原实现先完整 `append`，超限后通过 `substring` 复制待删除前缀、统计换行，再删除和插入省略提示。单次超大回调会先扩大底层数组；`setLength(0)` 清空不会释放该数组。
- 省略提示混在正文里，后续裁剪会把上次提示当成输出行计数，且新的提示仅反映最近一次裁剪。
- 当前生产代码只有 `BottomPanelViewModel` 读取 `getOutput`，用于恢复最近的面板内容；没有通过此接口导出完整日志的使用点。

这些是源码与回归证据，不能据此断言 realme RMX3888 的中断由 OOM 引起。反馈设备尚未连接，也没有本轮的设备内存采样。

## 实现

- 继续使用 `feature:output` 的 `OutputManager` 和 `IOutputManager`；不改变接口、监听器参数或 DI 入口。
- 每通道的历史快照（正文加省略提示）最多 512 Ki 个 UTF-16 code unit。超限后保留约 75% 的最近正文，预留提示与后续追加空间，避免每写一小段就移动整个缓存。
- 先计算旧正文与新回调各需丢弃多少，再追加新文本的尾部。统计换行直接读取原有字符范围，不创建待丢弃前缀的副本。
- 裁剪起点遇到低代理字符时跳过它，避免产生半个 emoji；覆盖同一回调与跨回调的代理对边界。
- 省略提示独立于正文，换行累计使用 `Long`，后续裁剪不把提示算进原始输出。复用现有 `output_truncated_lines` 中英文资源。
- 清空时从通道映射中移除整个历史对象，释放该通道对底层数组及省略状态的引用。另一通道独立保留。
- 实时监听仍收到完整原始文本，历史裁剪不替换监听器事件。

已检索已有缓冲实现：`core:compile` 的 `BoundedBuildOutput` 是编译模块内部的诊断尾部，不应让 `feature:output` 为此依赖编译模块。本轮直接修正原有 `StringBuilder` 的追加顺序，复用原通道锁和监听器，不复制环形缓冲算法、不增加公共模块或依赖。

## 验证

```powershell
./gradlew :feature:output:testDebugUnitTest :feature:output:compileDebugKotlin -I .tmp/proot-validation.init.gradle --no-daemon --console=plain
git diff --check
```

本地 init script 将每个 Test 任务的执行超时设为 60 秒，内容与 [原生构建验证记录](2026-12-08_native-build-output-lifecycle.md#自动化验证) 相同。构建产物仍写模块的 `build/`。

`feature:output` 原先未为单测包含 Android 资源。新用例首次调用省略提示时遇到 `Resources$NotFoundException`，属于测试资源配置问题；已启用 `unitTests.isIncludeAndroidResources`。加载真实 manifest 后，默认采用的 target SDK 36 又超出当前 Robolectric 的支持范围，导致测试类初始化失败、未进入行为断言；模块测试配置固定 `sdk=34`。最终使用真实资源验证提示，不用硬编码字符串代替。这些配置失败不计入日志行为验证结果。

在旧实现上首次运行 7 项新用例，5 项因本轮要求的上限或尾部保留约束失败、1 项因资源配置失败、1 项通过。单次追加实际保留 1,048,590 字符，持续小块追加时快照达到 546,000 字符，均超过 524,288 的目标上限。两个 emoji 用例在旧实现上未按新上限裁剪，失败本身不代表旧缓冲已在该输入下生成孤立代理字符。

最终命令返回 `BUILD SUCCESSFUL in 2m 26s`，包含模块 Kotlin 与测试源码编译。已核对本次 JUnit XML 的时间戳（`2026-12-08T11:03Z`），模块全部 13 项测试通过，0 失败、0 错误、0 跳过：

| 测试类 | 项数 | 结果 |
| --- | ---: | --- |
| `OutputHistoryRetentionTest` | 7 | 通过 |
| `OutputManagerTest` | 2 | 通过 |
| `OutputAccumulationTest` | 2 | 通过 |
| `OutputChannelDefaultsTest` | 2 | 通过 |

新增用例覆盖超大回调、持续追加、提示计入上限、连续省略计数、两种 emoji 边界、清空隔离和完整实时事件。UTF-8 无 BOM、文档本地链接与 `git diff --check` 通过；保留已有源码的 CRLF 换行，新文件使用 LF。

## 设备验收边界

本轮仅连接 x86_64 API 34 与 16K 模拟器，没有构建或安装 APK，也没有执行真机功能验收。反馈设备仍需用原工程记录构建命令、时间、退出码及系统进程退出信息，再结合日志量和内存采样判断卡顿或中断原因。

代码、测试与文档使用 UTF-8 无 BOM；UTF-8 往返断言覆盖中文与 emoji。没有新增用户可见文案、版本号、依赖、ABI 或子模块指针。

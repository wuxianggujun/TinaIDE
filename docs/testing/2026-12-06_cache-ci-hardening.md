# CMake 缓存、内联提示性能与验包／CI 改进

日期：2026-12-06（Asia/Shanghai）。本轮在 dev 开发，不递增版本号，不修改既有正式 Tag 或发布资产。

## CMake 工具升级与构建缓存

- 实际安装目录中的 install-metadata.properties、VERSION 与工具可执行文件状态共同生成工具指纹；不使用 APK 期望版本替代实际安装状态。
- 托管安装的 base/tools SHA-256 内容变化、激活目录切换、常规自定义工具替换都会改变指纹。工具文件使用规范路径、大小和修改时间，避免每次构建重新读取大型二进制；这不是针对保留大小和时间戳的恶意二进制篡改检测。
- BuildFingerprint 在 native CMake 模式记录指纹，旧产物因此失效；CMakeStrategy 强制重新 configure，NativeCMakeBuildExecutor 将同一指纹写入 TINA_CMAKE_TOOL_FINGERPRINT 缓存项。
- 相同安装与配置仍复用缓存。单文件、Make 和 PRoot 路径不会为此查询 native CMake 安装，也不附加旧 CMake 策略兼容参数。

## 连续输入性能契约

编辑器子模块新增 EditorInlayHintTypingPerformanceTest，覆盖 128 行、1,024 条提示、80 次交替输入／退格、32 行缓存视口；分别运行普通密集提示、软换行及 2,048 字符长行场景。

验收标准是未编辑行布局实例和提示集合／布局版本保持稳定、提示文档版本随编辑推进。计时跳过前 16 次预热，输出 p50／p95／最大耗时；不使用依赖机器性能的绝对耗时阈值。这些是 Robolectric/JVM 数据，不是设备帧时间。

在 editor-kit 目录执行：

~~~bash
./gradlew :core:editor-view:testDebugUnitTest --tests '*EditorInlayHintTypingPerformanceTest' --tests '*EditorStateInlayHintsTest' --tests '*EditorInlayHintLayoutTest' --no-daemon --console=plain
~~~

可选环境变量 TINA_EDITOR_BENCHMARK_OUTPUT 指定 JSON 报告目录；默认报告保存在测试 stdout 与标准 Gradle 测试报告中。

## 原始提交验包与 LF 规则

.gitattributes 为逐字节匹配的 aboutlibraries 与 vcpkg 文本资产声明 LF，不修改许可正文或放宽哈希判断。

新入口按指定提交取出既有检查器及其输入；子模块读取该提交固定的 gitlink，LFS 文件必须匹配已提交的 SHA-256 与大小。本地脏文件和 CRLF 不影响普通 Git blob；缺失对象或不匹配的 LFS 资产直接失败。工作区、Tag 和 APK 不会被修改。

~~~bash
py -3 tools/checks/verify_release_inputs.py --ref v0.19.13 --flavor arm64 --apk build/release-0.19.13/assets/TinaIDE-0.19.13-arm64-v8a.apk
py -3 tools/checks/verify_release_inputs.py --ref v0.19.13 --flavor x86_64 --apk build/release-0.19.13/assets/TinaIDE-0.19.13-x86_64.apk
~~~

入口复用指定提交的分发许可、native 库与 vcpkg bundled runtime 检查；签名、APK 版本、Release 状态及 CMake 压缩资产仍由完整发布流程单独核验。

## CI 范围选择

Core Regression Checks 的 static-check job 始终存在。普通 push／PR 只有在完整差异明确属于根文档、docs 下非许可 Markdown 或项目 skill 文档时，才跳过 SDK／工具资产恢复和 Gradle 回归。维护检查、Python 回归和 i18n 检查仍执行。

源码、构建配置、gitlink、应用帮助资产、许可记录、未知路径、空差异、缺失 Git 对象或无效事件数据均执行完整回归。重命名以删除和新增两侧判断。手动任务执行完整回归；workflow_call 的 force_full_regression 默认 true，正式发布继续完整检查。比较只使用本地历史，浅克隆缺失比较对象时保守回退完整回归。

## 验证边界

本轮不执行手机功能测试，不构建或安装新 APK；版本号保持 0.19.13，仅记录 Unreleased 改动。

## 2026-12-06 本地验证结果

- 编辑器独立工程的生产代码与单元测试代码编译通过。以下三类测试共 38 项通过，无失败、错误或跳过：EditorInlayHintTypingPerformanceTest（3）、EditorStateInlayHintsTest（25）、EditorInlayHintLayoutTest（10）。
- 主仓库 core:compile 生产代码与单元测试代码编译通过。以下六类测试共 48 项通过，无失败、错误或跳过：CMakeToolIdentityTest（5）、CMakeConfigurationIdentityTest（2）、FingerprintCalculatorTest（15）、CMakeCompileCommandsIncrementalSmokeTest（2）、CMakeStrategyCompilerCacheTest（4）、BuildPlannerTest（20）。
- tools/checks 的 65 项 Python 回归与 tools/ci 的 5 项分类器回归通过；维护检查和 i18n 检查通过。合计 156 项自动化测试通过。
- v0.19.13 的 ARM64、x86_64 两份既有正式 APK 均通过按原始提交输入运行的分发许可、native 库和 bundled runtime 门禁，sourceCommit 均为 5ec01963d0cd97d185fd01e77729f36029118b61。
- workflow YAML 解析通过，required job 保留、9 个重步骤受范围开关控制，正式发布 reusable workflow 的 force_full_regression 默认 true。

三个输入场景各有 2560/2560 次未编辑行布局实例复用。下表是当前 Windows 宿主的一次运行，记录单次编辑与布局请求的合计耗时，排除前 16 次预热；不作为真机性能承诺或跨机器比较依据。

| 场景 | p50（ms） | p95（ms） | 最大值（ms） |
| --- | ---: | ---: | ---: |
| 密集提示 | 1.245 | 2.969 | 4.378 |
| 密集提示＋软换行 | 0.391 | 3.219 | 4.033 |
| 2048 字符长行＋软换行 | 0.970 | 2.586 | 3.122 |

主仓库回归命令：

~~~bash
./gradlew :core:compile:testDebugUnitTest --tests '*CMakeToolIdentityTest' --tests '*CMakeConfigurationIdentityTest' --tests '*FingerprintCalculatorTest' --tests '*CMakeCompileCommandsIncrementalSmokeTest' --tests '*CMakeStrategyCompilerCacheTest' --tests '*BuildPlannerTest' --no-daemon --console=plain
~~~

早期受限调用曾分别在 60 秒配置阶段、240 秒编译／测试阶段超时；不计入通过记录。保留增量产物后，上述编辑器和主仓库任务分别以 BUILD SUCCESSFUL 完成，并按 JUnit XML 核对测试数与零跳过。

编辑器子模块已先提交并推送至 fix/inlay-hint-edit-flicker，提交为 2be486839f11390e8736cbe56921725b12e16832；主仓库在 dev 更新对应 gitlink，不更新 main 或既有 Tag。

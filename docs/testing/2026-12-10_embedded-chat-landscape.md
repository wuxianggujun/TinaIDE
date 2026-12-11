# 横屏内嵌聊天面板布局回归

本次开发修复基于 `v0.19.15` 同步后的 `dev`，不属于已经公开的 `0.19.15` APK。

## 现象与根因

RikkaHub 的 `ChatPage` 原先通过 `LocalWindowInfo.current.containerSize` 判断大屏：窗口横向且宽度至少 1100dp 时，使用常驻历史抽屉。TinaIDE 的宿主侧栏只有 300dp，RikkaHub 的历史抽屉自身同样为 300dp。横屏大窗口满足大屏条件时，常驻历史记录占满整个嵌入面板，聊天内容剩余宽度为 0dp，历史菜单也因大屏模式被隐藏。

宿主 Activity 的窗口尺寸与嵌入面板尺寸是两个不同的输入。单纯扩大 TinaIDE 侧栏或关闭横屏无法修正这项判断。

## 修改与复用

- 在 RikkaHub 子模块新增 `ChatNavigationLayout`，通过 `BoxWithConstraints` 读取聊天面板自己的约束；继续沿用原来的横向、1100dp 阈值和 Material 3 的常驻／模态抽屉组件。
- `ChatPage` 仅装配一次历史和聊天内容；移除重复的抽屉返回处理，保留进入常驻模式时清理模态抽屉状态的既有行为。
- 模型、渠道、Key、网络请求和聊天数据仍由 RikkaHub 维护；本次没有新增宿主数据层或运行时依赖。
- embedded 模块复用项目既有版本的 JUnit、Robolectric 和 Compose UI Test；测试在内存状态与独立 Activity 上执行，不读取用户配置或调用 AI 服务。
- 核心 CI 增加定向布局回归与失败报告上传；中英文 App 内帮助、`Unreleased` 和测试依赖许可说明同步更新。

## 失败驱动与通过结果

先提取原有尺寸判断而不改变逻辑，运行四个相同的 Compose/Robolectric 场景，结果为 **4 tests / 4 failures / 0 skipped**。其中两个窄面板场景断言 `expected 300dp / actual 0dp`，另两个场景分别暴露历史入口缺失、错误隐藏常驻历史的问题。

改为按面板约束判断后，同一组测试 **4 tests / 0 failures / 0 errors / 0 skipped**，测试执行约 20.5 秒，embedded 生产源码与测试源码编译通过。覆盖：

1. 1600×900dp 横屏窗口内的 300×360dp 面板：聊天区填满面板，中文输入、历史菜单和返回关闭有效。
2. 窗口从竖向变成横向、面板高度缩短：聊天区仍为完整面板宽度，输入草稿保留。
3. 竖向宿主窗口中的 1200×600dp 面板：按面板自身尺寸显示常驻历史，聊天区保留扣除历史后的宽度。
4. 打开模态历史后扩大面板、再缩回：进入常驻布局会清理旧模态状态，缩回后输入与历史入口仍可见。

运行命令：

```powershell
.\gradlew.bat :rikkahub:embedded:testDebugUnitTest --tests "me.rerere.rikkahub.ui.pages.chat.ChatNavigationLayoutTest" -I tools/testing/single-worker-tests.init.gradle --no-daemon --console=plain
```

测试任务使用既有 init script 限制为单 worker、60 秒执行超时；该限制不包含 Kotlin/KAPT 编译时间。失败前后的原始日志和 XML 保留在本地忽略的 `build/test-verification/landscape-chat/` 下。新增文本采用 UTF-8 无 BOM；维护检查、国际化检查、CI 分类器测试、TOML/YAML 解析与 `git diff --check` 通过。

## 验证边界

本次验证真实的 Material 3 抽屉测量和交互；夹具用轻量输入组件隔离 RikkaHub 的数据库、服务和网络。它不代表完整聊天发送、IME 系统动画或所有设备的横屏交互已经验收。

本地仅连接到模拟器，未安装本修复到真机，未执行完整 AI 会话端到端测试。后续设备验收应覆盖：侧栏进入聊天、竖横屏切换、输入法展开／收起、历史列表进入与返回、模型选择，以及已有草稿和会话保持。

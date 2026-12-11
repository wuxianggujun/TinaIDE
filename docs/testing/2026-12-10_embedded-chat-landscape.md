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

首轮回归时本地仅连接到模拟器，未安装本修复到真机，未执行完整 AI 会话端到端测试。后续设备验收应覆盖：侧栏进入聊天、竖横屏切换、输入法展开／收起、历史列表进入与返回、模型选择，以及已有草稿和会话保持。完整页面与后续真机连接情况见下方补充记录。

## 远端回归与完整 APK 验证补充

- [PR #34](https://github.com/wuxianggujun/TinaIDE/pull/34) 的源码候选为 `cc19dda2d6563a590a7b6715bdeb392efd9b385f`，RikkaHub 子模块为 `b7953395e6155334737f27f55ae639389896ae28`，子模块提交已在远端分支可达。
- [Core Regression Checks 48776742734](https://github.com/wuxianggujun/TinaIDE/actions/runs/48776742734) 的第二次运行全部成功，包括核心回归、宿主集成回归和新增的 embedded 聊天布局回归。第一次运行在测试开始前解析不到 `kotlin-dsl 6.6.4`；核对官方插件 marker 与实现 POM 均返回 HTTP 200 后，重跑同一提交通过。此结果不等于依赖服务的偶发解析故障已经修复。
- 通过 `tools/cmake/install_host.py` 校验仓库内 CMake 4.5.1，并仅为当前构建进程补入 PATH 后，完整 `:app:assembleX86_64Debug` 构建成功；未修改系统 PATH、版本号或正式发布产物。

```powershell
py -X utf8 tools/cmake/install_host.py
$env:PATH = "$PWD\build\cmake\host\cmake-4.5.1-windows-x86_64\bin;$env:PATH"
.\gradlew.bat '-Ptina.devAbi=x86_64' :app:assembleX86_64Debug --no-daemon --console=plain
```

本地 APK 位于 `app/build/outputs/apk/x86_64/debug/TinaIDE-0.19.15-x86_64-debug.apk`，SHA-256 为 `864b9920c01b8def2fc85402979809a97c2328a292384ae64931f6d9e3c6341e`。版本字段仍为 `0.19.15 / 19171`，用于本次开发验证，不是公开 Release 中的 APK。构建日志保留在本地忽略目录 `build/test-verification/landscape-chat/assemble-x86_64-debug-cmake451.txt`。

安装到 `emulator-5584`（x86_64）返回 `Success`，冷启动返回 `Status: ok`。依赖初始化完成后，在独立测试项目 `LandscapeChatCheck` 中验证：960×540px、240dpi 横屏下，聊天输入区与历史菜单可见，历史列表可打开，Back 后返回聊天。测试没有配置 AI 凭证或发送网络请求。

## 2026-12-11：横屏刘海与小窗口的宿主安全区

完整页面在 2700×1800px、240dpi 横屏下暴露出第二处问题：聊天内容宽度已恢复，但历史菜单和标题仍被挤出侧栏。宿主 `SwipeableDrawer` 只处理 `systemBars`，没有处理 `displayCutout`；Material 3 顶栏随后在 300dp 内容内部避让整块横向刘海。此时输入区正常、菜单却只剩几像素甚至消失。

修复落在宿主 `SwipeableDrawer`：先用 `systemBars.union(displayCutout)` 建立安全区域，再在其中约束侧栏内容宽度；关闭时裁剪安全区域之外的残留，并将遮罩点击边界计入侧栏的水平安全偏移。复用 Compose 的 inset 消费机制，未清零 IME，也未改 RikkaHub 独立页面的顶栏默认值。本次不修改子模块指针。

新增 `SwipeableDrawerInsetsTest`，向真实 Compose View 分发 `WindowInsetsCompat`，使用 Material 3 顶栏与文本输入夹具。旧代码下三项测试中一项失败，断言安全区起点 `expected 240px / actual 0px`；修复后四项测试与既有三项抽屉状态测试均通过，**7 tests / 0 failures / 0 errors / 0 skipped**。覆盖：

1. 横屏左侧 240dp 刘海时，300dp 内容保持完整宽度，历史按钮处于内容内且可点击。
2. IME 展开／收起保留避让和中文草稿，导航栏与键盘不重复留白。
3. 刘海从左侧变为右侧后重新定位，关闭侧栏后内容完全不可见。
4. 220dp 窄窗口中按安全区域收窄，历史入口与输入框仍可用。

```powershell
.\gradlew.bat :app:testArm64DebugUnitTest --tests "com.wuxianggujun.tinaide.ui.compose.components.SwipeableDrawerInsetsTest" --tests "com.wuxianggujun.tinaide.ui.compose.components.SwipeableDrawerStateTest" -I tools/testing/single-worker-tests.init.gradle --no-daemon --console=plain
```

本地失败／通过日志分别为 `build/test-verification/landscape-chat/host-insets-before.txt`、`host-insets-after.txt`，CI 增加同一组定向回归。单测输入夹具不等同于实际聊天发送或系统 IME 动画验收。

### 完整 APK 与实际页面回归

- 源码修复提交为 `88431a970`，见 [PR #35](https://github.com/wuxianggujun/TinaIDE/pull/35)。完整 x86_64 Debug 构建成功，APK SHA-256 为 `fd920d0ac810033186c95b8650baa5cf840ee3099300faa69fd03e7de5cf6212`，安装到模拟器返回 `Success`。
- 在 2700×1800px、240dpi 横屏下，真实聊天页的 `Messages`、`New Chat`、`Chat Options`、`New Message` 和输入区均可见。历史图标边界恢复为 `[384,66][420,102]`；打开历史后 `Search Chats`、`Chat History` 可见，Back 后恢复聊天页。
- 恢复 960×540px 手机横屏后，同样验证菜单、输入区、历史与 Back 返回。随后执行 `wm size reset` 并恢复 `user_rotation=0`、`accelerometer_rotation=1`。未变更模拟器 density。
- 页面证据保存在忽略目录：`tablet-safe-insets.xml/.png`、`tablet-safe-history.xml`、`tablet-safe-after-back.xml`、`phone-safe-insets.xml`、`phone-safe-history.xml`、`phone-safe-after-back.xml`。未配置 AI 凭证或发送会话请求，实际系统 IME 动画仍未验收。
- 维护检查、i18n 检查、5 项 CI 分类器测试、`git diff --check` 通过；新增源文件和文档使用 UTF-8 无 BOM。
- 源码修复提交 `88431a970` 的 [Core Regression Checks 48807427210](https://github.com/wuxianggujun/TinaIDE/actions/runs/48807427210) 全部通过，耗时约 13 分 15 秒。此后补充的是验收记录，未继续修改生产源码。

### 真机保护与验证边界

真机曾通过无线 ADB 连接，设备为 PMS110、Android 17、ARM64。只读核验确认其他应用正在使用，为保护用户小窗口，未启动主显示屏上的测试 Activity，未修改真机分辨率、density、旋转或现有 TinaIDE 的数据／启用状态。

通过忽略目录中的临时 Gradle init script，将本地测试包的 `applicationId` 单独设为 `com.wuxianggujun.tinaide.landscapetest`，完整 ARM64 Debug 构建成功，版本字段为 `0.19.15 / 19172`，SHA-256 为 `0064a8fe227862d2b3c1a6565ddf86da4c14325bb7c2401b1e1d0cca2d63fd40`。隔离只作用于本地验证包，不修改产品构建配置或正式发布资产。

计划将该包运行在独立虚拟显示屏。安装传输期间无线 ADB 连接断开，随后设备列表及 mDNS 均无真机，安装未获得 `Success`；因此不能确认安装完成，也未执行真机界面测试。重新连接后应先检查该独立包的安装状态，并保持小窗口与主显示屏不变，再完成隔离显示屏验证。

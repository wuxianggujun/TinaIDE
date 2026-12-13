# AI 侧栏首次配置与默认提供商修复

日期：2026-12-13（北京时间）。首次实现位于 `external/rikkahub`；本次已将 AI 源码纳入 TinaIDE 主仓库 `ai/` 普通 Gradle 子项目，当前验证入口改为 `:ai:chat`。下方原子模块命令与结果均为迁移前历史记录，不代表迁移后的当前验证。

## 触发条件与根因

- 内嵌聊天未配置可用提供商时，`ChatInput` 在文本输入行和工具栏之间插入错误提示，导致首次配置引导挤在底部。
- 原默认列表包含 RikkaHub 服务和 Auto 模型。仅从列表删掉该项不能清理旧安装的数据，旧模型引用也需要处理。

## 修复行为

- 空会话需要配置时，配置引导在顶栏下方的可用聊天区域居中，暂不显示输入框。
- 可用高度小于 280dp 时精简装饰和标题；内容支持滚动，配置按钮保留。
- 已有消息时保留消息列表，在底部显示紧凑配置入口。输入状态由原 ViewModel 持有，恢复配置后重新显示输入框。
- 有可用聊天模型而未选择时提供模型选择；缺少可用渠道或选中渠道失效时提供配置入口。
- 新装不预置 RikkaHub 或 Auto 默认选择。读取已保存配置与导入备份时，通过历史固定 ID 清理未配置的旧默认项及其失效引用；后续保存写回清理后的配置。
- 修改过的旧渠道、带凭据的渠道和用户新建渠道保留，不按名字或 URL 批量删除。
- 用户文案同步英文和中文资源，文件使用 UTF-8，无新增依赖和宿主 API Key 存储。

## 验证

### 迁移前历史验证

目标：embedded 模块 Kotlin 编译、相关 JVM 数据回归、Robolectric Compose 布局和交互回归、资源与文档静态检查。

```powershell
.\gradlew.bat :rikkahub:embedded:compileDebugKotlin :rikkahub:embedded:compileDebugUnitTestKotlin --no-daemon --console=plain --max-workers=1 --no-parallel --no-watch-fs
.\gradlew.bat :rikkahub:embedded:testDebugUnitTest --tests "me.rerere.rikkahub.data.datastore.RetiredDefaultProviderTest" --tests "me.rerere.rikkahub.ui.pages.chat.ChatSidebarPreviewTest" --tests "me.rerere.rikkahub.ui.pages.chat.ChatTopBarTest" --tests "me.rerere.rikkahub.ui.pages.chat.ChatNavigationLayoutTest" --no-daemon --console=plain --max-workers=1 --no-parallel --no-watch-fs
```

结果：

- embedded 源码和测试源码 Kotlin 编译通过，用时 14 分 22 秒。
- 首轮 15 项测试通过，零失败、零跳过：供应商数据 5 项、侧栏布局与交互 3 项、顶栏 2 项、导航布局 5 项，用时 4 分 28 秒。
- 补齐预览的主题背景并精简引导文案后，直接相关的 8 项供应商和侧栏测试再次通过，零失败、零跳过，用时 4 分 51 秒。
- `embedded/tests/test_resources.py` 10 项通过；宿主 `tools/i18n/check_all.py` 通过。新增中英文资源均使用 UTF-8、无 BOM。
- 两仓库 `git diff --check` 通过。没有新增第三方依赖或混淆规则。

迁移前截图由生产 Compose 组件在 Robolectric 中绘制，不是真机截图；它位于当时子模块的未跟踪 `build/reports/` 目录，源码迁移后不再随工作树保留，因此不作为当前验收证据。

## 设备范围

本轮不会启动真机 Activity、旋转设备或操作用户小窗口。真机当前安装的 `0.19.18` 是此前构建；本轮源码修复需重新打包安装才会在手机生效。本轮模块验证不等同于新的 Release 或真机验收。

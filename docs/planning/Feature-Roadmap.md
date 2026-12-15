# TinaIDE 功能路线图

> 更新日期：2026-09-09

本文保留原规划及其阶段判断。当前操作步骤见[快速开始](../快速开始.md)和[原生调试实录](../guides/Native-Debug-Walkthrough.md)，各项验证范围见[测试索引](../testing/README.md)。

---

## 📊 项目状态概览（维护友好版）

为了避免“统计表”快速过期，这里用更可维护的方式概括当前状态：

- 已具备稳定闭环：编辑器（多标签 + Tree-sitter + clangd + 按实际可用性展示 Quick Fix）、构建/运行/调试（原生工具链 + 可选 PRoot 模式）、终端、多语言 UI、Git 基础流、插件（主题/片段/菜单扩展/LSP/脚本与 hybrid/项目模板/APK 导出）。
- 开源版已经移除账号登录、第三方登录、激活码/许可证、会员和官方 AI 额度入口；私有后端与管理端不再随公开仓库分发，插件与依赖包索引改由公开 GitHub Registry 承载。
- 近期最值得优先补齐：插件脚本 API / 权限 / 生命周期的继续收敛。
- 编辑器后续增强按移动端收益排序：先补安全执行与高频输入体验，再考虑 Diff View、Git Gutter / Blame、多光标、列选择（Minimap 已完成，默认关闭，见「设置 → 编辑器」）。
- 当前产品范围继续聚焦 C/C++；更多语言与云同步暂不规划，不进入近期实现队列。
- 许可证口径（0.18.29）：项目整体已改用 **GPL-3.0-or-later**，起因是内嵌 GPL-3.0 的 termux-x11。详见 `LICENSE`、`COPYRIGHT.md`、`NOTICE.md`。
- X11 图形桌面（0.18.29）：`:core:linux-desktop` 模块、`:x11` 进程宿主、Koin 装配与设置页入口已落地，但**尚未在真机跑通 XFCE 桌面**。代码路径完整不等于设备可用，不能按"已完成功能"对外描述。

## ✅ 代码扫描 TODO 核对结果

以下旧 TODO 已经通过现有代码或本轮迭代接通。保留本节用于追溯，后续新增 TODO 应继续按“入口未接入 / 交互未完成”的标准单独记录。

- [x] 安装/引导页：帮助页面/联系支持入口已接通（`InstallContentComponents.kt`）
- [x] 底部面板：Goto Line 交互已通过状态栏光标位置、顶部菜单和 Host Command 接入（`BottomPanel.kt`, `DialogState.kt`, `MainActivityHostCommandExecutor.kt`）
- [x] 调试变量：点击变量已弹出详情对话框（`BottomPanel.kt`, `DebugVariableDetailDialog.kt`）
- [x] Git 面板：侧栏 Git Tab 与底部 Git 日志 Tab 均已有切换入口（`DrawerContent.kt`, `BottomPanel.kt`）
- [x] Git：提交详情展示已接入 Git 日志点击回调（`MainActivityGitDialogs.kt`, `GitCommitDetailDialog.kt`）
- [x] Git：提交信息"表情选择"已接入（`DrawerGitPanel.kt`, `GitCommitEmojiPicker.kt`）
- [x] Git：提交信息"历史记录"已接入真实最近提交消息数据（`GitViewModel.kt`, `GitUiState.kt`, `DrawerGitPanel.kt`）

---

## ✅ 已完成功能

### 编辑器核心

| 功能 | 说明 | 主要文件 |
|------|------|----------|
| 多标签编辑器 | Tina Editor + Tree-sitter 高亮 | `EditorContainer.kt`, `DocumentSession.kt` |
| 语法高亮 | C/C++/CMake/Bash/JSON/Make/YAML | `TreeSitterQueryLoader` + `syncTreeSitterQueries` |
| 代码折叠 | 行号区域折叠图标、快捷键支持 | `EditorFoldingManager.kt`（`core:editor-view`） |
| 代码格式化 | clang-format 集成 | `CodeFormatter.kt` |
| 头文件跳转 | include 路径解析和跳转 | `HeaderNavigationTextAction.kt` |
| 全局搜索 | 跨文件搜索、正则表达式 | `ProjectSearchEngine.kt`, `GlobalSearchScreen.kt` |
| LSP 集成 | clangd（native / PRoot / remote）+ CMake/Make 内建语言服务 | `LspEditorManager.kt`, `LspClientSession.kt` |
| 诊断 Quick Fix | 仅在服务器返回未禁用 Quick Fix 时显示“查看修复”，并与通用 Refactor / Source Action 分流 | `DiagnosticsContent.kt`, `LspCodeActionService.kt` |
| **智能补全增强** | 本地关键词/标识符候选、LSP 候选合并、参数提示、符号搜索 | [`DefaultCompletionProvider.kt`](../../core/editor-lsp/src/main/java/com/wuxianggujun/tinaide/core/editorlsp/CompletionProvider.kt), [`TinaCodeEditorPage.kt`](../../app/src/main/java/com/wuxianggujun/tinaide/ui/compose/components/editor/TinaCodeEditorPage.kt), [`ProjectSymbolIndexService.kt`](../../feature/editor/src/main/java/com/wuxianggujun/tinaide/editor/symbol/ProjectSymbolIndexService.kt) |
| **参数提示** | LSP 函数签名、当前参数高亮与多签名切换 | [`LspEditorManager.kt`](../../core/editor-lsp/src/main/java/com/wuxianggujun/tinaide/core/editorlsp/LspEditorManager.kt), [`EditorHoverSignatureController.kt`](../../editor-kit/editor-view/src/main/java/com/wuxianggujun/tinaide/core/editorview/EditorHoverSignatureController.kt), [`EditorSignatureHelpPopup.kt`](../../editor-kit/editor-view/src/main/java/com/wuxianggujun/tinaide/core/editorview/EditorSignatureHelpPopup.kt) |
| **插件主题** | 通过插件自定义编辑器主题（60+ 颜色项） | [`EditorColorScheme.kt`](../../editor-kit/editor-view/src/main/java/com/wuxianggujun/tinaide/core/editorview/EditorColorScheme.kt), [`PluginEditorThemeRegistry.kt`](../../feature/editor/src/main/java/com/wuxianggujun/tinaide/editor/theme/PluginEditorThemeRegistry.kt) |
| **代码片段** | 插件系统实现，支持占位符跳转、同编号同步编辑和 Choice 候选选择 | [`PluginSnippetManager.kt`](../../core/plugin/src/main/java/com/wuxianggujun/tinaide/plugin/PluginSnippetManager.kt), [`SnippetSession.kt`](../../editor-kit/editor-view/src/main/java/com/wuxianggujun/tinaide/core/editorview/SnippetSession.kt) |
| 符号面板 | 底部面板符号 Tab，前缀搜索和跳转 | `SymbolsContent.kt` |

### 构建与调试

| 功能 | 说明 | 主要文件 |
|------|------|----------|
| 原生 / PRoot 编译 | `CompileProjectUseCase` 统一调度 native toolchain 与可选 PRoot 环境 | `CompileProjectUseCase.kt`, `PRootEnvironment.kt` |
| CMake 构建 | 项目检测、配置、构建 | `CMakeBuildExecutor.kt`, `BuildSystemDetector.kt` |
| 运行配置 | 命令行参数、工作目录、终端联动 | `RunConfiguration.kt`, `RunConfigDialog.kt` |
| LLDB 调试 | Android 原生 LLDB、条件断点、单步、变量、观察表达式、调用栈 | [DebugSessionService](../../core/debug/src/main/java/com/wuxianggujun/tinaide/core/debug/DebugSessionService.kt)、[NativeDebuggerFactory](../../core/debug/src/main/java/com/wuxianggujun/tinaide/core/debug/NativeDebuggerFactory.kt) |
| 终端 | 多终端、状态持久化、Bash + Zsh | `TerminalSessionManager.kt`, `ZshInstaller.kt` |
| 日志查看 | 安装、构建和调试控制台共用只读编辑器，支持搜索与复制 | [OutputLogPanel](../../feature/output/src/main/java/com/wuxianggujun/tinaide/ui/compose/components/LogViewer.kt)、[BottomPanel](../../app/src/main/java/com/wuxianggujun/tinaide/ui/compose/components/BottomPanel.kt) |
| 平板布局 | 文件树可在宽窗口左右停靠 | [MainActivityDrawerHost](../../app/src/main/java/com/wuxianggujun/tinaide/ui/compose/screens/main/MainActivityDrawerHost.kt) |
| **代码格式化** | clang-format 集成，支持自定义配置 | [`CodeFormatter.kt`](../../core/compile/src/main/java/com/wuxianggujun/tinaide/core/format/CodeFormatter.kt), [`ClangFormatConfigManager.kt`](../../core/compile/src/main/java/com/wuxianggujun/tinaide/core/format/ClangFormatConfigManager.kt) |
| **PRoot 日志系统** | 会话日志记录、错误诊断、自动重试 | [`PRootSessionLogger.kt`](../../core/proot/src/main/java/com/wuxianggujun/tinaide/core/proot/PRootSessionLogger.kt), [`PRootLogActivity.kt`](../../feature/workspace/src/main/java/com/wuxianggujun/tinaide/ui/workspace/PRootLogActivity.kt) |

### Git 集成

| 功能 | 说明 | 主要文件 |
|------|------|----------|
| 本地操作 | status/diff/commit/log/checkout | `GitService.kt`, `GitViewModel.kt` |
| 文件树状态 | Git 状态标记（修改/新增/删除） | `FileTree.kt`, `FileTreeItem.kt` |
| 远程操作 | push/pull/fetch/clone | `GitService.kt`, `GitSyncDialog.kt` |
| 凭据管理 | HTTPS（Android Keystore 加密） | `AndroidGitCredentialManager.kt` |
| SSH 密钥 | 生成/导入，支持口令私钥 | `SshKeyManager.kt` |
| 冲突解决 | 合并/变基冲突处理 | `GitMergeConflictDialog.kt` |
| 远程仓库管理 | 添加/删除/修改 | `GitRemoteDialog.kt` |
| Git 日志 | 提交历史查看 | `GitLogPanel.kt` |

### 插件系统

| 功能 | 说明 | 主要文件 |
|------|------|----------|
| 插件管理器 | 安装/卸载/启用/禁用 | [`PluginManager.kt`](../../core/plugin/src/main/java/com/wuxianggujun/tinaide/plugin/PluginManager.kt) |
| 主题插件 | JSON 格式主题配置 | [`PluginEditorThemeRegistry.kt`](../../feature/editor/src/main/java/com/wuxianggujun/tinaide/editor/theme/PluginEditorThemeRegistry.kt) |
| 代码片段插件 | JSON 格式片段配置 | [`PluginSnippetManager.kt`](../../core/plugin/src/main/java/com/wuxianggujun/tinaide/plugin/PluginSnippetManager.kt) |
| 文件树菜单扩展 | 右键菜单扩展 | [`PluginMenuResolver.kt`](../../core/plugin/src/main/java/com/wuxianggujun/tinaide/plugin/PluginMenuResolver.kt) |
| 编辑器菜单/工具栏扩展 | Tab 长按菜单、标签栏右侧插件动作菜单、命令面板入口 | [`PluginMenuResolver.kt`](../../core/plugin/src/main/java/com/wuxianggujun/tinaide/plugin/PluginMenuResolver.kt) |
| 插件快捷键 | JSON keybindings 声明，MainActivity 硬件快捷键分发兜底执行 | [`PluginKeyBindingResolver.kt`](../../core/plugin/src/main/java/com/wuxianggujun/tinaide/plugin/PluginKeyBindingResolver.kt) |
| 插件设置页 | manifest `configuration` schema、详情页自动配置 UI、插件隔离持久化 | [`PluginConfigurationSchema.kt`](../../core/plugin/src/main/java/com/wuxianggujun/tinaide/plugin/PluginConfigurationSchema.kt), [`PluginConfigurationStore.kt`](../../core/plugin/src/main/java/com/wuxianggujun/tinaide/plugin/PluginConfigurationStore.kt) |
| 脚本 / Hybrid 插件 | Lua 运行时、权限确认、日志与宿主 API 白名单 | [`ScriptPluginManager.kt`](../../core/plugin/src/main/java/com/wuxianggujun/tinaide/plugin/script/ScriptPluginManager.kt) |
| 内置插件安装 | assets 内置插件自动安装 | `BundledPluginsInstaller.kt` |

### 其他功能

| 功能 | 说明 | 主要文件 |
|------|------|----------|
| 文件查看器 | 大文本/Hex/图片查看；JSON 与 Markdown 默认进入代码编辑器 | `LargeTextViewerScreen.kt`, `HexViewerScreen.kt`, `ImagePreviewScreen.kt` |
| 主题系统 | 亮色/暗色/灰色/跟随系统 | `EditorColorScheme.kt`, `ThemeManager.kt` |
| 国际化 | 中文/英文双语 | `values/strings.xml`, `values-en/strings.xml` |
| 开源版身份策略 | 不内置账号登录、第三方登录、激活码/许可证或会员入口 | `ProfileScreen.kt`, `app/build.gradle.kts`, `AndroidManifest.xml` |
| 项目模板 | 单文件、CMake 可执行/CMake 库、Make 可执行、NDK Shared Library；插件可追加 Zip 模板 | `ProjectTemplateInstaller.kt` |
| 文件树管理 | Compose UI + 上下文菜单 | `FileTree.kt`, `DrawerContent.kt` |
| 底部面板 | 默认显示诊断与构建日志；大纲、书签和 Git 提交日志从底部“更多”按需打开；项目符号可从“更多”或抽屉 Symbols 入口打开 | [`BottomPanel.kt`](../../app/src/main/java/com/wuxianggujun/tinaide/ui/compose/components/BottomPanel.kt), [`BottomPanelTypes.kt`](../../app/src/main/java/com/wuxianggujun/tinaide/ui/compose/components/BottomPanelTypes.kt) |
| 后端服务 | 客户端上报统一走 AegisHub；其他私有后端与管理端已迁出公开仓库 | `server/README.md`, `docs/telemetry.md` |
| **Android 15+ 兼容** | 16KB 页面对齐支持（rsync/tree-sitter） | `docker/rsync-build/`, `external/android-rsync/` |

### 开源版身份策略

| 功能 | 说明 | 主要文件 |
|------|------|----------|
| 账号与第三方登录 | 开源版不提供账号系统、第三方 SDK 或 OAuth 登录入口 | `ProfileScreen.kt`, `app/build.gradle.kts`, `AndroidManifest.xml` |
| 激活码系统 | 开源版不提供激活码/许可证激活入口，测试页和兼容壳已删除 | - |
| AI 使用方式 | 聊天、模型、提供商和 API Key 配置由 `ai/` 模块维护；`app/` 只负责入口、项目上下文和宿主生命周期 | `DrawerContent.kt`, `SettingsActivity.kt`, `ai/chat` |
| 服务端能力 | 反馈、日志与崩溃统一上报自建 AegisHub；版本更新改为 GitHub Release 自动检查 | `core/network`, `feature/help` |
| 市场分发 | 插件与依赖包索引改为公开 GitHub Registry，继续保留本地安装、下载历史和插件系统 | `core/plugin`, `core/packages`, `docs/registry` |

### 开发者工具

| 功能 | 说明 | 主要文件 |
|------|------|----------|
| 开发者选项 | 设置中的调试功能入口 | [`DeveloperOptionsSection.kt`](../../feature/settings/src/main/java/com/wuxianggujun/tinaide/ui/compose/screens/settings/sections/DeveloperOptionsSection.kt) |

---

## 🔴 高优先级（重点优化）

### 书签功能

**状态**：✅ 已完成（基础能力）

快速标记和跳转到重要代码位置。

**已实现**：
- [x] 书签数据模型
- [x] 书签管理器（BookmarkManager）
- [x] 行号区域书签渲染
- [x] 书签列表面板
- [x] 快捷键跳转（上一个/下一个）
- [x] 书签持久化（跨会话）
- [x] 书签备注

**技术要点**：
- 书签与断点共用 `core:editor-view` 的行号区域标记渲染（旧 Sora 时代的 `BreakpointAwareCodeEditor` 已随编辑器重写移除）
- JSON 持久化存储
- 类似断点的视觉标记

---

## 🟡 中优先级待实现

### 分屏编辑

**工作量**：🟡 小到中（体验完善 3-5 天）
**用户价值**：⭐⭐⭐

同时查看多个文件或同一文件的不同位置。

**当前状态**：✅ 分屏与状态持久化闭环已接入
- [x] 左右分屏容器（`EditorContainer`）
- [x] 顶部菜单启用 / 关闭分屏
- [x] 左右分屏 / 上下分屏布局切换
- [x] 当前标签移动到副分栏
- [x] 当前标签复制到副分栏，同一文件可在两个分栏查看不同位置
- [x] 不同文件分屏查看（非 Diff View）
- [x] 拖拽调整分屏比例
- [x] 分栏焦点、Tab 归属、关闭后的状态归一化
- [x] 状态层单元测试覆盖
- [x] 分屏状态持久化

---

### 用户自定义项目模板

**工作量**：🟢 小（3-5 天）
**用户价值**：⭐⭐⭐

快速创建符合个人习惯的项目结构。

**当前状态**：🟡 ZIP 模板基础、元数据展示与设置页管理闭环已接入
- [x] 扫描用户模板目录中的 `.zip` 模板
- [x] 在新建项目向导中加载用户 ZIP 模板选项
- [x] ZIP 模板基础校验与测试覆盖（`UserProjectTemplatesTest` / `NewProjectWizardViewModelTest`）
- [x] 设置页模板管理 UI（查看、重命名、复制路径、删除）
- [x] ZIP 模板导入/导出
- [x] 模板变量替换基础能力（`{{PROJECT_NAME}}` / `{{PROJECT_NAME_UPPER}}` / `{{CPP_STANDARD}}` / `{{CPP_STANDARD_FLAG}}` / `{{NDK_API_LEVEL}}`）
- [x] 模板元数据/说明展示（`tina-template.json` 名称、描述、作者、构建系统提示）
- [x] 模板变量扩展（`{{AUTHOR}}`）
- [x] 模板编辑对话框（设置页「编辑模板信息」：名称、说明、作者、构建系统、主要语言、NDK 标记、默认运行目标、默认 SDL 目标、变量默认值，写入 `tina-template.json`）

**待实现**：
- 暂无遗留项；后续可考虑模板预览（解压后目录树）与多模板批量导入。

---

### 内置 C/C++ 代码片段

**工作量**：🟢 小（2-3 天）
**用户价值**：⭐⭐⭐

代码片段系统已通过插件实现，只需添加内置片段插件。

**当前状态**：✅ 插件 snippet 能力已落地；仓库当前通过插件 starter 提供 snippet 示例，不再随 APK 内置 `sample.snippets.cpp` 插件。

**已实现**：
- [x] snippet JSON 加载与补全插入链路
- [x] 插件 starter 中保留 snippet 配置示例

---

## 🟢 低优先级待实现

### 插件系统完善

**待实现**：
- [x] 快捷键配置插件支持
- [x] 编辑器工具栏扩展
- [x] 插件设置页 / 配置 Schema
- [ ] 脚本插件 API / 权限 / 生命周期继续收敛

---

### 编辑器增强

**待实现**：
- [x] 同编号 Snippet 占位符同步编辑
- [x] Choice Snippet 候选选择 UI（复用编辑器补全弹层）
- [x] 多文件 Code Action / WorkspaceEdit 执行前变更预览
- [x] 诊断批量 Fix All（仅在语言服务器支持对应 action 时启用）
- [x] 编辑器小地图（Minimap）
- [ ] 多光标编辑
- [ ] 列选择模式
- [ ] 文件对比（Diff View）
- [x] Git 修改指示（Gutter）
- [ ] Git blame 信息

---

### 更多语言支持

**状态**：⏸ 暂不规划

当前产品继续聚焦 C/C++ 开发体验，不扩展 Python、Rust、JavaScript/TypeScript 等语言链路。

---

### 云同步功能

**状态**：⏸ 暂不规划

当前不建设项目、设置或 ZIP 备份的云同步服务；本地导入、导出与 Git 远程协作继续作为数据迁移方式。

---

## 🎯 推荐实施顺序

| 阶段 | 功能 | 工作量 | 状态 |
|------|------|--------|------|
| **第一阶段** | Git 远程操作 | 2 周 | ✅ 已完成 |
| | 智能补全增强 | 2 周 | ✅ 已完成 |
| | 编辑器主题自定义 | 1 周 | ✅ 已完成 |
| | 代码片段系统 | 1 周 | ✅ 已完成 |
| **第二阶段** | 书签功能 | 3-5 天 | ✅ 已完成 |
| | 分屏编辑体验完善 | 3-5 天 | ✅ 状态持久化已完成 |
| | 用户自定义模板 | 3-5 天 | ✅ 已完成 |
| **第三阶段** | Snippet 同步占位符与 Choice UI | 3-5 天 | ✅ 已完成 |
| | Code Action 多文件变更预览 | 2-3 天 | ✅ 已完成 |
| | 条件式 Fix All | 2-3 天 | ✅ 已完成 |
| | 插件系统完善 | 2-3 周 | ⏳ 长期 |
| | 编辑器增强 | 1-2 周 | ⏳ 长期 |
| | 更多语言支持 | - | ⏸ 暂不规划 |
| | 云同步功能 | - | ⏸ 暂不规划 |

---

## 📚 相关文档

| 文档 | 说明 |
|------|------|
| [Branch-Management-Guide.md](../guides/Branch-Management-Guide.md) | Git 分支与远程协作流程 |
| [Plugin-Roadmap.md](../plugins/Plugin-Roadmap.md) | 插件系统阶段规划 |
| [插件文档索引](../plugins/README.md) | 插件主题、片段、命令、LSP 与脚本能力 |

---

## 更新记录

| 日期 | 更新内容 |
|------|----------|
| 2026-09-09 | 同步 0.18.29 口径：补充 GPL-3.0-or-later 许可证变更与 X11 桌面（真机未验证）状态；修正编辑器重写后遗留的 `FoldingManager.java`、`BreakpointAwareCodeEditor` 旧引用 |
| 2026-07-31 | 对齐当前编辑器与工作台：修正参数提示和构建日志源码引用，明确底部面板默认/按需标签与运行输出去向 |
| 2026-07-03 | 对齐插件系统现状：快捷键、编辑器工具栏与插件设置页已落地，后续重点收敛脚本 API / 权限 / 生命周期 |
| 2026-05-21 | 同步开源版账号/激活移除口径；后端、管理端、账号/激活/会员源码迁出公开仓库 |
| 2026-04-22 | 同步当前插件、登录与构建现状；移除“微信登录 / QuickJS 未来阶段”等已过时描述 |
| 2026-02-25 | 文档收敛：清理过时设计/排障文档，统一以本文档作为功能总览入口 |
| 2026-01-26 | 新增已完成功能：服务器配置同步系统（已于 2026-11 随 AegisHub 迁移移除）、Android 15+ 16KB 页面对齐支持、代码格式化增强、PRoot 日志系统 |
| 2026-01-12 | 历史记录：曾新增用户系统（本地认证、激活码）与开发者工具；用户系统现已从开源版移除 |
| 2026-01-11 | **重大更新**：合并 TODO.md、实施进度.md、功能扩展建议.md 到本文档；通过源码审查确认已完成功能 |

更早的历史版本记录已清理，不再在本文维护。

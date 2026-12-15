---
name: tina-ai-tools
description: TinaIDE AI 集成开发指南。用于修改仓库内 AI 模块、编辑器侧栏/设置入口、模型渠道数据、安全边界、AI 与宿主桥接或验证构建。
---

# TinaIDE AI 集成开发指南

## 先读文件

- `settings.gradle.kts`：`:ai:*` 模块与根构建注册。
- `gradle/ai.versions.toml`：AI 模块复用的依赖版本目录。
- `app/build.gradle.kts`：主 APK 对 `:ai:chat` 的直接依赖。
- `app/src/main/java/com/wuxianggujun/tinaide/ui/compose/components/DrawerContent.kt`：编辑器侧栏入口。
- `app/src/main/java/com/wuxianggujun/tinaide/settings/SettingsActivity.kt`：AI 设置页宿主装配。
- `app/src/main/java/com/wuxianggujun/tinaide/ui/TinaEmbeddedProjectBridge.kt`：编辑器项目上下文桥接。
- `ai/chat/src/main/**`：聊天、模型/渠道、设置、持久化与 Compose 页面。
- `ai/chat/consumer-rules.pro`：AI 运行时的 R8/反射兼容规则。
- `feature/help/src/main/assets/help/` 与 `feature/help/src/main/assets/tutorial-course/`：应用内中英文说明与教程。
- `NOTICE.md`、`ai/LICENSE`、`docs/licensing/rikkahub-agpl-review.md`：来源、版权与分发要求。

## 当前架构

- AI 实现作为仓库内 `ai/` 普通 Android library 子项目，与 TinaIDE 共用 Gradle 构建生命周期；不是独立 App、included build 或 git submodule。
- 根工程注册 `:ai:chat`、`:ai:providers`、`:ai:common`、`:ai:highlight`、`:ai:material3`、`:ai:search`、`:ai:speech`、`:ai:workspace`；主 APK 直接依赖 `:ai:chat`，由其声明其余支撑模块依赖。
- `app/` 只负责抽屉和设置入口、生命周期、项目上下文注入；聊天、提供商、MCP、持久化和业务 UI 留在 `ai/`。
- 产品界面统一称为 **TinaIDE AI**。不恢复上游独立 App、launcher 或项目图标；保留 `ai/LICENSE`、逐文件版权头和 `NOTICE.md` 来源说明。

## 修改流程

1. 先确定改动属于宿主装配还是 `ai/` 领域实现，复用对应现有组件与数据层。
2. 优先复用 `TinaAiChatPane`、`TinaAiSettingsPane` 和 `TinaEmbeddedProjectBridge`，避免把聊天业务重新堆进 `app/`。
3. AI 模块内部用户可见文字按其资源结构同步维护中英文；宿主文案走 `core/i18n`。
4. 修改 Provider、模型、聊天、MCP 或 API Key 时只改 `ai/` 当前数据流，不另建宿主旁路存储。
5. 同步更新应用内帮助、`NOTICE.md`、R8 规则和离线资源契约中受影响的内容。

## 数据安全与兼容

- API Key 和 Provider 配置只由 AI 模块现有数据层管理。禁止在宿主新增密钥镜像、日志、导出配置、Room 字段或崩溃附件。
- 修改已发布的数据格式前，先检查 `SharedPreferences` 名称、序列化标签、DataStore schema、备份前缀和迁移逻辑；旧标识即使带有来源项目名，也不得无迁移直接改名，以免丢失用户数据。
- 外部文件、URI、网络响应及工具调用参数都按不可信输入校验；日志不包含密钥、token 或完整敏感请求。
- 仅保留上游来源与许可所需标识，不把来源项目图标或独立产品名继续呈现在 TinaIDE AI 的产品入口中。

## 验证

```powershell
./gradlew :ai:chat:testDebugUnitTest :ai:search:testDebugUnitTest --no-daemon --console=plain
./gradlew :ai:chat:compileDebugKotlin --no-daemon --console=plain
./gradlew :app:compileArm64DebugKotlin --no-daemon --console=plain
```

- `ai/` 单测先跑受影响模块；宿主入口、应用资源合并或跨模块装配变化再运行 app 编译。
- 图标/资源调整运行 `tools/checks/check_embedded_resource_collisions.py` 和 `tools/checks/check_distribution.py`。
- 许可证文本、来源归属和分发门禁必须一并检查；不得把 AGPL 来源代码误记为 TinaIDE 自有 GPL 代码。
- 其他 Gradle 会话正在构建时只做静态检查，不启动或停止构建进程；一次性 Gradle 命令带 `--no-daemon`。

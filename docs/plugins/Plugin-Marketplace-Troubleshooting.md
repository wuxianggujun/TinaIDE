# 插件市场排障

> 文档状态：当前实现说明
> 最近更新：2026-12-10（Registry v3 索引、按行重试与兼容版本选择）
> 当前状态：公开仓库只保留 Android 客户端侧插件能力；插件市场索引从 GitHub Registry 读取。

公开 Registry 仓库地址：

```text
https://github.com/wuxianggujun/TinaIDE-Registry
```

**2026-12-09 兼容性核对**：在[固定索引快照](https://github.com/wuxianggujun/TinaIDE-Registry/blob/ebc15f30176deeaa4e8597ead663233b8e2cdc88/plugins/index.v3.json)上检查了 8 个最新包：Plugin Starters、Python、Linux Environment、Terminal APK Export，以及 SDL3、SDL3 Graphics、SDL2、raylib 模板。包大小、SHA-256、插件 ID、版本与宿主/API 要求一致，无需为本次 IDE 更新重发。这是包级核验，不代表每个插件都经过真机功能测试。本轮的 CMake 片段属于[可独立导入的示例](../../test-plugins/test-snippets.tinaplug)，不改变市场版本。

客户端侧排查时优先确认：

1. 网络请求是否能访问 `wuxianggujun/TinaIDE-Registry` 的 `plugins/index.v3.json`。
   `0.18.11+` 主干只读取插件 v3 完整索引；v3 不存在、请求失败或解析失败时会直接报错，
   不回退 v2/v1。索引入口先走 GitHub Raw，再回退 jsDelivr CDN。旧 IDE 继续读取
   `plugins/index.v2.json` 兼容视图，只能看到 `0.17.11 + Plugin API v1` 可用版本。
   - **整页加载失败**：先检查索引本身及代理设置；点页面重试会重新读取索引。同一来源刷新失败时，已有结果仍可使用；切换代理则不会沿用旧来源的条目。
   - **只有一行提示详情加载失败**：检查该项的 `detail_url`（通常为 `plugins/<id>/plugin.v3.json`）、HTTP 响应及详情中的 `id` / `plugin_id`。点该行“重试”只重新读取这一项，不会刷新列表或重新请求正常项。失败并不代表不兼容。
   - **能搜到名称但暂时没有安装按钮**：搜索在完整索引上进行，进入可见区域后才读取详情。只对已核验的最高兼容版本提供安装；详情读取成功但没有兼容版本时，该条目从当前列表移除。索引的 `latest_version` 不是兼容性证明。
   - **筛选后列表为空**：点“清除筛选”同时清除分类和关键词；只想清除分类，在顶栏“目录选项”中选“全部”。分类取自索引；即使所选分类的最后一个插件不兼容，也不会自动跳回全部。没有匹配项不代表网络错误。打开插件详情再返回会保留原有列表位置。
2. 插件包的 `download_url` 是否能通过当前 Registry 入口或绝对下载地址访问。
   国内网络建议把大文件放到可信 CDN、对象存储或自建代理，再在索引中填写绝对 URL。
3. Registry 仓库是否已运行 `scripts/build-registry.ps1` 生成 v3 完整视图、v2 兼容视图、
   单项详情、不可变 `.tinaplug` 和依赖包校验值；同版本包内容变化会直接构建失败。
4. 如果 GitHub Raw 已经有内容但 jsDelivr 仍为空，先 purge：
   `https://purge.jsdelivr.net/gh/wuxianggujun/TinaIDE-Registry@main/plugins/index.v3.json`。
5. 本地插件缓存、下载历史和安装目录是否可读写。

依赖包索引同样只读取 GitHub Registry 的 `packages/index.v2.json`，不会回退旧
`packages/index.json`。Registry 结构见
[`docs/registry/GitHub-Registry.md`](../registry/GitHub-Registry.md)。

### 离线验证

不用改远端 Registry 或在手机上制造故障。在仓库根目录运行：

```bash
./gradlew :core:plugin:testDebugUnitTest --tests '*PluginCatalogBrowserTest' --tests '*PluginRegistryProtocolTest' --no-daemon
./gradlew :app:testArm64DebugUnitTest --tests '*MarketCatalogItemInteractionTest' --tests '*MarketCatalogNavigationTest' --no-daemon
```

第一组用模拟响应区分索引失败、详情失败、无兼容版本，检查请求次数和取消行为；第二组在 Robolectric 中点击单项重试，检查加载期间没有安装按钮，成功后才出现兼容版本。

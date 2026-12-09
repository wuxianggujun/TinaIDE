# 插件市场排障

> 文档状态：当前实现说明
> 最近核验：2026-12-09（Registry v3 列表与兼容版本选择）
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
   索引能打开但列表仍报错时，再检查命中筛选条件的条目的 `detail_url`（通常指向
   `plugins/<id>/plugin.v3.json`）。客户端列出结果前就会读取这些详情；任一详情读取失败会令
   本次列表请求失败。详情读取成功但没有满足宿主版本和 Plugin API 的版本时，则只略过该插件。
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

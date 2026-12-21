# 搜索、项目授权与可选 Linux 运行时回归

## 复验入口

| 入口 | 验什么 | 不能据此推断什么 |
| --- | --- | --- |
| `CompactSearchInteractionTest` | 项目顶栏在 240 dp、两倍字号下不增加一行；清除保留搜索、返回收起；全局筛选、替换和 IME 提交可用 | 不等于已在所有厂商输入法和横屏布局上手测 |
| `PrivateProjectFallbackDialogTest`、`StoragePermissionRequesterTest` | 切换私有目录须明确确认；旧系统部分授权不等于可写；厂商缺少专用授权页时回退 | 不给应用或其他插件授权 |
| `ProjectImporterSafTest` | 私有项目读取不透明文档 ID；权限撤销、取消及公有目标权限分别处理，不留下半成品 | 系统选择器的源读取权不等于目标目录可写 |
| `PRootManagerTest`、`init-proot-argv.sh` | 引导脚本更新、真实成功标记、失败不重放和 Android mksh 参数边界 | 不代表 ARM64 上的 APT、X11 或编译耗时已验收 |
| `EditorLanguageIdResolverTest`、`test-plugins/test_fixture_packages.py` | CMake 特殊文件名与后缀匹配；示例包内容、权限和片段前缀一致 | 本地包不等于市场已发布或所有插件运行功能已验收 |

在仓库根目录按模块运行（Windows 可用 `gradlew.bat`）：

```bash
./gradlew :core:storage:testDebugUnitTest --tests '*ProjectImporterSafTest' --tests '*StoragePermissionRequesterTest' --no-daemon --console=plain
./gradlew :app:testArm64DebugUnitTest --tests '*CompactSearchInteractionTest' --tests '*PrivateProjectFallbackDialogTest' --no-daemon --console=plain
./gradlew :core:proot:testDebugUnitTest --tests '*PRootManagerTest' :core:editor-lsp:testDebugUnitTest --tests '*EditorLanguageIdResolverTest' --no-daemon --console=plain
python -X utf8 test-plugins/test_fixture_packages.py
```

系统版本分界与 Shizuku 回读见[子进程设置回归](2026-12-09_child-process-settings.md)。uProot 在 4 KiB / 16 KiB 上的实际探针结果及对照条件见[运行时评估](../design/PRoot-Feature-Analysis.md#uproot-是否可以替换-proot)；两种环境的 UID 不同，不能据此计算加速比。

CMake 片段另做了实际构建：从 `test-snippets.tinaplug` 1.0.3 读取两个模板，使用宿主的 `expandSnippetToPlainText` 展开，再用 CMake 4.5.1、Ninja 和 NDK 29 为 ARM64 编译并链接最小 C++ 工程。`ctest -N` 列出 `smoke`；只检查了测试登记，未在手机上执行它。

## ARM64 开发包与安装

- 定向回归共 52 项 Gradle 测试（设置 25、PRoot 8、语言识别 6、存储 8、搜索／权限弹窗 5）及 4 项离线插件检查，均无失败、错误或跳过。存储测试显式模拟 Android 拒绝所有文件访问；真机没有被用于授权测试。
- 本地 Release/R8、签名 v2、分发许可检查通过。包内仅一份 `assets/proot/init-proot.sh`，与源文件字节一致；包含 Shizuku API 许可证，没有 uProot 二进制。合并后的传统存储读写权限均限于 API 29 及以下。
- PMS110 保留数据覆盖安装：`0.19.14 / 19162`，系统显示 2026-12-09 23:23:04 更新；首次安装日期未变。此次未打开应用、操作 Shizuku 或更改系统设置。开发包不覆盖 GitHub 正式版本。
- 安装文件 SHA-256：`6ee6cdf31fbfe61b7ca8e8e9fa24b79b16d8aaa007f3064592675b7ad37dce4c`。

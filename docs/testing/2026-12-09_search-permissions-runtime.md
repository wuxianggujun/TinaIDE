# 搜索、项目授权与可选 Linux 运行时回归

## 复验入口

| 入口 | 验什么 | 不能据此推断什么 |
| --- | --- | --- |
| `CompactSearchInteractionTest` | 项目顶栏在 240 dp、两倍字号下不增加一行；清除保留搜索、返回收起；全局筛选、替换和 IME 提交可用 | 不等于已在所有厂商输入法和横屏布局上手测 |
| `PrivateProjectFallbackDialogTest`、`StoragePermissionRequesterTest` | 切换私有目录须明确确认；旧系统部分授权不等于可写；厂商缺少专用授权页时回退 | 不给应用或其他插件授权 |
| `ProjectImporterSafTest` | 私有项目读取不透明文档 ID；权限撤销、取消及公有目标权限分别处理，不留下半成品 | 系统选择器的源读取权不等于目标目录可写 |
| `PRootManagerTest`、`init-proot-argv.sh` | 引导脚本更新、真实成功标记和 Android mksh 参数边界 | 不代表 ARM64 上的 APT、X11 或编译耗时已验收 |
| `EditorLanguageIdResolverTest`、`test-plugins/test_fixture_packages.py` | CMake 特殊文件名与后缀匹配；示例包内容、权限和片段前缀一致 | 本地包不等于市场已发布或所有插件运行功能已验收 |

在仓库根目录按模块运行（Windows 可用 `gradlew.bat`）：

```bash
./gradlew :core:storage:testDebugUnitTest --no-daemon --console=plain
./gradlew :app:testArm64DebugUnitTest --tests '*CompactSearchInteractionTest' --tests '*PrivateProjectFallbackDialogTest' --no-daemon --console=plain
./gradlew :core:proot:testDebugUnitTest --tests '*PRootManagerTest' :core:editor-lsp:testDebugUnitTest --tests '*EditorLanguageIdResolverTest' --no-daemon --console=plain
python -X utf8 test-plugins/test_fixture_packages.py
```

系统版本分界与 Shizuku 回读见[子进程设置回归](2026-12-09_child-process-settings.md)。uProot 在 4 KiB / 16 KiB 上的实际探针结果及对照条件见[运行时评估](../design/PRoot-Feature-Analysis.md#uproot-是否可以替换-proot)；两种环境的 UID 不同，不能据此计算加速比。

CMake 片段另做了实际构建：从 `test-snippets.tinaplug` 1.0.3 读取两个模板，使用宿主的 `expandSnippetToPlainText` 展开，再用 CMake 4.5.1、Ninja 和 NDK 29 为 ARM64 编译并链接最小 C++ 工程。`ctest -N` 列出 `smoke`；只检查了测试登记，未在手机上执行它。

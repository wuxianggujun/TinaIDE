# TinaIDE CMake 调试示例

| 示例 | 第 4 行 | 运行输出 | 第 5 行暂停时的 `result` |
| --- | --- | --- | --- |
| [Average-start.zip](../Average-start.zip) | `(a + b) / 2` | `Average: 7.0` | `7` |
| [Average-fixed.zip](../Average-fixed.zip) | `(a + b) / 2.0` | `Average: 7.5` | `7.5` |

## 在手机上跟着实录做

1. 下载起始版 `Average-start.zip`，保留 ZIP 格式。若网页只显示文件信息，点下载原始文件的按钮。如果拿到的是完整投稿包，先解开外层压缩包。
2. 在 **项目 → ＋ → 从本地导入** 选择保存位置，初次体验可选 **私有目录（应用内部）**。点 **选择压缩包**，在系统文件选择器中选中 `Average-start.zip`。
3. 回到项目列表，打开 `Average-start`。两个 ZIP 的项目目录名不同，CMake 可执行目标都叫 `Average`。选择 **Debug**，点 **运行**，核对上表中的输出。
4. 打开 `src/main.cpp`，点第 5 行行号加断点。点 **调试**，若停在 `main`，点 **继续**。在 `return result;` 处检查 **变量** 和 **调用栈**。见[图文实战](../../guides/Native-Debug-Walkthrough.md)。
5. 停止调试，把第 4 行的 `2` 改成 `2.0`，保存并重新运行。再调试到同一行核对 `result`。也可以单独导入 `Average-fixed.zip` 对照。

| 从本地导入 | 选中 ZIP | 两次导入后的项目列表 |
| --- | --- | --- |
| ![选择压缩包](../../../image/zip-source.jpg) | ![起始版和修正版](../../../image/zip-documents.jpg) | ![两个独立项目与原有项目并存](../../../image/zip-list.jpg) |

已经有同名项目时，导入会停止。要保留自己改过的版本，可以重命名这两个示例中的任一 ZIP 后再导入。它们的 `CMakeLists.txt` 都在压缩包根目录，因此 TinaIDE 用去掉 `.zip` 后的文件名作为目录名。

可对照两次导入后的断点截图核对运行结果。[起始版在第 5 行显示 7](../../../image/zip-start-result.jpg)，[修正版在同一行显示 7.5](../../../image/zip-fixed-result.jpg)。

## 从仓库目录打开

本目录中的 [src/main.cpp](src/main.cpp) 是修正版。已有仓库副本时，在 **从本地导入** 中选择文件夹，选中包含 [CMakeLists.txt](CMakeLists.txt) 的 `android-cmake-debug` 目录。要复现起点，把第 4 行的 `2.0` 暂时改为 `2`。

本例只用 C++ 标准库。`vcpkg.json` 与向导生成的空清单一致，导入后可按需启用内置 vcpkg。添加依赖后，缺少的库源码和版本信息可能需要联网下载。

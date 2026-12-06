# Android CMake 4.5.1 分发记录

核验日期：2026-12-03。适用范围：arm64-v8a / x86_64 内置工具链的 CMake、CTest、CPack。

- 来源：Kitware/CMake 官方 `v4.5.1` source release；源码 SHA-256 为 `a79bf33cbe05686fdf79c2bbbcfe5e8e62ad16d3d540fa737cbedfeed41fb69e`。
- 主许可证：BSD-3-Clause，原文为 `docs/third-party-notices/cmake-4.5.1-LICENSE.rst`，允许与 GPL-3.0 组合分发。
- 第三方库：保留 CMake 源码自带的宽松许可库，未启用 Qt/Curses GUI、OpenSSL 或系统版第三方依赖；完整声明由构建脚本复制到 `share/cmake-4.5/Licenses/`，随 tools 归档分发。
- Android 适配：`tools/cmake/prepare_android.py` 记录 libarchive 64 位平台处理、libuv Linux backend 与 Android CPU affinity、`dladdr` 资源定位、ELF 子进程及 Ninja / Make 生成命令经 linker64 或 shell 启动、可选 Termux PREFIX 头文件，以及 Android 排除桌面 AppImage 工厂的修改。
- 可追溯性：版本以 `gradle/libs.versions.toml` 为准；下载校验以 `tools/cmake/SHA-256.txt` 为准；每个 Android 安装目录含 `tinaide-build.json`，记录 ABI、API、适配项和三个二进制的 SHA-256。

升级包复用既有 `base + tools` 机制，LLVM 主包保持原 SHA-256，CMake tools 层使用单独文件名和校验条目。版本更新后必须重新构建、核验两种 ABI 并同步对应 `current.properties`，不能只改版本字符串或覆盖公开 Release 资产。

该 Android 构建未链接 TLS 后端，与旧内置 CMake 的能力一致；`file(DOWNLOAD https://...)` 等内置 HTTPS 下载仍需 TLS 后端，不能将版本升级描述成新增 HTTPS 能力。依赖下载可使用项目既有的 vcpkg/宿主下载链路。

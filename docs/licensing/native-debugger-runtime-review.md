# Android LLDB 运行时许可与来源

定点核验日期：2026-12-12。范围仅为 `tools/debugger/` 构建的独立原生调试组件，不替代现有工具链、sysroot 或 RikkaHub 的许可记录。

## 固定来源

- 项目：[LLVM / Clang / LLDB](https://github.com/llvm/llvm-project/tree/llvmorg-21.1.8)。
- 源码归档：`llvm-project-21.1.8.src.tar.xz`。
- SHA-256：`4633a23617fa31a3ea51242586ea7fb1da7140e426bd62fc164261fe036aa142`。
- 编译依赖：Android NDK `29.0.14206865`；Android API 28；静态链接 `c++_static`；16 KB ELF 对齐。
- 分发范围：`lldb`、动态 PIE `lldb-server`、`liblldb`、Clang resource headers、构建清单及许可声明。Python、Lua、libedit、curses、XML、LZMA 和压缩调试信息依赖均未启用。

LLVM、Clang 和 LLDB 的 `LICENSE.TXT` 均为 **Apache License 2.0 with LLVM Exceptions**，允许与 GPL-3.0 代码组合。原文保留在调试组件归档的 `share/licenses/llvm/{llvm,clang,lldb}/LICENSE.TXT`。构建同时复制 NDK 的 `NOTICE` 与 `NOTICE.toolchain` 到 `share/licenses/ndk/`，保留静态链接运行库及其依赖的版权与许可声明。不得仅用 NDK 下载协议代替这些运行库声明。

## 本地修改与源码交付

`tools/debugger/prepare_sources.py` 在固定源码上进行可检查的 Android 适配：

1. 仅在 `TINAIDE_LLDB_LINKER64=1` 时，将私有目录中的 PIE 程序与 server 经 `/system/bin/linker64` 启动；参数在 fork 前构造。
2. 处理直接启动 linker 后 auxv 仍描述 linker 的情况，在动态加载器通知时按真实 ELF 映射恢复主程序加载地址，再读取动态加载信息；系统 linker 未保留私有符号时仍可恢复源码断点与符号。
3. 在 `TINAIDE_LLDB_PIPE_MODE=1` 时，仅让命令解释器在管道上输出提示符，供 App 用随机标记确认命令完成；不改变用户程序的标准输入输出或普通 CLI 行为。

修改脚本、构建参数和打包校验均随本仓库提供；归档内的 `tinaide-debugger.json` 记录版本、原始源码哈希、构建选项和文件哈希。分发时保留原始源码链接、补丁脚本、许可全文与精确主仓库提交。源码重建方法见 [构建说明](../../tools/debugger/README.md)。不移动既有正式 Tag 或替换公开资产。

## 资产校验

两个 ABI 分别在 `app/src/{arm64,x86_64}/assets/native-debugger/` 保存固定归档与 `current.properties`。构建前验证 SHA-256，CI 按当前源码提交恢复 Git LFS 对象；首次调试在 App 内再次校验归档并安全解压，成功后才写入安装标记。许可文件包含在这两个归档内，随 APK 分发，不依赖用户另行下载。

# 2026-12-08 工具链 CMake 去重与真机安装

## 变更与升级行为

LLVM 基础归档保留原有 LLVM、Clang、LLD、clangd、Ninja、pkgconf 等内容；删除此前被 tools 层覆盖的旧 CMake 二进制、Modules、文档和编辑器辅助文件。独立 tools 层继续提供完整 CMake 4.5.1、CTest、CPack、Modules 与许可证，两个 ABI 的 tools 文件均未改变。

继续复用 `AndroidNativeToolchainManager` 的资源指纹和临时目录安装流程。base 文件名与 SHA-256 变化会使旧安装失效；重新安装时替换整个工具链目录，清除旧 `share/cmake-3.28`，项目源码不属于这个目录。仪器测试补充只存在当前 `share/cmake-4.5` 的断言。

资源继续随 APK 提供，支持离线解包。本次没有新增外部下载或离线导入入口；延迟解压只减少初始解压占用，不能减少 APK 下载体积。CMake 4.x 的旧项目 policy 兼容问题应独立处理，资源去重不代表所有旧项目均可直接使用新版本。

## 可复现资源与体积

使用 `tools/cmake/prune_llvm_base.py` 对固定 SHA-256 的 `toolchain-v0.2.4` 原包剥离；脚本在替换输出前比对所有保留文件的哈希、元数据和链接。内部归档根目录仍保留 `-patched` 名称，避免改变现有安装布局。

| ABI | 原 base 字节 | 新 base 字节 | 减少字节 | 减少 MiB |
| --- | ---: | ---: | ---: | ---: |
| ARM64 | 82,094,240 | 69,204,456 | 12,889,784 | 12.29 |
| x86_64 | 75,255,220 | 65,315,752 | 9,939,468 | 9.48 |

产物来源、保留条目和压缩参数分别记录在 [ARM64 报告](../../tools/cmake/llvm-base-aarch64.json) 与 [x86_64 报告](../../tools/cmake/llvm-base-x86_64.json)。SHA-256：

```text
ARM64 base: ec7a85955daa4d30ec36ab0c2fe77348cab27c5cdd8e0cacb5abb87610aafaee
ARM64 tools: 2a7a10f8e09bceda7f0951cb1dfc7b98929d69ed870cc5fb0cb92a793acd7c0f
x86_64 base: f47cba03b62cfca06e4dcbebdee4066eaaffdeb958db5d2f9332769052813add
x86_64 tools: 4256343c389d8f412c28ef8c7053b5ca23a0d9e3675e397073e03760c21c4f3b
```

两层归档均通过当前源码提交的 Git LFS 恢复并分别校验 SHA-256。恢复失败时不再回落到旧 Release 的完整工具链。CI 的旧 Release 定位环境变量已移除；验包会拒绝基础包再次包含重复 CMake，并要求 tools 层携带许可证。

## 已核验范围

- 13 项 Python 回归通过：6 项剥离与保留校验，7 项资源恢复校验。
- ARM64 与 x86_64 完整资源验包通过，包含 LLVM 补丁标记、CMake 版本、Modules、许可证和二进制体积门禁。
- 使用真实旧完整包验证负向门禁，验包成功拒绝重复 CMake。
- i18n 检查通过，中英文 App 帮助同步；文档与脚本使用 UTF-8。
- PMS110 / ARM64 / Android 17 在独立 `/data/local/tmp/tina-llvm-only-20261208-aarch64` 目录通过资源 smoke：C/C++ 编译器识别、静态 `try_compile`、递归 CMake、Ninja、自定义命令、CTest 1/1 与 CPack TGZ，退出码为 0。

上述 shell smoke 使用独立夹具与已有 sysroot，不等同于 App 私有目录的安装链路验收，也不证明反馈设备上的 PRoot、卡顿和编译中断问题已经全部解决。

## 本机构建准备

本机使用 JDK 17、SDK 中的 NDK 28.2.13676358，以及 `build/cmake/host/cmake-4.5.1-windows-x86_64/bin` 下的固定版本主机 CMake。复用既有本地 Release 签名材料，构建参数显式关闭自动版本递增：

```powershell
./gradlew.bat :app:assembleArm64Release :app:assembleArm64ReleaseAndroidTest -Ptina.autoIncrementReleaseVersion=false -Ptina.instrumentationBuildType=release --no-daemon --console=plain
```

首次 Release 尝试暴露两个本机环境问题：未初始化 PRoot 内嵌的 libarchive，以及工作树绝对路径过长导致 `tree-sitter-properties` 的 Ninja 对象目录创建失败。已按主仓锁定提交初始化 PRoot/libarchive 与 android-rsync；properties 模块在现有 `.cxx` 构建目录重新配置 `-DCMAKE_OBJECT_PATH_MAX=270`，让 CMake 生成哈希对象路径，随后单独 Ninja 编译成功。生成物继续保留在模块自身目录内。

该路径参数只写入本机构建缓存，子模块源码和主仓 gitlink 没有发生修改；其他位置的工作树可能无需这个本地调整。首次失败保存在 `build/cmake/assemble-arm64-release-install.log`，续跑保存在 `build/cmake/assemble-arm64-release-install-final.log`。

## 最终 APK 与 PMS110 覆盖安装

两项 Release assemble 任务最终均成功（`BUILD SUCCESSFUL`），新增工具链仪器断言已编译。主包保留 R8、资源压缩和既有 Release 签名；`version.properties` 未递增，mapping 已由现有构建逻辑归档到本地 `app/mappings/0.19.14-nogit-20261208222404/arm64Release`。

| 项目 | 核验结果 |
| --- | --- |
| APK | `TinaIDE-0.19.14-arm64-v8a-release.apk` |
| 包名 / 版本 | `com.wuxianggujun.tinaide` / `0.19.14` / `19162` |
| APK 字节 | 177,564,821（169.34 MiB） |
| 旧安装 APK 字节 | 189,998,183（181.20 MiB） |
| APK 减少 | 12,433,362 字节（11.86 MiB） |
| APK 内工具链资源减少 | 12,889,876 字节（12.29 MiB） |
| 设备 | PMS110 / ARM64 / Android 17 |
| 覆盖安装 | `adb install -r` 返回 `Success` |
| 数据保留 | 未卸载、未清数据，`firstInstallTime` 保持一致 |
| 更新时间 | 2026-12-08 23:27:49，Asia/Shanghai |
| 启动 | `Status: ok`，进入 `DependencyInstallActivity` |

新旧包之间还包含其他源码差异，完整 APK 的净变化不能全部归因于基础归档剥离；上表分别记录整体差值和工具链资源差值。最终 APK 内仅存在当前 base 与 tools 两份归档，旧完整 base 不在包中；内嵌 spec、SHA 文件、两层归档哈希均与源码相符。

```text
APK SHA-256:
018470f44ee7d9e9f4bfbe353db0671db3906ea314140cd8ab3f2cbd7146f1d1

签名证书 SHA-256（与原安装一致）:
e1ef5c24ca8349376e6f3ebf0d9b93a7c44c20d7bb9ae2144f053abb649fd45c
```

安装后直接校验手机 `/data/app` 中的 APK 哈希，与本地最终 APK 完全一致。主进程启动后存活，读取该进程的 crash buffer 未发现本次启动的崩溃。首次启动进入依赖更新准备页，符合 base 指纹变化后的重新准备流程；没有将这一结果写成私有目录工具链已经完整安装或全部功能验证通过。

最终包另外通过 `check_distribution.py`、`check_apk_native_libs.py --abi arm64-v8a`、`verify_runtime.py --bundled-only`。安装与包体验证摘要见 [JSON 证据](evidence/cmake-dedup-2026-12-08/install-verification.json)。本轮只做覆盖安装和基本启动核验，未安装或执行真机功能仪器测试；不更新 main、不创建 Tag 或正式 Release。

修复提交 `96a854f62` 与两个新的 LFS 资源对象已推送到 `origin/codex/proot-bootstrap-recovery`。本记录作为后续文档提交保存安装结果。

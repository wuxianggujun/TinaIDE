# TinaIDE Toolchain 构建与同步指南

> 2026-12-14 复核了主工程的资产分层、检出和校验命令。

## 目标

当前工具链产物是可直接在 Android 上运行的 ELF 可执行文件：

- `clang`
- `clang++`
- `clangd`
- `clang-format`
- `lld` / `ld.lld`
- 常用 `llvm-*`
- 构建工具：`cmake`、`ninja`、`make`

当前方案已经完全放弃：

- `libLLVM.so`
- `libclang-cpp.so`
- “共享库 + JNI 主入口补丁”式运行时

现在的目标是产出**独立 Android ELF 工具链包**，并通过 `current.properties` 驱动 App 侧安装与校验。

## 事实源

遇到构建细节不确定时，优先回看：

- `tools/run-toolchain-builder.ps1`
- `scripts/build-and-package-android-toolchain.sh`
- `tools/sync-tina-toolchain-assets.ps1`
- `verifyTinaToolchainAssets` 任务：由 convention plugin `tina.android.app.toolchain.assets` 注册，实现位于 `build-logic/convention/src/main/kotlin/com/wuxianggujun/tinaide/buildlogic/TinaAndroidAppToolchainAssetsPlugin.kt`（已不在 `app/build.gradle.kts` 内联定义）

## 当前产物模型

一般开发者先执行 `git lfs pull` 取回当前提交的资产，按[快速开始](快速开始.md)准备宿主 CMake。以下容器步骤供需要重建 Android 工具链的维护者使用。

| 资产 | 当前内容 | 何时使用 |
| --- | --- | --- |
| `tina-toolchain` 的 `base` | tina-toolchain 0.2.4 的 LLVM 基础归档，已剥离重复的旧 CMake | 首次准备原生环境 |
| 同一 spec 的 `tools` | Android CMake 4.5.1、CTest、CPack、模块及许可 | 与 base 解压到同一工具链目录 |
| `android-sysroot` | 按 ABI 和 profile 选择的 Android 头文件与库 | 单独校验和安装 |
| `native-debugger` | Android LLDB 独立归档 | 第一次原生调试时校验和提取 |

两种 ABI 的 `tina-toolchain/current.properties` 都使用 `base + tools`，声明 `version`、`arch`、`cmakeVersion` 和 `sha256`。归档使用 `.tar.xz`。更新独立 CMake 层时需同时核对基础包和工具包的哈希。LLDB 与 [vcpkg](vcpkg.md) 各自维护运行资产。

## 准备构建容器

推荐先启动专用容器：

```powershell
pwsh ./tools/run-toolchain-builder.ps1 -Detach
```

默认约定：

- 镜像名：`tinaide-toolchain-builder:ndk-r27`
- 容器名：`tinaide-toolchain-builder`
- 工作目录：`/workspace`
- 仓库根目录会挂载到容器内的 `/workspace`

如果只想执行一次命令，也可以直接：

```powershell
pwsh ./tools/run-toolchain-builder.ps1 -Command "cd /workspace && bash scripts/build-and-package-android-toolchain.sh"
```

## 执行构建

### 最小用法

```bash
docker exec tinaide-toolchain-builder bash -lc \
  "cd /workspace && bash scripts/build-and-package-android-toolchain.sh"
```

### 常见自定义参数

```bash
docker exec tinaide-toolchain-builder bash -lc \
  "cd /workspace && \
   ARCH=aarch64 \
   API_LEVEL=28 \
   LLVM_VERSION=22.1.0-rc3 \
   TOOLCHAIN_VERSION=0.2.4 \
   bash scripts/build-and-package-android-toolchain.sh"
```

脚本当前支持的高频环境变量：

- `ARCH=aarch64|x86_64`
- `API_LEVEL=28`
- `LLVM_VERSION=22.1.0-rc3`
- `TOOLCHAIN_VERSION=0.2.4`
- `BUILD_TOOLS=0|1`
- `PACKAGE_FULL=0|1`
- `PACKAGE_BASE=0|1`
- `PACKAGE_TOOLS=0|1`
- `SYSROOT_API_LEVELS=21,23,28`
- `FORCE_RECONFIGURE=0|1`
- `NINJA_TARGETS="clang lld clangd"`
- `USE_CCACHE=0|1`
- `SKIP_STAGE_AND_PACKAGE=0|1`

## 当前构建约束

脚本会强制校验以下约束：

- `ANDROID_STL=c++_static`
- `LLVM_BUILD_LLVM_DYLIB=OFF`
- `LLVM_LINK_LLVM_DYLIB=OFF`
- `CLANG_LINK_CLANG_DYLIB=OFF`

构建后还会验证 `clangd` 依赖，确保：

- 不依赖 `libLLVM.so`
- 不依赖 `libclang-cpp.so`

如果缓存目录的配置不满足这些约束，脚本会自动重建目标构建目录。

## 构建输出

默认输出根目录：

```text
build/tina-toolchain/
```

其中最常用的是：

- `build/tina-toolchain/release/`
  当前 release 包输出目录
- `build/tina-toolchain/_tmp_sysroot_out/`
  sysroot 打包输出目录
- `build/tina-toolchain/build/`
  host / target 构建中间目录

当前 release 目录一般会包含：

- 全量包：`tinaide-toolchain-<arch>-v<ver>.tar.xz`
- 基础包：`tinaide-toolchain-base-<arch>-v<ver>.tar.xz`
- tools 包：`tinaide-toolchain-tools-<arch>-v<ver>.tar.xz`
- 对应 `sha256` 文件

应用了 LLVM patch 的原始产物带 `-patched` 后缀。当前 arm64 与 x86_64 使用剥离旧 CMake 后的 `tinaide-toolchain-<arch>-v0.2.4-llvm.tar.xz` 作为 `base`，完整 CMake 4.5.1 单独放在 `tinaide-cmake-<arch>-v4.5.1.tar.xz` 的 `tools` 层。LLVM 文件、元数据与链接保持原样，归档内部顶层目录仍为 `tinaide-toolchain-<arch>-v0.2.4-patched`。`current.properties` 的 `base` / `tools` / `sha256` 必须与实际文件名逐字一致；不要同时设置 `full`，否则运行时会忽略 `tools`。

## CMake 版本与独立升级

主 App native 构建与内置 Android CMake 都使用 **4.5.1**，统一版本源为 `gradle/libs.versions.toml` 的 `versions.cmake`。外部子模块继续按各自 Gradle 脚本选择 SDK CMake 3.22.1。

Windows 的 `tools/build-apk.ps1` 会优先选用仓库内已安装的匹配版本，无需手动修改 PATH；缺少匹配版本时会在启动 Gradle 前给出安装命令。直接调用 Gradle 时，安装构建宿主工具后仍需将其加入当前终端 PATH：

```powershell
py -3 tools/cmake/install_host.py
$env:Path = "$PWD/build/cmake/host/cmake-4.5.1-windows-x86_64/bin;$env:Path"
./gradlew.bat :app:compileArm64DebugKotlin --no-daemon --console=plain
```

CI 使用 `python3 tools/cmake/install_host.py --github-actions` 安装 Linux x86_64 官方发行包并写入后续步骤 PATH。下载入口校验固定 SHA-256，不依赖构建机全局 CMake 版本。

只更新 Android CMake 时无需重新编译 LLVM。以下为 PowerShell 示例，`$ndk` 应指向已安装的 NDK：

```powershell
$ndk = "D:/Programs/Android/Sdk/ndk/28.2.13676358"
$hostCmake = "$PWD/build/cmake/host/cmake-4.5.1-windows-x86_64/bin/cmake.exe"
$hostNinja = "D:/Programs/Android/Sdk/cmake/3.22.1/bin/ninja.exe"
py -3 tools/cmake/build_android.py --ndk $ndk --abi arm64-v8a --cmake $hostCmake --ninja $hostNinja --build-dir build/cmake/android-arm64-v4.5.1 --install-dir build/cmake/install-arm64
py -3 tools/cmake/build_android.py --ndk $ndk --abi x86_64 --cmake $hostCmake --ninja $hostNinja --build-dir build/cmake/android-x86_64-v4.5.1 --install-dir build/cmake/install-x86_64
```

#### 为 tools 层准备 Ninja 和 GNU Make

在 Linux 构建环境中运行 [build-android-tools.sh](../scripts/build-android-tools.sh)，分别传入 `--arch aarch64`、`--arch x86_64`，指定 `--api 28`、`--host-toolchain` 和独立的 `--install-dir`。脚本使用 `ANDROID_NDK_HOME`，设置 `REBUILD_TOOLS=1` 可重新构建，`STRIP_TOOLS_BINARIES=1` 可裁剪符号。交叉链接参数包含 `-Wl,-z,max-page-size=16384`。GNU Make 的 `src/job.c` 在 Android 上缺少 PATH 时使用系统目录。对应源码如下。

| 归档 | SHA-256 |
| --- | --- |
| [Ninja 1.11.1](https://github.com/ninja-build/ninja/archive/refs/tags/v1.11.1.tar.gz) | `31747ae633213f1eda3842686f83c2aa1412e0f5691d1c14dbbcc67fe7400cea` |
| [GNU Make 4.4.1](https://ftp.gnu.org/gnu/make/make-4.4.1.tar.gz) | `dd16fb1d67bfab79a72f5e8390735c49e3e8e70b4945a15ab1f81ddb78658fb3` |

将各架构的 `bin/ninja`、`bin/make`、`share/licenses/ninja/COPYING` 和 `share/licenses/make/COPYING` 按原相对路径放入上一步的对应安装目录。打包前会检查五个可执行文件的 ELF 架构和每个 LOAD 段的 16 KB 对齐。安装器先解压 base，再解压 tools，用新文件覆盖基础包中的旧 Ninja 和 Make。tools 哈希变化会更新安装指纹。这个检查只覆盖这五个工具。

```powershell
py -3 tools/cmake/package_android.py --abi arm64 --install-dir build/cmake/install-arm64 --output-dir build/cmake/release
py -3 tools/cmake/package_android.py --abi x86_64 --install-dir build/cmake/install-x86_64 --output-dir build/cmake/release
```

将现有 LLVM-only base 放入同一 release 目录，按打包脚本输出更新 spec 的 `base`、`tools`、`sha256`、`cmakeVersion`，再使用下节同步脚本。arm64 的 `variants/patched.properties` 也必须同步。base 与 tools 均沿用 assets 的 Git LFS 规则，CI 按当前源码提交恢复两层并分别校验 SHA-256，不再从旧 Release 恢复完整包。

首次从 `toolchain-v0.2.4` 原始完整包生成 LLVM-only base 时，先把原包放在 `build/cmake/original/`，再执行：

```powershell
py -3 tools/cmake/prune_llvm_base.py --abi arm64 --input build/cmake/original/tinaide-toolchain-aarch64-v0.2.4-patched.tar.xz --output-dir build/cmake/release
py -3 tools/cmake/prune_llvm_base.py --abi x86_64 --input build/cmake/original/tinaide-toolchain-x86_64-v0.2.4-patched.tar.xz --output-dir build/cmake/release
```

脚本固定核对原包 SHA-256，只移除 CMake 专属二进制、Modules、文档和编辑器辅助文件，并逐文件比对保留内容的哈希、权限、时间戳和链接。输出校验通过后才替换目标文件，同时生成来源与体积报告。`tools/cmake/llvm-base-*.json` 保留本次产物的核验记录；`verify-tina-toolchain-package.ps1` 会拒绝 base 再次混入 CMake，同时要求 tools 保留 CMake / CTest / CPack、Modules 和许可证。更新 base 文件名与哈希会使旧安装指纹失效，安装器重新解包并替换整个工具链目录，旧 `share/cmake-3.28` 不再残留。

当前工具链归档随 APK 提供，安装器再校验与解压。把这个步骤延迟到使用功能时，只能减少首次安装后的解压占用，不能缩小 APK。若后续需要降低下载包大小，应将可选资源移出 APK，支持独立下载或离线导入，并复用校验、临时安装与完成标记流程；本次仅消除重复 CMake，保留基础离线编译能力。

Android 构建默认 API 28、静态 libc++、16KB ELF 对齐，包含 `cmake`、`ctest`、`cpack`、对应的 `share/cmake-4.5/Modules`、许可证和 `tinaide-build.json`。适配脚本为 Android 修正 libuv 与 libarchive，并支持 linker64 启动后的资源定位和 ELF 子进程执行。Ninja / Make 生成的命令也会为 ELF 添加 linker64、为工具链的 shell shim 添加 `/system/bin/sh`，覆盖 `try_compile(STATIC_LIBRARY)` 的归档规则及自定义命令；普通文件路径参数保持原有转义。现有安装器将 base/tools 文件名与校验值纳入指纹，更新 tools 会使已安装版本失效并触发重新安装。

CMake 子进程和 Ninja / Make 命令使用同一条启动策略。运行设备为 Android 10（API 29）及以上时，才为符合条件的 ELF 使用 `/system/bin/linker64`。Android 9 保留直接执行，避免部分厂商的 linker 只打印帮助并以 0 退出。该判断读取设备 API，与项目选择的 sysroot API 无关。

本 Android 构建保持原包未链接 TLS 后端的配置；版本升级不增加内置 HTTPS 下载能力。CMake 4.x 移除的是低于 3.5 的策略兼容，不是拒绝所有 CMake 3.x 项目。模板中的 `cmake_minimum_required(VERSION 3.22)` 可继续使用；遇到旧依赖错误应更新依赖的最低版本和策略，构建脚本不全局注入 `CMAKE_POLICY_VERSION_MINIMUM`。

最小验证：

```powershell
py -3 -m unittest discover -s tools/cmake -p test_*.py -v
pwsh ./tools/verify-tina-toolchain-package.ps1 -Abi arm64
pwsh ./tools/verify-tina-toolchain-package.ps1 -Abi x86_64
```

`tools/cmake/smoke/` 是要求 CMake 4.0 的 C/C++ 测试项目，可在设备工具链上验证编译器检测、静态库 `try_compile`、递归 CMake、Ninja 构建、自定义命令和 CTest。App 内仪器测试 `AndroidNativeToolchainSmokeTest` 通过实际安装器准备 assets，核对 `cmake --version` 与 spec 的 `cmakeVersion`，并复用 `NativeCMakeBuildExecutor` 配置和编译项目，再运行 CTest 和 CPack。必须在 App 私有目录验证：仅在 `/data/local/tmp` 中成功不能覆盖 Android 对 App 私有可执行文件的限制。

设备测试在独立临时目录解压 base、tools（相同顶层目录）和 sysroot（放在 `sysroot/android-sysroot/`），再上传 `tools/cmake/smoke/` 后执行：

```bash
adb -s <serial> shell sh /data/local/tmp/tina-cmake-4.5.1-smoke/smoke/run.sh /data/local/tmp/tina-cmake-4.5.1-smoke aarch64
# x86_64 设备将末尾架构参数改为 x86_64；只检查 CMake 运行时可增加 runtime-only。
```

脚本显式使用目标 sysroot API 28，将 `libc++_shared.so` 单独暂存到运行库目录供 C++ 测试程序加载，验证无执行权限的 ELF 子进程，并实际运行 CTest 和 CPack TGZ 打包。16KB 检查针对本次构建的 CMake / CTest / CPack；保留的 LLVM base 需单独验证，不能据此推断整套旧 LLVM 已支持 16KB 页面。

## 同步到 App 资产目录

构建完成后，不要手工复制散文件，统一走同步脚本。只同步工具链时可跳过 sysroot：

```powershell
pwsh ./tools/sync-tina-toolchain-assets.ps1 -Abi arm64 -ReleaseDir build/cmake/release -Clean -SkipSysroot
pwsh ./tools/sync-tina-toolchain-assets.ps1 -Abi x86_64 -ReleaseDir build/cmake/release -Clean -SkipSysroot
```

如果本次同时更新 Android sysroot，需要显式传入 profile 与资产名；旧
`android-sysroot-<abi>-all.tar.xz` 默认包名已经移除：

```powershell
pwsh ./tools/sync-tina-toolchain-assets.ps1 `
  -Abi arm64 `
  -Clean `
  -SysrootProfileId builtin-ndk-r28c-arm64 `
  -SysrootProfileName "NDK r28c" `
  -SysrootAssetName android-sysroot-arm64-r28c.tar.xz `
  -SetDefaultSysrootProfile

pwsh ./tools/sync-tina-toolchain-assets.ps1 `
  -Abi x86_64 `
  -Clean `
  -SysrootProfileId builtin-ndk-r28c-x86_64 `
  -SysrootProfileName "NDK r28c" `
  -SysrootAssetName android-sysroot-x86_64-r28c.tar.xz `
  -SetDefaultSysrootProfile
```

同步脚本会做几件事：

1. 读取 `app/src/<abi>/assets/tina-toolchain/current.properties`
2. 按 spec 检查 `release/` 目录里是否存在对应归档
3. 复制所需 `.tar.xz` 与 `sha256`
4. 维护 `app/src/<abi>/assets/android-sysroot/profiles.json`
5. 同步指定的 `android-sysroot-<abi>-<profile>.tar.xz`
6. 把旧资产归档到 `app/.local/toolchain-archive/<abi>/`

关键约束：

- `ArchiveDir` 不能放在 `app/src` 下面，否则会被一起打包进 APK
- `current.properties` 至少要有 `version`、`arch`，以及 `full` 或 `base`
- `arch` 必须与 ABI 对应：`arm64 -> aarch64`，`x86_64 -> x86_64`
- 不跳过 sysroot 时，`SysrootAssetName` 必须是 `.tar.xz` 文件名，不能包含路径分隔符

## 构建后校验

同步完资产后，至少跑一次：

```bash
./gradlew :app:verifyTinaToolchainAssets --no-daemon --console=plain
```

这个任务会校验：

- 必需 ABI 是否都有 `current.properties`
- spec 声明的归档是否真实存在
- `full` / `base` / `tools` 是否都是 `.tar.xz`
- `sha256` 是否包含对应条目

如果报错，先核对当前提交的 LFS 文件、spec 文件名与哈希。只有本次确实在替换资产时才按上一节重新同步。

## 运行时落点

App 安装后的运行时解压目录不在仓库里，而在应用私有目录中。

文档层面只需要记住两件事：

- 仓库侧资产来源：`app/src/<abi>/assets/tina-toolchain/` 与 `app/src/<abi>/assets/android-sysroot/`
- 运行时安装逻辑：`AndroidNativeToolchainManager` 与 `AndroidSysrootManager`

## 不要再使用的旧口径

以下说法已经过时：

- “工具链靠 `libLLVM.so` / `libclang-cpp.so` 运行”
- “直接手动往 assets 扔压缩包即可”
- “sysroot 和 toolchain 永远打在一个包里”
- “旧的 `build/custom-toolchain/` 是当前标准输出目录”

如果你在其他文档或脚本里看到这些描述，请以本指南和脚本实现为准。

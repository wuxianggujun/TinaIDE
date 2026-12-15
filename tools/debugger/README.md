# Android 原生调试组件

为 TinaIDE 的 native 调试构建独立 LLDB 21.1.8；无需 PRoot、Linux rootfs 或 Python。App 首次调试时从 APK 校验并解压本组件，编译器和 sysroot 仍使用当前选择。调试器统一使用本组件，以保证私有目录启动、符号和管道完成标记的适配一致。

## 重建

依赖 Python 3.11+、CMake、Ninja、host C/C++ 编译器及 Android NDK `29.0.14206865`。所有产物写入仓库 `build/`。以下为 Linux 示例；Windows 传入实际 CMake、Ninja、host GCC/Clang 路径，host 工具目录中的可执行文件自动加 `.exe`。

```bash
python3 tools/cmake/install_host.py
python3 tools/debugger/download_sources.py
python3 tools/debugger/build_host_tools.py \
  --source build/debugger/source/llvm-project-21.1.8.src \
  --build-dir build/debugger/host --ninja /usr/bin/ninja \
  --cc /usr/bin/gcc --cxx /usr/bin/g++ --jobs 3
python3 tools/debugger/build_android.py \
  --source build/debugger/source/llvm-project-21.1.8.src \
  --ndk "$ANDROID_HOME/ndk/29.0.14206865" --abi arm64-v8a \
  --host-tools build/debugger/host/bin --ninja /usr/bin/ninja \
  --build-dir build/debugger/android-arm64 --install-dir build/debugger/install/arm64 --jobs 3
python3 tools/debugger/package_android.py \
  --abi arm64-v8a --install-dir build/debugger/install/arm64
```

对 x86_64 使用 `--abi x86_64`，并分别指定独立的 Android build/install 目录。host TableGen 可复用。`build_android.py` 自动应用 `prepare_sources.py` 的 Android launcher、符号地址和管道提示符适配；不要直接复制 NDK 的静态 `lldb-server`，它不能作为动态 PIE 交给系统 linker 执行。`TINAIDE_LLDB_PIPE_MODE=1` 仅让命令解释器在管道上输出完成标记，不改变被调试程序的标准输入输出。

打包检查 ELF 类型、ABI、program headers、16 KB 对齐、Clang headers 与许可全文。输出位于 `app/src/{arm64,x86_64}/assets/native-debugger/`；归档使用 Git LFS，`current.properties` 固定 SHA-256。CI 工作流 `.github/workflows/native-debugger-build.yml` 构建两个 ABI，上传独立 artifacts，不发布正式版本。

## 检查与设备验收

```bash
python3 -m unittest discover -s tools/debugger -p 'test_*.py'
python3 -m unittest discover -s tools/cmake -p 'test_restore_assets.py'
./gradlew :core:debug:testDebugUnitTest --no-daemon --console=plain
python3 tools/debugger/device_smoke.py \
  --serial DEVICE_SERIAL --ndk "$ANDROID_HOME/ndk/29.0.14206865" \
  --install-dir build/debugger/install/arm64
```

在 App UID 下执行内置 Android LLDB，验证 `main` 与源码行断点、调用栈、局部变量、`next`、`step`、`finish`、继续退出、SIGINT 暂停、停止与重新启动；使用 `-g -O0` 的 Android PIE 示例。`run-as` 的 UID 相同，但其进程可能没有 zygote 继承的 seccomp，仍须执行下方真实 App 会话测试。仅桌面 LLDB 远程连接成功也不算 App 客户端验收。设备系统可能限制 `ptrace`，设备记录需写明 ABI、API、页大小和实际通过项；未连接的真机不能计为通过。

加 `--cxx` 验证带用户类型和重载运算符的 C++ 示例；`--native-library-dir` 传入已安装 App 的 nativeLibraryDir，覆盖 TinaExec preload。脚本通过 ASCII 编码传输压缩夹具，避免部分 Windows ADB 在 `0x1a` 处截断二进制输入；调试信息使用设备侧编译目录，保留带空格的完整源码路径。

App 会话层另有 `NativeDebugSessionSmokeTest`：在独立测试包中传入脚本结果的 `remoteDirectory`，通过 `nativeDebugDirectory` instrumentation 参数运行。它使用 APK 内的真实归档、默认 native factory 和会话服务，覆盖首次解压、断点、变量、完整源码路径、表达式、暂停、停止、重新启动和退出码。输入程序由 NDK 预编译；测试仅提供独立 PATH 目录，不安装编译器或 Linux rootfs，因此不代替完整的编译链路验收。

使用以下构建命令生成独立包 `com.wuxianggujun.tinaide.nativedebugtest` 及其测试 APK。测试只接受该包名，避免覆盖用户正在使用的 TinaIDE；普通构建不应用此 init script。

先确保 `cmake --version` 显示仓库要求的版本（当前 4.5.1）。Windows 上 `install_host.py` 下载的 CMake 位于 `build/cmake/host/cmake-4.5.1-windows-x86_64/bin`，需将此目录和 Ninja 所在目录加入当前构建进程的 `PATH`；只有磁盘上存在该目录，AGP 仍可能报告找不到 CMake。

```bash
./gradlew :app:assembleX86_64Debug :app:assembleX86_64DebugAndroidTest \
  -Ptina.devAbi=x86_64 -Ptina.buildProotFromSource=false \
  -I tools/testing/native-debug-test-app.init.gradle \
  --max-workers=1 --no-parallel --no-daemon --console=plain
```

ARM64 真机改用 `:app:assembleArm64Debug :app:assembleArm64DebugAndroidTest -Ptina.devAbi=arm64`，其余参数相同。普通主包与独立测试包的输出文件名可能相同，应在测试构建前保存已交付的主包；安装前核对 APK 的 applicationId。

安装这两个 APK 后，先对独立包运行 `device_smoke.py --package com.wuxianggujun.tinaide.nativedebugtest`。然后把其 `remoteDirectory` 传入以下命令；运行前用 `adb shell pm list instrumentation` 核对测试 runner。

```bash
adb -s DEVICE_SERIAL shell pm disable-user --user 0 \
  com.wuxianggujun.tinaide.nativedebugtest/com.wuxianggujun.tinaide.ui.activity.CrashActivity
adb -s DEVICE_SERIAL shell am instrument -w -r \
  -e class com.wuxianggujun.tinaide.core.debug.NativeDebugSessionSmokeTest \
  -e nativeDebugDirectory REMOTE_DIRECTORY \
  com.wuxianggujun.tinaide.nativedebugtest.test/androidx.test.runner.AndroidJUnitRunner
```

仅对独立测试包禁用崩溃页面，防止测试失败自动打开 Activity；不对用户主包应用此设置。vcpkg 首次解压与复用测试可单独用 `-e class com.wuxianggujun.tinaide.core.compile.VcpkgBundledRuntimeSmokeTest` 运行，不需要 `nativeDebugDirectory`。它核验内置 ports、预编译 CLI 哈希、二次准备的复用行为和 `vcpkg version`；阶段日志为 `cache/vcpkg-bundled-runtime-stages.log`，CLI 输出为 `cache/vcpkg-bundled-runtime-smoke.log`。

验收须确认每个测试完成、无失败且 runner 输出 `OK`；`adb` 的退出码为 0 不能排除 `Process crashed`。测试脚本和日志放在仓库 `build/debugger/`，设备临时目录使用本任务专属名称；不旋转设备、不抢前台、不停止其他应用，也不修改分辨率。Python、Kotlin、文档和中英文资源均使用 UTF-8。

来源与分发记录见 [许可说明](../../docs/licensing/native-debugger-runtime-review.md)。

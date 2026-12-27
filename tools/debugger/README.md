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
  -Ptina.devAbi=x86_64 -Ptina.buildProotFromSource=true \
  -I tools/testing/native-debug-test-app.init.gradle \
  --max-workers=1 --no-parallel --no-daemon --console=plain
```

ARM64 真机改用 `:app:assembleArm64Debug :app:assembleArm64DebugAndroidTest -Ptina.devAbi=arm64`，其余参数相同。普通主包与独立测试包的输出文件名可能相同，应在测试构建前保存已交付的主包；安装前核对 APK 的 applicationId。

安装这两个 APK 后，先对独立包运行本版本的 `device_smoke.py --package com.wuxianggujun.tinaide.nativedebugtest`，生成带 `--input` 和 `--signal` 分支的 C 示例。只验证 APK 自带的 LLDB 时，可用下面的命令只传输源码和示例程序，省去额外部署一份 LLDB。输出的 `verified` 为空，实际调试结果由后续仪器测试给出。

```bash
python3 tools/debugger/device_smoke.py --serial DEVICE_SERIAL \
  --package com.wuxianggujun.tinaide.nativedebugtest \
  --ndk "$ANDROID_HOME/ndk/29.0.14206865" --fixture-only
```

把结果中的 `remoteDirectory` 传入以下命令。运行前用 `adb shell pm list instrumentation` 核对测试 runner。

```bash
adb -s DEVICE_SERIAL shell pm disable-user --user 0 \
  com.wuxianggujun.tinaide.nativedebugtest/com.wuxianggujun.tinaide.ui.activity.CrashActivity
adb -s DEVICE_SERIAL shell am instrument -w -r \
  -e class com.wuxianggujun.tinaide.core.debug.NativeDebugSessionSmokeTest \
  -e nativeDebugDirectory REMOTE_DIRECTORY \
  com.wuxianggujun.tinaide.nativedebugtest.test/com.wuxianggujun.tinaide.testing.TinaAndroidJUnitRunner
```

仅对独立测试包禁用崩溃页面，防止测试失败自动打开 Activity；不对用户主包应用此设置。vcpkg 首次解压与复用测试可单独用 `-e class com.wuxianggujun.tinaide.core.compile.VcpkgBundledRuntimeSmokeTest` 运行，不需要 `nativeDebugDirectory`。它核验内置 ports、预编译 CLI 哈希、二次准备的复用行为和 `vcpkg version`；阶段日志为 `cache/vcpkg-bundled-runtime-stages.log`，CLI 输出为 `cache/vcpkg-bundled-runtime-smoke.log`。

验收须确认每个测试完成、无失败且 runner 输出 `OK`；`adb` 的退出码为 0 不能排除 `Process crashed`。测试脚本和日志放在仓库 `build/debugger/`，设备临时目录使用本任务专属名称；不旋转设备、不抢前台、不停止其他应用，也不修改分辨率。Python、Kotlin、文档和中英文资源均使用 UTF-8。

### Ubuntu 编译和交互式调试

使用与设备 ABI 相符的独立调试测试包，在其私有目录 `cache/tina-ubuntu-base-amd64` 或 `cache/tina-ubuntu-base-arm64` 准备 Ubuntu Base 24.04.4。完整测试还需要 guest Clang、LLDB、CMake、Make、链接器及 C 开发文件。保持测试包内的 Linux 配置列表为空。用例临时登记测试目录并在结束后移除该配置，不会给测试目录写入 bootstrap 完成标记。

准备好上述两个 APK、C 示例和 Ubuntu 目录后，可以串行运行原生会话、无 rootfs 的 PRoot 子进程和下列六项 Ubuntu 检查。

```bash
python3 tools/testing/run_debugger_regression.py --serial DEVICE_SERIAL \
  --native-directory REMOTE_DIRECTORY --ubuntu
```

仅测原生时省略 `--ubuntu`，仅测 PRoot 时省略 `--native-directory REMOTE_DIRECTORY`。对于尚未安装编译工具的纯净 Ubuntu Base，用 `--ubuntu-base` 替换 `--ubuntu`。该模式运行无 rootfs 的 PRoot shell，检查 Ubuntu shell 和 APT 可用、LLDB 缺失，并验证取消、超时及交互停止后的进程回收。装有 LLDB 的镜像应使用完整工具链模式。

脚本只调用独立测试包，每项最多 60 秒，逐项日志位于 `app/build/reports/debugger/`。跳过、超时或缺少开始和完成状态均视为失败。x86_64 / 16 KiB 下仍运行所选的原生调试和无 rootfs 的 PRoot shell，两个 Ubuntu 模式都只检查不兼容镜像被拒绝。

脚本默认传入 `-e tina.lightweightApplication true`，复用测试 runner 跳过宿主的 `Application.onCreate`，避免在负载较高时因启动超时而无法进入用例。测试仍在 Android 应用进程中使用真实 APK 和工具链。要同时验证宿主初始化，加 `--full-startup`。若还未输出用例开始状态就出现 `Process crashed`，可用 `adb -s DEVICE_SERIAL shell dumpsys activity exit-info com.wuxianggujun.tinaide.nativedebugtest` 核对系统记录的退出原因。

保持默认的源码构建，确认 `external/termux-proot` 包含 `dup2(fd, fd)` 兼容修复。旧预编译 PRoot 在 x86_64 应用进程中可能让 LLDB 启动目标时报 `dup2 failed: Invalid argument`。这时应先检查下面的第二个用例和实际打包的 PRoot 版本。

```bash
runner=com.wuxianggujun.tinaide.nativedebugtest.test/com.wuxianggujun.tinaide.testing.TinaAndroidJUnitRunner
suite=com.wuxianggujun.tinaide.core.proot.PRootRuntimeSmokeTest
adb -s DEVICE_SERIAL shell am instrument -w -e ubuntuTools true -e class "${suite}#ubuntuBaseChecksRunInApplicationProcess" "$runner"
adb -s DEVICE_SERIAL shell am instrument -w -e ubuntuTools true -e class "${suite}#guestDup2PreservesDescriptorSemantics" "$runner"
adb -s DEVICE_SERIAL shell am instrument -w -e ubuntuTools true -e class "${suite}#guestClangAndLldbCompileBreakInspectAndExit" "$runner"
adb -s DEVICE_SERIAL shell am instrument -w -e ubuntuTools true -e class "${suite}#guestLldbRetainsSignalStackAfterExit" "$runner"
adb -s DEVICE_SERIAL shell am instrument -w -e ubuntuTools true -e class "${suite}#guestToolchainChecksCompileRunAndBreakWithoutChangingInstallation" "$runner"
adb -s DEVICE_SERIAL shell am instrument -w -e ubuntuTools true -e class "${suite}#guestCancellationAndTimeoutReapShellAndChild" "$runner"
```

1. 检查 shell、APT 和 LLDB 启动。在 16 KiB 页的 x86_64 设备上，当前 amd64 镜像应被兼容性检查拒绝，此时只运行第一项。
2. 通过 guest Clang 编译小程序，检查 `dup2` 传入相同和不同描述符时的返回值、`FD_CLOEXEC` 标志，以及无效描述符的 `EBADF` 错误。
3. 在含空格的目录执行 CMake 配置和构建，直接运行应退出 42。再通过 `DebugSessionService` 带参数和环境变量启动，检查入口暂停、单步跳过、源码断点、错误表达式后的指针读取与赋值。原生调用者栈帧和 Ubuntu 断点共用 259 项数组样例，分别检查下一页、末页、旧页请求失效、修改 `samples[258]` 后保留末页和回到首页。通过输入管道发送一行和 EOF，最后确认退出码为 43，控制台没有调试器回执或环境设置回显。
4. 编译调用 `raise(SIGABRT)` 的独立样例。原生会话测试也有相同检查。允许系统信号处理期间多次暂停，验证目标退出后仍能从原线程的栈中找到带完整源码路径的 `main`。LLDB 只返回对应数字时，分别记录暂停信号和退出码。仅测试程序自动继续，应用中仍由用户决定是否继续。
5. 确认设置页使用的正式入口拒绝未安装的测试目录。随后通过仅对独立测试包开放的 Debug 入口，在 55 秒内运行同一套九项检查，核对进度顺序、全部通过、样例目录清理和安装状态不变。
6. 让 Ubuntu shell 启动一个 12 秒的子进程。分别取消协程、触发命令超时和停止交互式会话，检查 PRoot、shell 与子进程都已退出，随后仍能正常执行新命令。源码构建的 Android PRoot 通过 `SIGTERM` 通知启用了 `--kill-on-exit` 的会话退出，随后由事件循环清理其余进程。

调试输出保存在独立包的 `cache/guest-debug-session-smoke.log` 和 `cache/guest-debug-signal-smoke.log`。检查 runner 的每项结果，排除假设跳过。单独运行 `lldb --version` 或 `run-as` 下的批处理无法覆盖这些步骤。

来源与分发记录见 [许可说明](../../docs/licensing/native-debugger-runtime-review.md)。

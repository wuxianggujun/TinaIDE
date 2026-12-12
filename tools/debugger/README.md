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

在 App UID 下执行内置 Android LLDB，验证 `main` 与源码行断点、调用栈、局部变量、`next`、`step`、`finish`、继续退出、SIGINT 暂停、停止与重新启动；使用 `-g -O0` 的 Android PIE 示例。仅桌面 LLDB 远程连接成功不算 App 客户端验收。设备系统可能限制 `ptrace`，设备记录需写明 ABI、API、页大小和实际通过项；未连接的真机不能计为通过。

测试脚本和日志放在仓库 `build/debugger/`，设备临时目录使用本任务专属名称；不旋转设备、不抢前台、不停止其他应用，也不修改分辨率。Python、Kotlin、文档和中英文资源均使用 UTF-8。

来源与分发记录见 [许可说明](../../docs/licensing/native-debugger-runtime-review.md)。

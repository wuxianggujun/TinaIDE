# 2026-12-23 · OpenBLAS 0.3.34 Android 原生构建验收

设备：PMS110，Android 17 / API 37，arm64-v8a。使用 TinaIDE 内置 vcpkg 快照
`bdadb1e1a5feceeaf1040dbdd5180dce2ecad61d`、tina-toolchain 0.2.4、NDK r27c sysroot，
目标 `aarch64-linux-android28`。独立工程只依赖 `openblas`，使用默认 features。

## 从原始错误到可运行程序

1. 旧配置下复现 `vcpkg_copy_tools.cmake:36` 报 `Couldn't find tool "getarch"`。此时库已经编完，失败在收集工具阶段。
   host 和 target 均为 `arm64-tina-android`；显式指定 `CMAKE_SYSTEM_NAME` 却使 CMake 走交叉编译分支。
   同时，工具链为普通探测默认生成静态库，OpenBLAS 的两个 `try_compile(COPY_FILE ...)` 需要生成可执行文件。
2. 在生成的 triplet 中按 `PORT` 设置本机可执行探测。内置 `scripts/ports.cmake` 在加载 triplet 后才初始化
   `HOST_TRIPLET`，不要在该处用它做判断。Debug、Release 都得到 `GETARCH_RESULT=TRUE` 和 `GETARCH2_RESULT=TRUE`。
3. 安装成功后复现 `cblas.h: unknown type name 'cpu_set_t'`。Bionic 在首个系统头解析时确定 GNU 扩展是否可用。
   在 C 目标上预定义 `_GNU_SOURCE` 的对照组可运行。正式方案通过 `CMAKE_PROJECT_OpenBLAS_INCLUDE` 延迟设置库的
   `INTERFACE_COMPILE_DEFINITIONS`，并补齐生成的 `openblas.pc`，保留 port 原有的 `CMAKE_PROJECT_INCLUDE`。
   额外脚本的内容参与 OpenBLAS 的 vcpkg 包 ABI，已在 `vcpkg_abi_info.txt` 核实。

## ARM64 原生工具验收

在应用 UID 的独立目录中运行随包 CLI、CMake、Ninja 和 Clang，复用通过 port SHA-512 校验的源码归档。
下列各消费工程都先包含 `stdio.h`，再包含 `cblas.h`，没有手工添加宏、包含路径或 `-lm`。

| 检查 | 结果 |
| --- | --- |
| 从源码安装 Debug 和 Release | 约 1.5 分钟，两个探测工具均可执行，`getarch 0` 报告 `CORE=ARMV8` |
| 再次安装同一清单 | 命中已安装库，未重新构建 |
| Release，`OpenBLAS::OpenBLAS` | `cblas_dgemm` 输出 `C=19,22,43,50`，退出码 0 |
| Debug，`PkgConfig::Blas` | 通过 `pkg_check_modules(Blas REQUIRED IMPORTED_TARGET openblas)`，结果相同 |
| 共享目录布局 | 独立复制安装树并改名为 `arm64-android`，关闭清单模式后链接运行，结果相同；未写入设备共享库 |

## 本地回归

`VcpkgCMakeIntegrationTest` 14 项、`NativeCMakeBuildExecutorConfigTest` 34 项、`BuildProcessRunnerTest` 18 项、
`VcpkgToolScriptsTest` 7 项，合计 73 项通过，未跳过。宿主 CMake 4.5.1 分别执行两个 ABI 的生成脚本，
确认主机 triplet 尚未初始化时，OpenBLAS 已选用可执行探测，`fmt` 保留默认静态探测。
将原始 245 行日志传给编译后的 `failureSummary` 得到 3 行、258 个字符，包含出错位置、工具名和缺失路径。
随包 curl 8.23.0 支持 `--no-progress-meter`；本次没有重新通过镜像下载源码。

## 复测

在清单项目中添加 `openblas` 并安装。使用 `find_package(OpenBLAS CONFIG REQUIRED)` 和
`target_link_libraries(blas_probe PRIVATE OpenBLAS::OpenBLAS)`。参考
[设备夹具](../../app/src/androidTest/java/com/wuxianggujun/tinaide/core/compile/VcpkgAcceptanceDeviceTest.kt)。
安装签名匹配的 Debug 和 AndroidTest APK 后，选定目标设备再执行：

```bash
adb shell am instrument -w -r \
  -e class 'com.wuxianggujun.tinaide.core.compile.VcpkgAcceptanceDeviceTest#openBlasInstallsAndMultipliesMatrices' \
  -e vcpkgPort openblas \
  com.wuxianggujun.tinaide.test/androidx.test.runner.AndroidJUnitRunner
```

短测默认 50 秒，外层限时 60 秒。冷构建可能超过该窗口，先在夹具项目中单独完成长耗时的依赖安装。
本次没有覆盖其他 OpenBLAS 版本、扩展 features、x86_64 实机或 Release/R8 应用。

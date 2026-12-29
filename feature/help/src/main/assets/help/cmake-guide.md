# CMake 配置速查

动手学习见 [CMake 目标与库](../tutorial-course/cmake-practice.md)，以下只保留常用写法。

内置 CMake 为 **4.5.1**，可使用 CMake 4.x 功能。`cmake_minimum_required` 声明的是项目最低版本，不必为了使用新版工具而全部改成 4.x。CMake 4.x 已移除低于 3.5 的策略兼容；遇到该错误时应更新项目或依赖的最低版本与策略，不能只看项目最初由哪个 CMake 版本生成。

工具链只保留一套完整的内置 CMake，包含 CTest、CPack、Modules 和许可证。旧基础包中的重复 CMake 已移除；升级后工具链会重新准备，原有项目源码不会被清理。资源仍随 APK 提供，可离线解包；把解包延迟到使用时只会减少初始解压占用，要缩小 APK 则需要把可选资源改成独立下载或离线导入。

```cmake
cmake_minimum_required(VERSION 3.22)
project(native_lab LANGUAGES CXX)
add_executable(native_lab main.cpp)
target_compile_features(native_lab PRIVATE cxx_std_17)
```

源文件名应与磁盘一致。新增实现显式列入目标；优先目标级配置，不用全局标志影响每个依赖。

```cmake
add_library(pricing STATIC pricing.cpp)
target_include_directories(pricing PUBLIC "${CMAKE_CURRENT_SOURCE_DIR}/include")
target_link_libraries(native_lab PRIVATE pricing)
```

PRIVATE 只影响自身，PUBLIC 也传给使用者，INTERFACE 仅传给使用者。只有存在 `include/` 目录和对应头文件时才使用示例路径。

## 三个阶段

| 阶段 | CMake 在做什么 | 重点看什么 |
| --- | --- | --- |
| 配置 configure | 读取 `CMakeLists.txt`，发现工具和依赖，生成构建规则 | 第一个 CMake 错误、包名、目标名、toolchain/sysroot |
| 构建 build | 编译源文件并链接目标 | 第一条编译器错误、未解析符号、ABI |
| 运行 run | 启动选定的可执行目标或图形宿主 | 运行 target、工作目录、资源和退出码 |

构建日志是本次构建的事实来源；语言服务的红线可能滞后，旧终端输出也不能证明最新代码已经构建成功。

## CMake 工具升级或缓存异常

升级内置工具、切换 ABI、修改 `CMakeLists.txt` 或看到配置结果明显像旧项目时，按下面顺序处理：

1. 保存所有源码，确认运行配置使用 **原生 CMake**，并选中了正确的 `native_lab` 或图形目标。
2. 从顶栏 **CMake 工具 → 重新配置**，等待 configure 完成后再 Build。
3. 如果仍复用旧工具、旧编译器或旧包路径，使用 **清空并重新配置**；这只清理构建缓存，不删除项目源码。
4. 查看构建日志中的第一条有效错误，再决定是修复 CMake、安装依赖，还是处理源码/链接错误。
5. 不要手工编辑 `CMakeCache.txt`，也不要为了一个缓存问题卸载应用、删除整个项目或复制电脑上的库。

## 第三方库

在市场给当前项目添加 `fmt`，安装后：

```cmake
find_package(fmt CONFIG REQUIRED)
target_link_libraries(native_lab PRIVATE fmt::fmt)
```

完整流程见 [vcpkg 实践](vcpkg-guide.md)。工具、源码和安装路径由 TinaIDE 提供；不手填 `CMAKE_TOOLCHAIN_FILE`、旧 `TINA_VCPKG_ROOT` 或电脑 sysroot。系统线程用 `find_package(Threads REQUIRED)` 与 `Threads::Threads`，不照搬桌面 Linux 的 `-lpthread`。

## 排错矩阵

| 现象 | 先确认 | 修复方向 |
| --- | --- | --- |
| 最低版本或 policy 兼容错误 | `cmake_minimum_required` 和报错对应的依赖 | 更新项目/依赖的最低版本和 policy，保持明确的兼容边界 |
| `Could not find ...Config.cmake` | 当前项目、ABI、安装状态、包的 config 名 | 在市场为当前项目安装依赖，再使用上游规定的 `find_package` 名 |
| 找不到头文件 | 头文件是否存在、目标 include 路径是否正确 | 修正 `target_include_directories` 或依赖 target，不加全局路径 |
| Android 原生构建报 `unable to find library -lpthreads` | 检查项目和依赖是否显式链接了 `pthreads` 或 `pthread`，以及项目设置中的 `LDFLAGS`、`LDLIBS` | Android 的 libc 已提供线程函数。移除手写的线程库参数，使用 `Threads::Threads`，重新配置并构建 |
| `undefined reference` | 实现文件是否加入目标、库是否链接、声明定义是否一致 | 修正 `add_library` / `add_executable` 和 `target_link_libraries` |
| 改了 CMake 但像没生效 | 文件是否保存、目标是否正确、缓存是否过期 | 重新配置；必要时清空并重新配置 |
| Ninja/命令执行权限错误 | 使用的工具是否来自应用工具链、构建目录是否为项目受控目录 | 重新配置并重试，不把电脑工具路径写入项目 |
| 图形程序启动后立即退出 | 宿主类型、入口、资源路径、运行日志 | 使用匹配的 SDL/raylib 模板和目标，查看程序退出码 |

CMake 4.x 不再为低于 3.5 的策略提供兼容模式。遇到最低版本过旧的错误时，应更新项目或依赖的最低版本声明并处理相关 policy；不要只把版本号随意改成 4.x。修复后应重新 Build，再 Run；不要只看到编辑器诊断消失就判定通过。

## 继续学习

- [多文件实践](../tutorial-course/cpp-functions.md)
- [CMake 实践](../tutorial-course/cmake-practice.md)
- [构建速查](build-project.md)

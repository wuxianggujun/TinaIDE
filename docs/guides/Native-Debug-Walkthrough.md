# 在 Android 上用断点找回 0.5

运行一个 C++ 平均数函数，程序正常退出，却把 7 和 8 的平均数打印成了 `7.0`。跟着下面的步骤，在返回前检查变量，再只改一个字面量验证原因。

[完整示例工程](../examples/android-cmake-debug/) · [应用内调试指南](../../feature/help/src/main/assets/help/debug-guide.md) · [实录环境与验证范围](../testing/promo-native-debugger-2026-12-14.md)

## 1. 准备好本机环境

安装[适合设备架构的 APK](https://github.com/wuxianggujun/TinaIDE/releases)。首次启动会校验并解压 Android 系统库和 Clang 工具链。点安装页左上角的日志图标，可查看正在处理的归档、校验和解压进度。完成本例无需另装 Ubuntu。

![安装日志中显示 LLVM 与 CMake 归档的校验、解压进度和完成记录](../../image/installation-log.jpg)

以后可以从 **我的 → 设置 → 关于 → 诊断与调试 → 安装日志** 返回这里。旧版没有留下历史记录时，页面会自动检查当前环境。点 **检查环境** 可以重新读取状态和版本。检查结果只反映当前状态，无法补回过去每一步的记录。

## 2. 建一个能复现问题的项目

**直接导入示例**。下载 [Average-start.zip](../examples/Average-start.zip)，在 **项目 → ＋ → 从本地导入** 选好保存位置，再点 **选择压缩包**。从列表打开 `Average-start`，选 **Debug** 和目标 `Average`，可以直接跳到第 3 步。另有[修正版和导入说明](../examples/android-cmake-debug/)。

下面是 Pixel 7 竖屏上的导入过程。如果「最近」里没有刚下载的文件，打开系统文件选择器的侧栏，进入下载目录。

| 点 ＋，选「从本地导入」 | 选好位置后点「选择压缩包」 | 在文件选择器中点 Average-start.zip |
| --- | --- | --- |
| ![Pixel 7 项目页上的导入菜单](../../image/phone-imports.jpg) | ![导入到应用私有目录](../../image/phone-archive.jpg) | ![系统文件选择器列出两个 ZIP](../../image/phone-files.jpg) |

想保留原始代码做对照，可以再导入 [Average-fixed.zip](../examples/Average-fixed.zip)。[两份项目会分别列出](../../image/zip-list.jpg)，第一次打开前，卡片可能还没有 CMake 标签。两个项目的可执行目标都叫 `Average`，调试前先核对文件树顶部的项目名。

**跟着视频手动新建**

在 **项目 → ＋** 选择 **CMake Executable**，项目名填 `Average`，构建类型选 **Debug**。使用默认原生工具链和 Android sysroot。这个例子只用标准库。若按片中操作勾选 **使用内置 vcpkg**，保留向导生成的 `{ "dependencies": [] }` 即可。有关后续实际添加库的联网范围，见 [vcpkg 说明](../vcpkg.md)。

把下面的代码放进 `src/main.cpp`。如果直接导入了[仓库工程](../examples/android-cmake-debug/)，把第 4 行的 `2.0` 暂时改成 `2` 就能得到相同起点。

```cpp
#include <cstdio>

double average(int a, int b) {
    double result = (a + b) / 2;
    return result;
}

int main() {
    int a = 7;
    int b = 8;
    double value = average(a, b);
    std::printf("Average: %.1f\n", value);
    return 0;
}
```

![文件树在左侧，编辑器打开 main.cpp，顶部选择 Debug](../../image/code-editor.jpg)

## 3. 先运行，确认问题出现在哪一步

点 **运行**，在 **构建日志** 确认编译和链接成功。若构建失败，先看第一条相关错误。轻点带有可识别项目路径和行号的编译诊断，可以跳到对应源码。

![构建日志显示 CMake 配置、生成和链接 Average 的过程](../../image/build-log.jpg)

本例的 **运行输出** 显示 `Average: 7.0`，退出码为 0。退出码说明程序正常结束，接下来要检查计算结果。

## 4. 到返回语句看变量

1. 点 `return result;` 左边的行号。按上面的排版，它在第 5 行。把断点放在赋值之后，停下时变量已经有值。
2. 点 **运行** 右侧的 **调试**。窄窗口长按 **运行**，从[手机上的运行菜单](../../image/phone-debug-menu.jpg)选 **调试**。首次使用会校验并解压 APK 内置的 LLDB。
3. 先停在 `main` 时点 **继续**。看到 `main.cpp:5` 和当前行高亮后，打开 **变量**，滚动查看 `a = 7`、`b = 8` 和 `result = 7`。
4. 打开 **调用栈**，查看 `average` 和调用它的 `main`。切换栈帧可查看相应位置和变量。点 **单步跳出** 可以返回调用方。继续执行到结束，或先停止再修改代码。

| 暂停时的变量 | 从调用栈找到调用方 |
| --- | --- |
| ![传入 average 的参数](../../image/debugger.jpg) | ![average 和 main 对应的栈帧](../../image/call-stack.jpg) |

## 5. 改完后在同一位置复查

`a` 和 `b` 都是 `int`。`(a + b) / 2` 先做整数除法，`15 / 2` 得到 `7`，赋给 `double` 后只能得到 `7.0`。让除数参与浮点运算即可。

```diff
-    double result = (a + b) / 2;
+    double result = (a + b) / 2.0;
```

保存并重新运行，再次调试到相同断点。下面是两次运行和两次暂停时的实录局部。

| 检查位置 | 修改前 | 修改后 |
| --- | --- | --- |
| 运行输出 | ![Average: 7.0，退出码 0](../../image/run-before.jpg) | ![Average: 7.5，退出码 0](../../image/run-output.jpg) |
| 返回前的局部变量 | ![result 等于 7](../../image/result-before.jpg) | ![result 等于 7.5](../../image/result-after.jpg) |

直接导入修正版时，可以对照下图检查项目名、除数和断点。右侧是 `Average-fixed`，第 4 行使用 `2.0`，变量面板在 `main.cpp:5` 显示 `result = 7.5`。

![导入 Average-fixed.zip 后，LLDB 在返回前显示 result 为 7.5](../../image/zip-fixed-result.jpg)

想再做个实验？把第 4 行改成 `double result = static_cast<double>((a + b) / 2);`，看转换发生在除法之前还是之后。这个例子用小整数演示除法，若输入可能接近 `int` 的上限，还要在相加前扩大运算类型，避免整数加法溢出。

## 6. 在手机和平板上使用文件树

在 [Pixel 7 竖屏工作区](../../image/phone-editor.jpg)中，点左上角菜单打开[文件抽屉](../../image/phone-drawer.jpg)。下方平板截图来自独立的 Pixel Tablet 模拟器。两台设备都打开了同一份 `Average-fixed` 示例。

进入 **我的 → 设置 → 外观 → 平板侧边栏位置** 选择 **右侧**。窗口宽度达到 600 dp 时，侧边栏会停靠在编辑器一侧，默认在左。菜单按钮可收起和展开。分屏缩窄到 600 dp 以下后，从左侧滑出抽屉。

| 选择停靠位置 | 回到项目后运行与调试并排显示 |
| --- | --- |
| ![Pixel Tablet 的侧边栏位置选择框](../../image/sidebar-settings.jpg) | ![Pixel Tablet 上文件树靠右，运行在调试左边](../../image/tablet-right.jpg) |

![Pixel Tablet 右侧文件树展开，LLDB 停在第 5 行，result 为 7.5](../../image/tablet-debugger.jpg)

点 **继续** 后，查看[平板上的调试控制台](../../image/tablet-exit.jpg)，程序打印 `Average: 7.5` 并返回 0。

## 7. 选对日志

| 现象 | 查看位置 | 优先检查 |
| --- | --- | --- |
| 首次安装卡住 | 安装页日志图标，或设置中的安装日志 | 停在校验还是解压，是否有空间或归档错误 |
| 配置、编译、链接失败 | 工作区底部的构建日志 | 目标、构建类型和第一条有效错误 |
| LLDB 启动失败、断点未命中 | 调试面板的控制台 | 调试器启动信息、断点位置、是否保留调试符号 |
| 想看 `printf` 或输入内容 | 正常运行后的运行输出 | 本次程序输出与退出码 |

前三类日志共用只读编辑器，可搜索、切换换行和选择复制。向上翻阅时可暂停跟随输出。调试结束后仍可查看控制台，直到清空、开启新会话或切换项目。普通程序的输入输出由交互终端处理。

![调试结束后的控制台仍保留退出状态](../../image/debug-console.jpg)

若局部变量被优化掉，检查 Debug 构建是否保留 `-g`，自定义配置可优先用 `-O0` 并避免剥离符号。不同系统对进程调试的限制可能不同。若问题是代码补全或诊断，转到 [LSP 排障指南](LSP-Debug-Guide.md)。

# vcpkg x86_64 模拟器验收（2026-12-21）

## 设备与环境

- 设备：Android 15 / API 35 模拟器 `emulator-5584`，`sdk_gphone16k_x86_64`，实际页大小 16384。
- 应用：`com.wuxianggujun.tinaide`，x86_64 Debug，`0.19.19`；测试代码位于 `dev` 的 `9f52bdf8b`。
- 该模拟器镜像的 ART、bionic 不稳定时会崩溃（`libart` verifier SIGSEGV、`system_server` SIGSEGV、toybox `grep` 在 `regexec` 中 SIGSEGV）。测试期间通过 `adb root` 设置 `dalvik.vm.usejit=false` 并重启 framework；重新启用 JIT 后该镜像再次出现 `system_server` 崩溃，因此本轮结束时模拟器保持 JIT 关闭。

## 已验证

| 用例 | 结果 |
| --- | --- |
| `VcpkgLauncherDeviceTest`：app 域内直接运行随包 launcher（cmake/ninja），并验证 `zip` 运行期 helper 分发与 tina-exec 预加载恢复 | 通过 |
| `VcpkgAcceptanceDeviceTest configure`（fmt 12.2.1，删除 `vcpkg_installed` 后重建） | 通过；安装结束后 `.cache/vcpkg/archives` 写入 3 个缓存 zip，`Completed submission ... to 1 binary cache(s)` |
| 再次删除 `vcpkg_installed` 后 configure | 通过；`Restored 3 package(s) ... in 361 ms`（经 launcher 的 `unzip`） |
| `VcpkgAcceptanceDeviceTest build / run` | 通过；输出 `TinaIDE + vcpkg: 42` |
| 带 `builtin-baseline`（`bdadb1e1a5feceeaf1040dbdd5180dce2ecad61d`，即随包 ports 快照提交）的清单 configure | 通过；`VcpkgGitBootstrap` 的 `git init/config/fetch/reset` 与 vcpkg 的 promisor 懒加载（`git-remote-https`）均成功，`Restored 3 package(s)`；build / run 通过 |
| `VcpkgManagedDeviceTest` 阶段：`catalog`、`sources`、`runtime`、`configure`、`build`、`run` | 通过；`configure` 29.7s（含 fmt 安装与缓存提交） |
| 经 `wrappers/` 启动运行期 helper：`git --version`、`pkg-config --version`、`zip -v`、`unzip -v`、`curl --version` | 全部返回版本信息（git 2.56.1、pkg-config 0.29.2、zip 3.0、unzip 6.00、curl 8.23.0） |

## 未通过或未验证

- `VcpkgManagedDeviceTest repeat` 两次在模拟器内崩溃，logcat 显示为 ART verifier 在 `VcpkgRepository.read` 类校验期间于 `libart.so Class::FindClassMethod` 处 SIGSEGV，与业务分支无关；同提交下 `VcpkgAcceptanceDeviceTest` 的重复 configure 已覆盖相同语义。该阶段不计入通过。
- 清单 `builtin-baseline` 若指向比随包 ports 快照更新的提交，vcpkg 会报 `no version database entry for <port> at <version>`（这是 vcpkg 自身的版本库约束，随包快照提交为 `bdadb1e1a5feceeaf1040dbdd5180dce2ecad61d`）。
- 至本次验收结束，真机 PMS110 未出现在 `adb devices`，ARM64 真机与 4 KB 页设备未验证；X11、APT 等 PRoot 范围不在本轮覆盖内。


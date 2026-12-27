# TinaIDE 0.19.20 正式发布记录（2026-12-21）

## 发布链路

| 项目 | 值 |
| --- | --- |
| 版本 | `0.19.20` / 基础 versionCode `1922`；ARM64 APK `19222`，x86_64 APK `19221` |
| 发布候选提交 | `1e9ca4312f1e9381add742c5b850f452656d49d1`（dev，`release: prepare TinaIDE 0.19.20 (1922)`） |
| 发布 PR | #39 dev → main，合并提交 `912c925dfdb3eeae98d32e942db098e36d28643b`（2026-12-21T15:07:58Z） |
| 发布 Tag | `v0.19.20` → `912c925dfdb3eeae98d32e942db098e36d28643b`（annotated tag） |
| Release CI | https://github.com/wuxianggujun/TinaIDE/actions/runs/50830698732（success） |
| GitHub Release | https://github.com/wuxianggujun/TinaIDE/releases/tag/v0.19.20 |
| 同步 main → dev | PR #40，合并提交 `b59331a64a302c623a8b6222602304d25d294e87` |

## 发布产物

| 资产 | 大小（字节） | SHA-256 |
| --- | --- | --- |
| `TinaIDE-0.19.20-arm64-v8a.apk` | 203,887,773 | `e0ad36d0d769f8f49964977af1dd5c9b2d7cb0e29f60d76468307dffe2ef2afb` |
| `TinaIDE-0.19.20-x86_64.apk` | 204,379,465 | `81ab3c6fa89594a0afa6faad718088a4907fe2dbaa235ac78b107c53c10ba44f` |

两个 APK 由 `.github/workflows/release.yml` 在 `v0.19.20` Tag 上构建（指向 `origin/main` 的 `912c925df`），Release 未标记 draft/prerelease；构建通过 distribution policy、core regression、manifest 版本/ABI 校验与 vcpkg runtime / native libs 校验。

## 验证范围

- 单元测试：`:core:packages:testDebugUnitTest`、`:core:compile:testDebugUnitTest` 通过。
- x86_64 16 KB 模拟器（Android 15）：`VcpkgLauncherDeviceTest`、`VcpkgAcceptanceDeviceTest`（configure/build/run，含二进制缓存提交与恢复）、`builtin-baseline` 清单与 `VcpkgManagedDeviceTest` 的 catalog/sources/runtime/configure/build/run 阶段通过，详见 [vcpkg 模拟器验收](2026-12-21_vcpkg-emulator-acceptance.md)。
- 真机 PMS110（Android 17 / API 37，arm64-v8a，4 KB 页）：安装基于 `fbfb45bf2` 的 arm64 Debug `0.19.19`（versionCode 19212）后用户确认 vcpkg 安装功能正常；发布用 Release APK 未另行在真机安装验证。
- PR #39 的 static-check 通过（11m17s 与 23m17s 两次），main 提交 `912c925df` 的 push 检查通过。


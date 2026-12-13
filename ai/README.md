# TinaIDE AI

The AI chat, provider, search, speech, highlight and workspace source is maintained as ordinary Gradle subprojects in this repository and shares the TinaIDE build, versions, plugins and app lifecycle. The editor drawer and settings entry are assembled by the host; `:app` depends on `:ai:chat`.

## Source and licenses

The integrated chat source is based on RikkaHub commit `5dfce5cb1c3c8973d6f5174e30bf357a12faebe1`; its original copyright notices and AGPL-3.0-only license are retained in [LICENSE](LICENSE). TinaIDE’s own code remains GPL-3.0-or-later. Keep the two licenses intact and follow the corresponding-source obligations described in [NOTICE.md](../NOTICE.md) and the [license review](../docs/licensing/rikkahub-agpl-review.md).

The Kotlin Material Color Utilities source is retained with its Apache-2.0 license from `6fd88eb3e95ba1d457842e2a2bf847d06b3a018a`.

Some package names, database names, preference keys, backup prefixes and serialized type tags intentionally retain historical identifiers. Changing those would orphan existing local data; new user-facing identity should use TinaIDE AI.

## Modules

- `chat`: Compose chat/settings UI, persistence and host bridge.
- `providers`, `common`, `highlight`, `material3`, `search`, `speech`, `workspace`: supporting source libraries.
- `chat/tests`: offline resource and packaging contracts.

These are not a separate build or included build. Do not restore an AI launcher/application or copy the former app branding into the host.

## Verification

```powershell
./gradlew :ai:chat:testDebugUnitTest :app:compileArm64DebugKotlin --no-daemon --console=plain
py -3 -X utf8 -B tools/checks/check_distribution.py
py -3 -X utf8 -B tools/checks/check_embedded_resource_collisions.py
py -3 -X utf8 -B -m unittest discover -s tools/checks -p "test_*.py"
```

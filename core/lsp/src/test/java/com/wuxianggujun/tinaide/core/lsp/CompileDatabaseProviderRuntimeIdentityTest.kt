package com.wuxianggujun.tinaide.core.lsp

import android.content.Context
import com.google.common.truth.Truth.assertThat
import com.wuxianggujun.tinaide.core.config.ConfigManager
import com.wuxianggujun.tinaide.core.config.Prefs
import com.wuxianggujun.tinaide.core.ndk.AndroidSysrootManager
import com.wuxianggujun.tinaide.core.ndk.InstalledSysrootProfileConfig
import com.wuxianggujun.tinaide.core.ndk.InstalledToolchainConfig
import com.wuxianggujun.tinaide.core.ndk.SysrootProfileInfo
import com.wuxianggujun.tinaide.core.ndk.SysrootProfileType
import com.wuxianggujun.tinaide.core.ndk.ToolchainInfo
import com.wuxianggujun.tinaide.core.ndk.ToolchainType
import com.wuxianggujun.tinaide.project.CppStandard
import com.wuxianggujun.tinaide.project.ProjectBuildSystem
import com.wuxianggujun.tinaide.project.ProjectCppStandardResolver
import com.wuxianggujun.tinaide.project.ProjectMetadata
import com.wuxianggujun.tinaide.project.ProjectMetadataStore
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Properties
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CompileDatabaseProviderRuntimeIdentityTest {

    private lateinit var context: Context
    private lateinit var provider: CompileDatabaseProvider
    private lateinit var projectRoot: File

    @Before
    fun setUp() = runBlocking {
        context = RuntimeEnvironment.getApplication()
        File(context.filesDir, "toolchain-config.json").delete()
        File(context.filesDir, "toolchains").deleteRecursively()
        File(context.filesDir, "sysroot-profile-config.json").delete()
        File(context.filesDir, "android-sysroots").deleteRecursively()
        Prefs.initialize(context, ConfigManager(context))
        projectRoot = Files.createTempDirectory("compile-db-runtime-identity-").toFile().also { root ->
            File(root, "main.cpp").writeText("int main() { return 0; }\n")
            ProjectMetadataStore.write(
                root,
                ProjectMetadata(
                    id = "compile-db-runtime-identity",
                    displayName = "Compile DB Runtime Identity",
                    createdAt = 1L,
                    buildSystem = ProjectBuildSystem.CMAKE,
                    cppStandard = CppStandard.DEFAULT.name,
                    nativeApiLevel = 28,
                )
            )
        }
        provider = CompileDatabaseProvider(context)
    }

    @Test
    fun saveAndReattach_keepFormattedProjectDatabaseAndUseCurrentRuntimeForClangd() = runTest {
        configureToolchain("toolchain-a")
        configureSysroot("sysroot-a")
        val oldFiles = "/data/user/0/com.wuxianggujun.tinaide.preview/files"
        val source = File(projectRoot, "build/debug/compile_commands.json")
        source.parentFile!!.mkdirs()
        val formatted = """
            [
                {
                    "directory": "/project",
                    "file": "main.cpp",
                    "arguments": [
                        "$oldFiles/toolchains/builtin/bin/clang++",
                        "--sysroot=$oldFiles/android-sysroots/old",
                        "-isystem", "$oldFiles/android-sysroots/old/usr/include/c++/v1",
                        "-I/vcpkg_installed/arm64-android/include",
                        "-std=c++17", "-c", "main.cpp"
                    ]
                }
            ]
        """.trimIndent() + "\n"
        source.writeText(formatted)
        val savedAt = source.lastModified()
        val dir = requireNotNull(provider.prepareProvidedCompileCommandsForLsp(source, projectRoot.absolutePath))
        assertThat(dir).isNotEqualTo(source.parentFile)
        val prepared = requireNotNull(provider.prepare(File(projectRoot, "main.cpp"), projectRoot.absolutePath))
        assertThat(prepared.sourceCompileCommandsDir).isEqualTo(source.parentFile)
        assertThat(prepared.compileDatabaseSource).isEqualTo(CxxCompileDatabaseSource.EXTERNAL)
        assertThat(prepared.shouldGenerate).isFalse()
        val ensured = requireNotNull(provider.ensureWithResult(prepared))
        assertThat(ensured.compileCommandsDir).isEqualTo(dir)
        val normalized = Json.parseToJsonElement(File(dir, "compile_commands.json").readText())
            .jsonArray.single().jsonObject.getValue("arguments").jsonArray
            .joinToString(" ") { it.jsonPrimitive.content.replace('\\', '/') }
        assertThat(normalized).doesNotContain(".preview/files/")
        assertThat(normalized).contains("/toolchains/toolchain-a/bin/clang++")
        assertThat(normalized).contains("/android-sysroots/sysroot-a/usr/include/c++/v1")
        assertThat(normalized).contains("-I/vcpkg_installed/arm64-android/include")
        assertThat(source.readText()).isEqualTo(formatted)
        assertThat(source.lastModified()).isEqualTo(savedAt)
    }

    @Test
    fun formattingLegacyFallback_keepsItsOriginButArgumentEditsMakeItExternal() = runTest {
        configureToolchain("toolchain-a")
        configureSysroot("sysroot-a")
        writeCompileCommandsWithMetadata("toolchain-a", "sysroot-a", 28)
        val source = File(projectRoot, "build/compile_commands.json")
        val formatted = source.readText().replace("[{", "[\n    {") + "\n"
        source.writeText(formatted)
        requireNotNull(provider.prepareProvidedCompileCommandsForLsp(source, projectRoot.absolutePath))
        val main = File(projectRoot, "main.cpp")
        val first = requireNotNull(provider.prepare(main, projectRoot.absolutePath))
        assertThat(first.compileDatabaseSource).isEqualTo(CxxCompileDatabaseSource.TINA_FALLBACK)
        assertThat(source.readText()).isEqualTo(formatted)
        source.writeText(formatted.replace("clang++", "my-compiler"))
        val edited = requireNotNull(provider.prepare(main, projectRoot.absolutePath))
        assertThat(edited.compileDatabaseSource).isEqualTo(CxxCompileDatabaseSource.EXTERNAL)
        assertThat(edited.shouldGenerate).isFalse()
    }

    @Test
    fun prepare_shouldRegenerateWhenActiveToolchainChanges()  = runTest {
        configureToolchain("toolchain-a")
        configureSysroot("sysroot-a")
        writeCompileCommandsWithMetadata(
            toolchainId = "toolchain-a",
            sysrootProfileId = "sysroot-a",
            sysrootApiLevel = 28,
        )

        val before = requireNotNull(provider.prepare(File(projectRoot, "main.cpp"), projectRoot.absolutePath))
        assertThat(before.shouldGenerate).isFalse()

        configureToolchain("toolchain-b")

        val after = requireNotNull(provider.prepare(File(projectRoot, "main.cpp"), projectRoot.absolutePath))
        assertThat(after.toolchainId).isEqualTo("toolchain-b")
        assertThat(after.shouldGenerate).isTrue()
    }

    @Test
    fun prepare_shouldRegenerateWhenActiveSysrootProfileChanges()  = runTest {
        configureToolchain("toolchain-a")
        configureSysroot("sysroot-a")
        writeCompileCommandsWithMetadata(
            toolchainId = "toolchain-a",
            sysrootProfileId = "sysroot-a",
            sysrootApiLevel = 28,
        )

        val before = requireNotNull(provider.prepare(File(projectRoot, "main.cpp"), projectRoot.absolutePath))
        assertThat(before.shouldGenerate).isFalse()

        configureSysroot("sysroot-b")

        val after = requireNotNull(provider.prepare(File(projectRoot, "main.cpp"), projectRoot.absolutePath))
        assertThat(after.sysrootProfileId).isEqualTo("sysroot-b")
        assertThat(after.shouldGenerate).isTrue()
    }

    @Test
    fun prepare_shouldRegenerateTinaFallbackWhenCmakeCxxStandardChanges()  = runTest {
        configureToolchain("toolchain-a")
        configureSysroot("sysroot-a")
        writeCMakeLists(CppStandard.CPP_17)
        writeCompileCommandsWithMetadata(
            toolchainId = "toolchain-a",
            sysrootProfileId = "sysroot-a",
            sysrootApiLevel = 28,
            cppStandardFlag = CppStandard.CPP_17.flag,
        )

        val before = requireNotNull(provider.prepare(File(projectRoot, "main.cpp"), projectRoot.absolutePath))
        assertThat(before.desiredCppStandardFlag).isEqualTo("c++17")
        assertThat(before.shouldGenerate).isFalse()

        writeCMakeLists(CppStandard.CPP_20)

        val after = requireNotNull(provider.prepare(File(projectRoot, "main.cpp"), projectRoot.absolutePath))
        assertThat(after.desiredCppStandardFlag).isEqualTo("c++20")
        assertThat(after.shouldGenerate).isTrue()
    }

    @Test
    fun prepare_shouldKeepExternalCmakeCompileDatabaseAuthoritative()  = runTest {
        configureToolchain("toolchain-a")
        configureSysroot("sysroot-a")
        writeCMakeLists(CppStandard.CPP_20)
        writeCompileCommandsWithMetadata(
            toolchainId = "toolchain-a",
            sysrootProfileId = "sysroot-a",
            sysrootApiLevel = 28,
            cppStandardFlag = CppStandard.CPP_17.flag,
            generatedBy = "external",
        )

        val prepared = requireNotNull(provider.prepare(File(projectRoot, "main.cpp"), projectRoot.absolutePath))

        assertThat(prepared.desiredCppStandardFlag).isEqualTo("c++20")
        assertThat(prepared.compileDatabaseSource).isEqualTo(CxxCompileDatabaseSource.EXTERNAL)
        assertThat(prepared.shouldGenerate).isFalse()
    }

    @Test
    fun prepare_shouldFlagExternalCmakeDatabaseStaleWhenCMakeListsNewer()  = runTest {
        configureToolchain("toolchain-a")
        configureSysroot("sysroot-a")
        writeCMakeLists(CppStandard.CPP_20)
        writeCompileCommandsWithMetadata(
            toolchainId = "toolchain-a",
            sysrootProfileId = "sysroot-a",
            sysrootApiLevel = 28,
            cppStandardFlag = "c++20",
            generatedBy = "external",
        )
        // 构建脚本改过但未重新 configure：CMakeLists.txt 明确晚于 compile_commands.json。
        val compileCommands = File(projectRoot, "build/compile_commands.json")
        val base = compileCommands.lastModified()
        compileCommands.setLastModified(base)
        File(projectRoot, "CMakeLists.txt").setLastModified(base + 10_000L)

        val prepared = requireNotNull(provider.prepare(File(projectRoot, "main.cpp"), projectRoot.absolutePath))

        assertThat(prepared.compileDatabaseSource).isEqualTo(CxxCompileDatabaseSource.EXTERNAL)
        assertThat(prepared.compileDatabaseStale).isTrue()
    }

    @Test
    fun prepare_shouldNotFlagExternalCmakeDatabaseStaleWhenCMakeListsOlder()  = runTest {
        configureToolchain("toolchain-a")
        configureSysroot("sysroot-a")
        writeCMakeLists(CppStandard.CPP_20)
        writeCompileCommandsWithMetadata(
            toolchainId = "toolchain-a",
            sysrootProfileId = "sysroot-a",
            sysrootApiLevel = 28,
            cppStandardFlag = "c++20",
            generatedBy = "external",
        )
        // 数据库比 CMakeLists.txt 新：已重新 configure，不算过期。
        val compileCommands = File(projectRoot, "build/compile_commands.json")
        val base = compileCommands.lastModified()
        File(projectRoot, "CMakeLists.txt").setLastModified(base - 10_000L)
        compileCommands.setLastModified(base)

        val prepared = requireNotNull(provider.prepare(File(projectRoot, "main.cpp"), projectRoot.absolutePath))

        assertThat(prepared.compileDatabaseSource).isEqualTo(CxxCompileDatabaseSource.EXTERNAL)
        assertThat(prepared.compileDatabaseStale).isFalse()
    }

    @Test
    fun prepare_shouldNotFlagTinaFallbackDatabaseStaleEvenWhenCMakeListsNewer()  = runTest {
        // 过期信号只针对外部权威库；Tina 兜底库靠 shouldGenerate 自愈，绝不置过期位，
        // 否则会和自愈路径打架、给出无意义的"重新配置"提示。
        configureToolchain("toolchain-a")
        configureSysroot("sysroot-a")
        writeCMakeLists(CppStandard.CPP_20)
        writeCompileCommandsWithMetadata(
            toolchainId = "toolchain-a",
            sysrootProfileId = "sysroot-a",
            sysrootApiLevel = 28,
            cppStandardFlag = "c++20",
        )
        val compileCommands = File(projectRoot, "build/compile_commands.json")
        val base = compileCommands.lastModified()
        compileCommands.setLastModified(base)
        File(projectRoot, "CMakeLists.txt").setLastModified(base + 10_000L)

        val prepared = requireNotNull(provider.prepare(File(projectRoot, "main.cpp"), projectRoot.absolutePath))

        assertThat(prepared.compileDatabaseSource).isNotEqualTo(CxxCompileDatabaseSource.EXTERNAL)
        assertThat(prepared.compileDatabaseStale).isFalse()
    }

    @Test
    fun isCompileDatabaseStale_returnsTrueWhenCMakeListsNewerThanDatabase()  = runTest {
        // 这是缓存层 LspCompileSetupCache.isStillFresh 复用的 mtime 重算入口：
        // 缓存命中会冻结旧的 stale 快照，靠这个方法重新比一次 mtime 才能刷新过期信号。
        writeCMakeLists(CppStandard.CPP_20)
        val buildDir = File(projectRoot, "build").apply { mkdirs() }
        val compileCommands = File(buildDir, "compile_commands.json").apply {
            writeText("[]", Charsets.UTF_8)
        }
        val base = compileCommands.lastModified()
        compileCommands.setLastModified(base)
        File(projectRoot, "CMakeLists.txt").setLastModified(base + 10_000L)

        assertThat(provider.isCompileDatabaseStale(projectRoot, buildDir)).isTrue()
    }

    @Test
    fun isCompileDatabaseStale_returnsFalseWhenDatabaseNewerThanCMakeLists()  = runTest {
        writeCMakeLists(CppStandard.CPP_20)
        val buildDir = File(projectRoot, "build").apply { mkdirs() }
        val compileCommands = File(buildDir, "compile_commands.json").apply {
            writeText("[]", Charsets.UTF_8)
        }
        val base = compileCommands.lastModified()
        File(projectRoot, "CMakeLists.txt").setLastModified(base - 10_000L)
        compileCommands.setLastModified(base)

        assertThat(provider.isCompileDatabaseStale(projectRoot, buildDir)).isFalse()
    }

    @Test
    fun isCompileDatabaseStale_returnsFalseWhenDatabaseMissing()  = runTest {
        // 数据库还没生成时不能误报过期，否则首次打开项目就弹无意义的"重新配置"。
        writeCMakeLists(CppStandard.CPP_20)
        val buildDir = File(projectRoot, "build").apply { mkdirs() }

        assertThat(provider.isCompileDatabaseStale(projectRoot, buildDir)).isFalse()
    }

    @Test
    fun prepare_shouldForceOnlyTinaFallbackRegenerationAfterBuildFileSave()  = runTest {
        configureToolchain("toolchain-a")
        configureSysroot("sysroot-a")
        writeCompileCommandsWithMetadata(
            toolchainId = "toolchain-a",
            sysrootProfileId = "sysroot-a",
            sysrootApiLevel = 28,
        )

        val tinaFallback = requireNotNull(
            provider.prepare(
                file = File(projectRoot, "main.cpp"),
                projectRootPath = projectRoot.absolutePath,
                forceRegenerateFallback = true,
            )
        )
        assertThat(tinaFallback.shouldGenerate).isTrue()

        writeCompileCommandsWithMetadata(
            toolchainId = "toolchain-a",
            sysrootProfileId = "sysroot-a",
            sysrootApiLevel = 28,
            generatedBy = "external",
        )
        val externalDatabase = requireNotNull(
            provider.prepare(
                file = File(projectRoot, "main.cpp"),
                projectRootPath = projectRoot.absolutePath,
                forceRegenerateFallback = true,
            )
        )
        assertThat(externalDatabase.shouldGenerate).isFalse()
    }

    @Test
    fun prepare_shouldTreatReplacedTinaFallbackAsExternalCmakeDatabase()  = runTest {
        configureToolchain("toolchain-a")
        configureSysroot("sysroot-a")
        writeCMakeLists(CppStandard.CPP_20)
        writeCompileCommandsWithMetadata(
            toolchainId = "toolchain-a",
            sysrootProfileId = "sysroot-a",
            sysrootApiLevel = 28,
            cppStandardFlag = "c++17",
        )
        File(projectRoot, "build/compile_commands.json").writeText(
            """
            [{"directory":"${projectRoot.absolutePath.replace("\\", "\\\\")}","arguments":["clang++","-std=gnu++23","main.cpp"],"file":"main.cpp"}]
            """.trimIndent()
        )

        val prepared = requireNotNull(provider.prepare(File(projectRoot, "main.cpp"), projectRoot.absolutePath))

        assertThat(prepared.desiredCppStandardFlag).isEqualTo("c++20")
        assertThat(prepared.shouldGenerate).isFalse()
    }

    @Test
    fun prepare_shouldUseExplicitFutureStandardOverrideForTinaFallback()  = runTest {
        configureToolchain("toolchain-a")
        configureSysroot("sysroot-a")
        writeCompileCommandsWithMetadata(
            toolchainId = "toolchain-a",
            sysrootProfileId = "sysroot-a",
            sysrootApiLevel = 28,
            cppStandardFlag = "c++17",
        )

        val prepared = requireNotNull(
            provider.prepare(
                file = File(projectRoot, "main.cpp"),
                projectRootPath = projectRoot.absolutePath,
                cppStandardOverride = "c++26",
            )
        )

        assertThat(prepared.desiredCppStandardFlag).isEqualTo("c++26")
        assertThat(prepared.shouldGenerate).isTrue()
    }

    @Test
    fun prepare_shouldNotLetNativeCppFlagsOverrideCmakeStandard()  = runTest {
        configureToolchain("toolchain-a")
        configureSysroot("sysroot-a")
        val metadata = requireNotNull(ProjectMetadataStore.read(projectRoot))
        ProjectMetadataStore.write(
            projectRoot,
            metadata.copy(nativeCppFlags = "-Wall -std=c++11"),
        )
        writeCMakeLists(CppStandard.CPP_20)
        writeCompileCommandsWithMetadata(
            toolchainId = "toolchain-a",
            sysrootProfileId = "sysroot-a",
            sysrootApiLevel = 28,
            cppStandardFlag = "c++20",
        )

        val prepared = requireNotNull(provider.prepare(File(projectRoot, "main.cpp"), projectRoot.absolutePath))

        assertThat(prepared.desiredCppStandardFlag).isEqualTo("c++20")
        assertThat(prepared.shouldGenerate).isFalse()
    }

    private fun configureToolchain(activeId: String) {
        val toolchainDir = File(context.filesDir, "toolchains/$activeId").apply {
            File(this, "bin").mkdirs()
        }
        File(toolchainDir, "bin/clang").writeText("clang")
        File(toolchainDir, "bin/clang++").writeText("clang++")
        File(context.filesDir, "toolchain-config.json").parentFile?.mkdirs()
        com.wuxianggujun.tinaide.core.ndk.ToolchainConfigManager(context).saveConfig(
            InstalledToolchainConfig(
                activeToolchain = activeId,
                toolchains = listOf(
                    ToolchainInfo(
                        id = activeId,
                        name = activeId,
                        version = "1",
                        type = ToolchainType.CUSTOM,
                        path = "toolchains/$activeId",
                        installedAt = 1L,
                    )
                )
            )
        )
    }

    private fun configureSysroot(activeId: String) {
        val arch = AndroidSysrootManager.Companion.Arch.ARM64
        val profileDir = File(context.filesDir, "android-sysroots/$activeId")
        File(profileDir, "usr/include/android").apply { mkdirs() }
            .resolve("api-level.h")
            .writeText("#define __ANDROID_API__ 28\n")
        val apiLibDir = File(profileDir, "usr/lib/${arch.triple}/28").apply { mkdirs() }
        File(apiLibDir, "libc++.a").writeText("INPUT(-lc++_static -lc++abi)\n")
        val libDir = File(profileDir, "usr/lib/${arch.triple}").apply { mkdirs() }
        File(libDir, "libc++_shared.so").writeText("runtime")
        File(libDir, "libc++_static.a").writeText("runtime")
        File(libDir, "libc++abi.a").writeText("runtime")
        com.wuxianggujun.tinaide.core.ndk.SysrootProfileConfigManager(context).saveConfig(
            InstalledSysrootProfileConfig(
                activeProfiles = mapOf(arch.name to activeId),
                profiles = listOf(
                    SysrootProfileInfo(
                        id = activeId,
                        name = activeId,
                        arch = arch.name,
                        type = SysrootProfileType.CUSTOM,
                        path = "android-sysroots/$activeId",
                        installedAt = 1L,
                        apiLevels = listOf(28),
                        toolchainTriple = arch.triple,
                    )
                )
            )
        )
    }

    private suspend fun writeCompileCommandsWithMetadata(
        toolchainId: String,
        sysrootProfileId: String,
        sysrootApiLevel: Int,
        cppStandardFlag: String = ProjectCppStandardResolver.DEFAULT_FLAG,
        generatedBy: String = "tina-fallback",
    ) {
        val buildDir = File(projectRoot, "build").apply { mkdirs() }
        val compileCommandsFile = File(buildDir, "compile_commands.json")
        compileCommandsFile.writeText(
            """
            [{"directory":"${projectRoot.absolutePath.replace("\\", "\\\\")}","arguments":["clang++","-std=$cppStandardFlag","main.cpp"],"file":"main.cpp"}]
            """.trimIndent()
        )
        val props = Properties().apply {
            setProperty("cppStandard", cppStandardFlag)
            setProperty("contentSha256", sha256Hex(compileCommandsFile.readBytes()))
            setProperty("packageFingerprint", provider.computePackageFingerprint(projectRoot))
            setProperty("toolchainId", toolchainId)
            setProperty("sysrootProfileId", sysrootProfileId)
            setProperty("sysrootApiLevel", sysrootApiLevel.toString())
            setProperty("generatedBy", generatedBy)
        }
        File(buildDir, "compile_commands.tina.meta.properties").outputStream().use { output ->
            props.store(output, "test")
        }
    }

    private fun writeCMakeLists(cppStandard: CppStandard) {
        File(projectRoot, "CMakeLists.txt").writeText(
            "set(CMAKE_CXX_STANDARD ${cppStandard.cmakeValue})\n",
            Charsets.UTF_8,
        )
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return buildString(digest.size * 2) {
            digest.forEach { byte ->
                append(((byte.toInt() ushr 4) and 0xF).toString(16))
                append((byte.toInt() and 0xF).toString(16))
            }
        }
    }
}

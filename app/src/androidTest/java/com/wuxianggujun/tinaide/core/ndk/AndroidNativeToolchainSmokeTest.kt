package com.wuxianggujun.tinaide.core.ndk

import android.content.Context
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.platform.app.InstrumentationRegistry
import com.wuxianggujun.tinaide.core.compile.BuildResult
import com.wuxianggujun.tinaide.core.compile.ConfigureResult
import com.wuxianggujun.tinaide.core.compile.cmake.NativeCMakeBuildExecutor
import java.io.File
import java.util.Properties
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@LargeTest
class AndroidNativeToolchainSmokeTest {

    @Test
    fun toolchain_canRunAndCompileHello() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val manager = AndroidNativeToolchainManager(context)
        val sysrootManager = AndroidSysrootManager(context)

        val spec = manager.readAssetSpec()
        assumeTrue("custom toolchain assets not bundled for this variant", spec != null)

        if (!manager.isInstalledForCurrentAssets()) {
            manager.install().getOrThrow()
        }
        if (!sysrootManager.isInstalled()) {
            sysrootManager.install().getOrThrow()
        }
        assertTrue("toolchain should be installed", manager.isInstalledForCurrentAssets())
        assertTrue("sysroot should be installed", sysrootManager.isInstalled())

        val binDir = manager.getBinDir()
        val toolchainDir = manager.getInstallDir()
        assertTrue("bin dir should exist: ${binDir.absolutePath}", binDir.isDirectory)
        assertTrue("toolchain dir should exist: ${toolchainDir.absolutePath}", toolchainDir.isDirectory)

        val sysroot = sysrootManager.getSysrootDir()
        assertTrue("sysroot should exist: ${sysroot.absolutePath}", sysroot.isDirectory)

        val archTriple = AndroidSysrootManager.Companion.Arch.current().triple
        val sysrootLibDir = File(sysroot, "usr/lib/$archTriple")
        assertTrue("sysroot lib dir should exist: ${sysrootLibDir.absolutePath}", sysrootLibDir.isDirectory)

        val availableApiLevels = sysrootLibDir.listFiles().orEmpty()
            .filter { it.isDirectory }
            .mapNotNull { it.name.toIntOrNull() }
            .sorted()
        assertTrue("sysroot should contain API level dirs under: ${sysrootLibDir.absolutePath}", availableApiLevels.isNotEmpty())
        val apiLevel = availableApiLevels.lastOrNull { it <= Build.VERSION.SDK_INT } ?: availableApiLevels.last()

        val workDir = File(context.cacheDir, "toolchain-smoke").apply { mkdirs() }
        // Keep link-only NDK stubs out of the dynamic linker's search path.
        val runtimeDir = File(workDir, "runtime-libs").apply { mkdirs() }
        val cxxRuntime = File(sysrootLibDir, "libc++_shared.so")
        assertTrue("C++ runtime should exist: $cxxRuntime", cxxRuntime.isFile)
        cxxRuntime.copyTo(File(runtimeDir, cxxRuntime.name), overwrite = true)

        val env = mapOf(
            "PATH" to "${binDir.absolutePath}:${System.getenv("PATH").orEmpty()}",
            "LD_LIBRARY_PATH" to runtimeDir.absolutePath,
            "TMPDIR" to context.cacheDir.absolutePath,
            "HOME" to context.filesDir.absolutePath,
        )

        // AndroidElfExecutor 已统一注入 tina-exec，这里的 smoke test 同时覆盖
        // direct/linker64 启动与 clang 派生子进程的 exec 链路。
        val clang = File(binDir, "clang")
        val clangVersion = AndroidElfExecutor.exec(context, clang, listOf("--version"), env = env)
        assertEquals("clang --version exitCode", 0, clangVersion.exitCode)
        assertTrue("clang version output should contain 'clang version'", clangVersion.output.contains("clang version"))

        if (spec!!.toolsTarXz != null) {
            val cmake = File(binDir, "cmake")
            val cmakeVersion = AndroidElfExecutor.exec(context, cmake, listOf("--version"), env = env)
            assertEquals("cmake --version exitCode", 0, cmakeVersion.exitCode)
            assertTrue("cmake version output should contain 'cmake version'", cmakeVersion.output.contains("cmake version"))
            val properties = Properties().apply {
                context.assets.open("tina-toolchain/current.properties").use { load(it) }
            }
            properties.getProperty("cmakeVersion")?.let { expectedVersion ->
                assertTrue(
                    "bundled CMake should match current.properties: ${cmakeVersion.output}",
                    cmakeVersion.output.lineSequence().any { it.trim() == "cmake version $expectedVersion" },
                )
                val expectedSeries = expectedVersion.split('.').take(2).joinToString(".")
                val cmakeDirectories = File(toolchainDir, "share").listFiles().orEmpty()
                    .filter { it.isDirectory && it.name.matches(Regex("cmake-\\d+\\.\\d+")) }
                    .map { it.name }
                assertEquals(
                    "only the current CMake Modules directory should remain after installation",
                    listOf("cmake-$expectedSeries"),
                    cmakeDirectories,
                )
                assertTrue(
                    "the complete current CMake Modules should be installed",
                    File(toolchainDir, "share/cmake-$expectedSeries/Modules/CMake.cmake").isFile,
                )
            }

            val ninja = File(binDir, "ninja")
            val ninjaVersion = AndroidElfExecutor.exec(context, ninja, listOf("--version"), env = env)
            assertEquals("ninja --version exitCode", 0, ninjaVersion.exitCode)

            val pkgConfig = File(binDir, "pkg-config")
            val pkgConfigVersion = AndroidElfExecutor.exec(context, pkgConfig, listOf("--version"), env = env)
            assertEquals("pkg-config --version exitCode", 0, pkgConfigVersion.exitCode)
        }

        val helloC = File(workDir, "hello.c").apply {
            writeText(
                """
                #include <stdio.h>
                int main() { puts("OK"); return 0; }
                """.trimIndent(),
                Charsets.UTF_8
            )
        }
        val out = File(workDir, "hello")

        val compileArgs = listOf(
            "--target=${archTriple}$apiLevel",
            "--sysroot=${sysroot.absolutePath}",
            "-fuse-ld=lld",
            helloC.absolutePath,
            "-o",
            out.absolutePath
        )

        val compile = AndroidElfExecutor.exec(
            context = context,
            executable = clang,
            args = compileArgs,
            env = env,
            workDir = workDir,
            timeoutMs = 240_000L
        )
        assertEquals("hello.c compile exitCode", 0, compile.exitCode)
        assertTrue("output binary should exist: ${out.absolutePath}", out.isFile)

        val run = AndroidElfExecutor.exec(
            context = context,
            executable = out,
            args = emptyList(),
            env = env,
            workDir = workDir
        )
        assertEquals("hello run exitCode", 0, run.exitCode)
        assertTrue("hello output should contain OK", run.output.contains("OK"))

        val helloCpp = File(workDir, "hello.cpp").apply {
            writeText(
                """
                #include <iostream>
                int main() { std::cout << "OK_CPP" << std::endl; return 0; }
                """.trimIndent(),
                Charsets.UTF_8
            )
        }
        val outCpp = File(workDir, "hello_cpp")
        val clangxx = File(binDir, "clang++")
        val compileCpp = AndroidElfExecutor.exec(
            context = context,
            executable = clangxx,
            args = listOf(
                "--target=${archTriple}$apiLevel",
                "--sysroot=${sysroot.absolutePath}",
                "-fuse-ld=lld",
                helloCpp.absolutePath,
                "-o",
                outCpp.absolutePath
            ),
            env = env,
            workDir = workDir,
            timeoutMs = 240_000L
        )
        assertEquals("hello.cpp compile exitCode", 0, compileCpp.exitCode)
        assertTrue("output C++ binary should exist: ${outCpp.absolutePath}", outCpp.isFile)

        val runCpp = AndroidElfExecutor.exec(
            context = context,
            executable = outCpp,
            args = emptyList(),
            env = env,
            workDir = workDir
        )
        assertEquals("hello_cpp run exitCode", 0, runCpp.exitCode)
        assertTrue("hello_cpp output should contain OK_CPP", runCpp.output.contains("OK_CPP"))

        if (spec.toolsTarXz != null) {
            assertCMakeProject(context, binDir, workDir, env)
        }
    }

    private suspend fun assertCMakeProject(
        context: Context,
        binDir: File,
        workDir: File,
        env: Map<String, String>,
    ) {
        val projectDir = File(workDir, "cmake-acceptance").apply { mkdirs() }
        File(projectDir, "CMakeLists.txt").writeText(
            """
            cmake_minimum_required(VERSION 4.0)
            project(tina_cmake_acceptance VERSION 1.0.0 LANGUAGES C CXX)
            include(CheckCXXSourceCompiles)
            check_cxx_source_compiles("int main() { static_assert(sizeof(void*) == 8); }" TINA_64_BIT)
            if(NOT TINA_64_BIT)
                message(FATAL_ERROR "Compiler subprocess check failed")
            endif()
            execute_process(COMMAND "${'$'}{CMAKE_COMMAND}" -E echo recursive-cmake-ok
                OUTPUT_VARIABLE recursive_output OUTPUT_STRIP_TRAILING_WHITESPACE
                COMMAND_ERROR_IS_FATAL ANY)
            if(NOT recursive_output STREQUAL "recursive-cmake-ok")
                message(FATAL_ERROR "Recursive CMake execution failed")
            endif()
            add_executable(tina_cmake_acceptance main.cpp)
            add_custom_command(TARGET tina_cmake_acceptance POST_BUILD
                COMMAND "${'$'}{CMAKE_COMMAND}" -E echo generated-command-ok
                VERBATIM)
            enable_testing()
            add_test(NAME runs COMMAND /system/bin/linker64 "${'$'}<TARGET_FILE:tina_cmake_acceptance>")
            install(TARGETS tina_cmake_acceptance RUNTIME DESTINATION bin)
            include(CPack)
            """.trimIndent(),
            Charsets.UTF_8,
        )
        File(projectDir, "main.cpp").writeText(
            "#include <iostream>\nint main() { std::cout << \"CMAKE_RUNTIME_OK\\n\"; }\n",
            Charsets.UTF_8,
        )
        val output = StringBuilder()
        val executor = NativeCMakeBuildExecutor(context)
        val options = NativeCMakeBuildExecutor.Options(
            parallelJobs = 1,
            onProgress = { output.appendLine(it) },
        )
        val buildDir = File(projectDir, "build")
        try {
            val configured = executor.configure(projectDir, buildDir, options)
            assertTrue("$configured\n$output", configured is ConfigureResult.Success)
            val built = executor.build(projectDir, buildDir, options = options)
            assertTrue("$built\n$output", built is BuildResult.Success)
            assertTrue(output.toString(), output.contains("generated-command-ok"))
            val tests = AndroidElfExecutor.exec(
                context, File(binDir, "ctest"),
                listOf("--test-dir", buildDir.absolutePath, "--output-on-failure"),
                env = env, workDir = buildDir, timeoutMs = 50_000,
            )
            output.appendLine(tests.output)
            assertEquals(tests.output, 0, tests.exitCode)
            assertTrue(tests.output, tests.output.contains("100% tests passed"))
            val packaged = AndroidElfExecutor.exec(
                context, File(binDir, "cpack"),
                listOf("-G", "TGZ", "--config", File(buildDir, "CPackConfig.cmake").absolutePath),
                env = env, workDir = buildDir, timeoutMs = 50_000,
            )
            output.appendLine(packaged.output)
            assertEquals(packaged.output, 0, packaged.exitCode)
            assertTrue(
                "CPack should create a TGZ archive\n${packaged.output}",
                buildDir.listFiles().orEmpty().any { it.isFile && it.name.endsWith(".tar.gz") },
            )
        } finally {
            File(workDir, "cmake-acceptance.log").writeText(output.toString(), Charsets.UTF_8)
        }
    }
}

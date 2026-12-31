package com.wuxianggujun.tinaide.core.compile

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wuxianggujun.tinaide.core.compile.cmake.NativeCMakeBuildExecutor
import com.wuxianggujun.tinaide.core.compile.di.compileModule
import com.wuxianggujun.tinaide.core.i18n.AppStrings
import com.wuxianggujun.tinaide.core.linux.LinuxEnvironmentProvider
import com.wuxianggujun.tinaide.core.linux.UnavailableLinuxEnvironmentProvider
import com.wuxianggujun.tinaide.core.ndk.AndroidElfExecutor
import com.wuxianggujun.tinaide.core.ndk.AndroidNativeToolchainManager
import com.wuxianggujun.tinaide.file.IProjectContext
import com.wuxianggujun.tinaide.file.Project
import com.wuxianggujun.tinaide.output.IOutputManager
import com.wuxianggujun.tinaide.output.OutputManager
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.android.ext.koin.androidContext
import org.koin.core.KoinApplication
import org.koin.dsl.module

@RunWith(AndroidJUnit4::class)
class NativeBuildIssueDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun customCommandBuildsAndRunsNativeProgram() = withProject { root ->
        File(root, "CMakeLists.txt").writeText("message(FATAL_ERROR \"Custom command must override CMake\")\n")
        File(root, "main.c").writeText("#include <stdio.h>\nint main(void) { puts(\"CUSTOM_BUILD_OK\"); return 0; }\n")
        val build = File(root, "build")
        val project = Project(root.name, "custom command", root.path, root.path, emptyList(), build.path)
        val projects = object : IProjectContext {
            override val currentProjectFlow = MutableStateFlow<Project?>(project)
            override fun getCurrentProject(): Project? = currentProjectFlow.value
        }
        val output = OutputManager(context)
        val config = RunConfiguration(workDir = root.path)
        val store = LocalBuildCommandStore(context)
        val container = KoinApplication.init().androidContext(context).modules(
            module { single<LinuxEnvironmentProvider> { UnavailableLinuxEnvironmentProvider } },
            compileModule,
        )
        try {
            store.save(root, config.id, """
                clang --target="${'$'}TINA_TARGET" --sysroot="${'$'}TINA_SYSROOT" {{PROJECT_DIR}}/main.c -o {{OUTPUT_FILE}}
            """.trimIndent())
            val useCase = CompileProjectUseCase(
                appContext = context,
                projectContext = projects,
                outputManager = output,
                orchestratorProvider = { container.koin.get() },
                strategyRegistry = container.koin.get(),
                buildContextFactory = container.koin.get(),
                terminalCommandBuilder = container.koin.get(),
                eventBus = container.koin.get(),
            )
            val result = useCase.execute(CompileProjectUseCase.Operation.forRun(), onProgress = {}, runConfig = config)
            val log = output.getOutput(IOutputManager.OutputChannel.BUILD)
            assertTrue("$result\n$log", result is CompileProjectUseCase.Result.Success)
            val report = (result as CompileProjectUseCase.Result.Success).report
            assertTrue(report.launch is CompileProjectUseCase.LaunchSpec.Terminal)
            val artifact = File(checkNotNull(report.artifact).path)
            assertTrue(artifact.canonicalPath.startsWith(File(build, "custom-build").canonicalPath + File.separator))
            val executed = AndroidElfExecutor.exec(context, artifact, emptyList(), workDir = root, timeoutMs = 5_000)
            assertEquals(executed.output, 0, executed.exitCode)
            assertTrue(executed.output, "CUSTOM_BUILD_OK" in executed.output.lineSequence().map(String::trim))
        } finally {
            store.save(root, config.id, "")
            container.close()
        }
    }

    @Test
    fun cmakeLinksSharedLibraryUsingAndroidThreads() = withProject { root ->
        File(root, "CMakeLists.txt").writeText("""
            cmake_minimum_required(VERSION 3.22)
            project(thread_probe LANGUAGES CXX)
            find_package(Threads REQUIRED)
            add_library(main SHARED main.cpp)
            target_link_libraries(main PRIVATE Threads::Threads)
        """.trimIndent())
        File(root, "main.cpp").writeText("""
            #include <pthread.h>
            extern "C" int run_thread() {
                pthread_t thread;
                int code = pthread_create(&thread, nullptr, [](void*) -> void* { return nullptr; }, nullptr);
                return code ? code : pthread_join(thread, nullptr);
            }
        """.trimIndent())
        val executor = NativeCMakeBuildExecutor(context)
        val output = StringBuffer()
        val options = NativeCMakeBuildExecutor.Options(parallelJobs = 1, onProgress = { output.appendLine(it) })
        val build = File(root, "build")
        val configured = executor.configure(root, build, options)
        assertTrue("$configured\n$output", configured is ConfigureResult.Success)
        val result = executor.build(root, build, target = "main", options = options)
        assertTrue("$result\n$output", result is BuildResult.Success)
        assertFalse(output.toString(), "the helper program for dynamic executables" in output)
        assertTrue("Expected a non-empty libmain.so", File(build, "libmain.so").length() > 52)
    }

    private fun withProject(block: suspend (File) -> Unit) = runBlocking {
        withTimeout(50_000) {
            AppStrings.initialize(context)
            val toolchain = AndroidNativeToolchainManager(context)
            if (!toolchain.isReadyForCurrentAssets()) toolchain.install().getOrThrow()
            val root = Files.createTempDirectory(context.cacheDir.toPath(), "tina build's ").toFile()
            try {
                block(root)
            } finally {
                root.deleteRecursively()
            }
        }
    }
}

package com.wuxianggujun.tinaide.core.compile

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wuxianggujun.tinaide.core.compile.cmake.NativeCMakeBuildExecutor
import com.wuxianggujun.tinaide.core.ndk.AndroidElfExecutor
import com.wuxianggujun.tinaide.core.packages.PackageAbiCompatibility
import com.wuxianggujun.tinaide.core.packages.VcpkgManagedPaths
import com.wuxianggujun.tinaide.core.packages.VcpkgRepository
import com.wuxianggujun.tinaide.project.ProjectMetadataStore
import com.wuxianggujun.tinaide.project.VcpkgProjectSettings
import com.wuxianggujun.tinaide.ui.regressionEvidenceDirectory
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Runs native vcpkg/CMake/compiler processes against a prepared CMake source fixture. */
@RunWith(AndroidJUnit4::class)
class VcpkgAcceptanceDeviceTest {
    /** Opt in with -e vcpkgPort openblas. The first build compiles both Debug and Release. */
    @Test fun openBlasInstallsAndMultipliesMatrices() = runBlocking<Unit> {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("vcpkgPort") == "openblas")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val project = File(context.filesDir, "native-openblas-acceptance").apply { mkdirs() }
        val build = File(project, "build")
        val settings = VcpkgProjectSettings(VcpkgProjectSettings.MANIFEST)
        File(project, "vcpkg.json").writeText("""{"dependencies":["openblas"]}""")
        File(project, "CMakeLists.txt").writeText(
            """
            cmake_minimum_required(VERSION 3.22)
            project(blas_probe LANGUAGES C)
            find_package(OpenBLAS CONFIG REQUIRED)
            add_executable(blas_probe main.c)
            target_link_libraries(blas_probe PRIVATE OpenBLAS::OpenBLAS)
            """.trimIndent(),
        )
        File(project, "main.c").writeText(
            """
            #include <stdio.h>
            #include <cblas.h>
            int main(void) {
                const double a[] = {1, 2, 3, 4}, b[] = {5, 6, 7, 8};
                double c[4] = {0};
                cblas_dgemm(CblasRowMajor, CblasNoTrans, CblasNoTrans, 2, 2, 2, 1, a, 2, b, 2, 0, c, 2);
                printf("C=%g,%g,%g,%g\n", c[0], c[1], c[2], c[3]);
                return !(c[0] == 19 && c[1] == 22 && c[2] == 43 && c[3] == 50);
            }
            """.trimIndent(),
        )
        VcpkgRepository(context).enableManagedManifest(project)
        val log = File(project, "acceptance-build.log")
        log.writeText("")
        val executor = NativeCMakeBuildExecutor(context)
        val options = NativeCMakeBuildExecutor.Options(
            parallelJobs = 6,
            buildType = NativeCMakeBuildExecutor.CMakeBuildType.RELEASE,
            extraCMakeArgs = settings.applyTo(emptyList()),
            onProgress = { log.appendText(it + "\n") },
        )
        withTimeout(args.getString("vcpkgTimeoutMs")?.toLongOrNull() ?: 50_000L) {
            val configured = executor.configure(project, build, options)
            assertTrue(configured.toString(), configured is ConfigureResult.Success)
            val abi = PackageAbiCompatibility.currentAppAbi(context.applicationInfo.nativeLibraryDir, android.os.Build.SUPPORTED_ABIS)
            val installed = VcpkgManagedPaths.installed(context, project, settings, abi)
            val triplet = File(installed, settings.targetTriplet(abi))
            val tools = File(triplet, "manual-tools/openblas/Android_" + if (abi == "arm64-v8a") "arm64" else "x64")
            for (tool in listOf("getarch", "getarch_2nd")) {
                val probe = AndroidElfExecutor.exec(context, File(tools, tool), listOf("0"), workDir = project, timeoutMs = 5_000)
                assertEquals(probe.output, 0, probe.exitCode)
                assertTrue(probe.output, probe.output.contains('='))
            }
            val built = executor.build(project, build, options = options)
            assertTrue(built.toString(), built is BuildResult.Success)
            val result = AndroidElfExecutor.exec(context, File(build, "blas_probe"), emptyList(), workDir = project, timeoutMs = 10_000)
            log.appendText(result.output)
            assertEquals(result.output, 0, result.exitCode)
            assertTrue(result.output, result.output.contains("C=19,22,43,50"))
        }
    }

    @Test fun realFmtProject_configuresBuildsOrRuns() = runBlocking<Unit> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val args = InstrumentationRegistry.getArguments()
        val phase = args.getString("vcpkgPhase", "configure")
        val timeoutMs = args.getString("vcpkgTimeoutMs")?.toLongOrNull() ?: 50_000L
        val fixture = File(context.filesDir, "device-acceptance")
        val project = File(fixture, "project")
        assertTrue("Prepare CMake project first", File(project, "CMakeLists.txt").isFile)
        val settings = VcpkgProjectSettings(VcpkgProjectSettings.MANIFEST)
        val metadata = ProjectMetadataStore.ensure(project)
        assertTrue(ProjectMetadataStore.write(project, metadata.copy(nativeCMakeArgs = settings.applyTo(emptyList()))))
        val output = StringBuilder()
        val options = NativeCMakeBuildExecutor.Options(
            parallelJobs = 1,
            buildType = NativeCMakeBuildExecutor.CMakeBuildType.RELEASE,
            extraCMakeArgs = settings.applyTo(emptyList()),
            onProgress = { if (output.length < 128 * 1024) output.appendLine(it) },
        )
        val executor = NativeCMakeBuildExecutor(context)
        val build = File(project, "build/acceptance")
        val evidence = regressionEvidenceDirectory(context)
        val report = JSONObject().put("phase", phase)
        try {
            withTimeout(timeoutMs) {
                when (phase) {
                    "configure", "repeat" -> {
                        val result = executor.configure(project, build, options)
                        report.put("result", result.toString())
                        assertTrue(result.toString() + "\n" + output, result is ConfigureResult.Success)
                        assertFalse("Acceptance must not depend on a manual app-private shell alias",
                            File(context.filesDir, "usr/bin/sh").exists())
                        assertFalse("No project-local shell alias is necessary",
                            File(build, "tina-vcpkg/runtime/bin/sh").exists())
                        report.put("systemShellWithoutAlias", true)
                        val abi = PackageAbiCompatibility.currentAppAbi(context.applicationInfo.nativeLibraryDir, android.os.Build.SUPPORTED_ABIS)
                        val catalog = VcpkgRepository(context).read(project, abi)
                        assertTrue("fmt is absent from status", "fmt" in catalog.installed)
                        report.put("installedFmt", catalog.installed["fmt"])
                    }
                    "build" -> {
                        val result = executor.build(project, build, options = options)
                        report.put("result", result.toString())
                        assertTrue(result.toString() + "\n" + output, result is BuildResult.Success)
                        assertTrue(File(build, "tina_vcpkg_example").isFile)
                    }
                    "run" -> {
                        val result = AndroidElfExecutor.exec(context, File(build, "tina_vcpkg_example"),
                            emptyList(), workDir = project, timeoutMs = 10_000)
                        report.put("exitCode", result.exitCode).put("output", result.output)
                        assertEquals(result.output, 0, result.exitCode)
                        assertTrue(result.output, result.output.contains("TinaIDE + vcpkg: 42"))
                    }
                    else -> error("Unknown acceptance phase: $phase")
                }
            }
            report.put("passed", true)
        } finally {
            File(evidence, "vcpkg-$phase.json").writeText(report.toString(2), Charsets.UTF_8)
            File(evidence, "vcpkg-$phase.log").writeText(output.toString(), Charsets.UTF_8)
        }
    }
}

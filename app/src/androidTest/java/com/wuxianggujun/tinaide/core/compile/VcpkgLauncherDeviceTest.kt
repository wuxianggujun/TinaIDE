package com.wuxianggujun.tinaide.core.compile

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wuxianggujun.tinaide.core.ndk.AndroidNativeToolchainManager
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Runs in the app process domain, where Android refuses execve() of app-writable files.
 * Mirrors the vcpkg child environment (LD_PRELOAD and LD_LIBRARY_PATH stripped): the packaged
 * launcher must restore tina-exec and dispatch cmake/ninja before Android rejects the shims.
 */
@RunWith(AndroidJUnit4::class)
class VcpkgLauncherDeviceTest {
    @Test
    fun packagedLauncherRestoresTinaExecInsideAppDomain() = runBlocking<Unit> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val toolchain = AndroidNativeToolchainManager(context)
        if (!File(toolchain.getBinDir(), "cmake").isFile || !File(toolchain.getBinDir(), "ninja").isFile) {
            val installed = toolchain.install()
            assertTrue("Toolchain install failed: ${installed.exceptionOrNull()}", installed.isSuccess)
        }
        val binDir = toolchain.getBinDir()
        val nativeLibDir = File(context.applicationInfo.nativeLibraryDir)
        val launcher = File(nativeLibDir, "libtina_vcpkg_cmake_launcher.so")
        assertTrue("Packaged launcher missing: $launcher", launcher.isFile)

        val scratch = File(context.cacheDir, "vcpkg-launcher-device-test").apply {
            deleteRecursively()
            mkdirs()
        }
        val wrappers = File(scratch, "wrappers").apply { mkdirs() }
        listOf("cmake", "ninja").forEach { tool ->
            Files.createSymbolicLink(File(wrappers, tool).toPath(), launcher.toPath())
        }
        val shimProbe = File(scratch, "shim-probe.sh").apply {
            writeText("#!/system/bin/sh\necho shim-ok\n")
            setExecutable(true)
        }
        val script = File(scratch, "probe.cmake").apply {
            writeText(
                "message(STATUS \"LD_PRELOAD=\$ENV{LD_PRELOAD}\")\n" +
                    "execute_process(COMMAND ninja --version OUTPUT_VARIABLE ninja_out ERROR_VARIABLE ninja_err RESULT_VARIABLE ninja_res)\n" +
                    "message(STATUS \"ninja_res=\${ninja_res} ninja_out=\${ninja_out} ninja_err=\${ninja_err}\")\n" +
                    "execute_process(COMMAND ${shimProbe.absolutePath} OUTPUT_VARIABLE shim_out ERROR_VARIABLE shim_err RESULT_VARIABLE shim_res)\n" +
                    "message(STATUS \"shim_res=\${shim_res} shim_out=\${shim_out} shim_err=\${shim_err}\")\n",
            )
        }

        val linker = "/system/bin/linker64"
        // Legacy 4 KiB-aligned x86_64 toolchain ninja assets cannot be loaded on 16 KiB page
        // devices (the 16k emulator). When that happens the launcher still dispatches through
        // linker64; only the packaged binary itself is incompatible.
        val ninjaLoadable = runCatching {
            val probe = ProcessBuilder(linker, File(binDir, "ninja").absolutePath, "--version")
                .redirectErrorStream(true).start()
            val probeOutput = probe.inputStream.bufferedReader().use { it.readText() }
            probe.waitFor(10, TimeUnit.SECONDS) && probe.exitValue() == 0 && probeOutput.trim().startsWith("1.")
        }.getOrDefault(false)
        val processBuilder = ProcessBuilder(linker, File(wrappers, "cmake").absolutePath, "-P", script.absolutePath)
            .redirectErrorStream(true)
            .directory(scratch)
        processBuilder.environment().apply {
            remove("LD_PRELOAD")
            remove("LD_LIBRARY_PATH")
            put("TINA_APP__DATA_DIR", context.dataDir.absolutePath)
            put("TINA_APP__LEGACY_DATA_DIR", "/data/data/${context.packageName}")
            put("TINA_ROOTFS", context.filesDir.absolutePath)
            put("TINA_PREFIX", "/system")
            put("TINA_EXEC__SYSTEM_LINKER_EXEC__MODE", "enable")
            put("TINA_VCPKG_LINKER64", linker)
            put("TINA_VCPKG_CMAKE_REAL", File(binDir, "cmake").absolutePath)
            put("TINA_VCPKG_NINJA_REAL", File(binDir, "ninja").absolutePath)
            put("TINA_VCPKG_NATIVE_LIB_DIR", nativeLibDir.absolutePath)
            put("HOME", context.filesDir.absolutePath)
            put("TMPDIR", context.cacheDir.absolutePath)
            put("PATH", "${wrappers.absolutePath}:${binDir.absolutePath}:/system/bin:/system/xbin")
        }

        val process = processBuilder.start()
        val output = process.inputStream.bufferedReader().use { it.readText() }
        assertTrue("cmake launcher timed out", process.waitFor(60, TimeUnit.SECONDS))
        assertEquals(output, 0, process.exitValue())
        assertTrue(output, output.contains("LD_PRELOAD=") && output.contains("libtina_exec_linker_ld_preload.so"))
        assertTrue(output, output.contains("shim_res=0") && output.contains("shim-ok"))
        if (ninjaLoadable) {
            assertTrue(output, output.contains("ninja_res=0") && output.contains("ninja_out=1."))
        } else {
            assertTrue(output, output.contains("ninja_res=1") && output.contains("CANNOT LINK EXECUTABLE"))
        }
    }
}

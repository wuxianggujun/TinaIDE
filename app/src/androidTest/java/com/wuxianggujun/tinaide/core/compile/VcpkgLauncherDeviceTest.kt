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
        // Fingerprint-checked and idempotent: refreshes toolchains that predate the current assets.
        val installed = toolchain.install()
        assertTrue("Toolchain install failed: ${installed.exceptionOrNull()}", installed.isSuccess)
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
        val runtimeDir = File(scratch, "runtime").apply { mkdirs() }
        File(runtimeDir, "wrappers.d").mkdirs()
        File(runtimeDir, "wrappers.d/zip").apply {
            writeText("#!/system/bin/sh\nprintf 'zip-helper:%s:%s\\n' \"\$1\" \"\${LD_PRELOAD:-}\"\n")
            setExecutable(true)
        }
        Files.createSymbolicLink(File(wrappers, "zip").toPath(), launcher.toPath())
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
        val launcherEnvironment = mapOf(
            "TINA_APP__DATA_DIR" to context.dataDir.absolutePath,
            "TINA_APP__LEGACY_DATA_DIR" to "/data/data/${context.packageName}",
            "TINA_ROOTFS" to context.filesDir.absolutePath,
            "TINA_PREFIX" to "/system",
            "TINA_EXEC__SYSTEM_LINKER_EXEC__MODE" to "enable",
            "TINA_VCPKG_LINKER64" to linker,
            "TINA_VCPKG_CMAKE_REAL" to File(binDir, "cmake").absolutePath,
            "TINA_VCPKG_NINJA_REAL" to File(binDir, "ninja").absolutePath,
            "TINA_VCPKG_NATIVE_LIB_DIR" to nativeLibDir.absolutePath,
            "TINA_VCPKG_RUNTIME_DIR" to runtimeDir.absolutePath,
            "HOME" to context.filesDir.absolutePath,
            "TMPDIR" to context.cacheDir.absolutePath,
            "PATH" to "${wrappers.absolutePath}:${binDir.absolutePath}:/system/bin:/system/xbin",
        )
        val processBuilder = ProcessBuilder(linker, File(wrappers, "cmake").absolutePath, "-P", script.absolutePath)
            .redirectErrorStream(true)
            .directory(scratch)
        processBuilder.environment().apply {
            remove("LD_PRELOAD")
            remove("LD_LIBRARY_PATH")
            putAll(launcherEnvironment)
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

        // vcpkg's own child processes (zip, unzip, git, ...) do not inherit tina-exec after
        // the toybox setsid hop; runtime helpers must still resolve through the launcher.
        val helper = ProcessBuilder(linker, File(wrappers, "zip").absolutePath, "probe-arg")
            .redirectErrorStream(true)
            .directory(scratch)
            .apply {
                environment().apply {
                    remove("LD_PRELOAD")
                    remove("LD_LIBRARY_PATH")
                    putAll(launcherEnvironment)
                }
            }
            .start()
        val helperOutput = helper.inputStream.bufferedReader().use { it.readText() }
        assertTrue("zip helper launcher timed out", helper.waitFor(30, TimeUnit.SECONDS))
        assertEquals(helperOutput, 0, helper.exitValue())
        assertTrue(helperOutput, helperOutput.contains("zip-helper:probe-arg:"))
        assertTrue(helperOutput, helperOutput.contains("libtina_exec_linker_ld_preload.so"))
    }
}

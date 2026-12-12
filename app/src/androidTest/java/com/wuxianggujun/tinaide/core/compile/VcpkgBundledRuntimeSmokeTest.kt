package com.wuxianggujun.tinaide.core.compile

import android.os.Build
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wuxianggujun.tinaide.core.packages.VcpkgRuntimeManager
import com.wuxianggujun.tinaide.core.util.NativeExecutableRunner
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Uses production APK assets in a disposable package without opening an Activity. */
@RunWith(AndroidJUnit4::class)
class VcpkgBundledRuntimeSmokeTest {
    @Test(timeout = 60_000)
    fun bundledRuntimeExtractsAndRunsWithoutBootstrapping() = runBlocking<Unit> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assertTrue("Use the disposable test package", context.packageName.endsWith(".nativedebugtest"))
        val stages = File(context.cacheDir, "vcpkg-bundled-runtime-stages.log")
        stages.writeText("${SystemClock.elapsedRealtime()} prepare:start\n", Charsets.UTF_8)
        withTimeout(50_000) {
            val catalog = context.assets.open("vcpkg/catalog.json").bufferedReader(Charsets.UTF_8).use {
                JSONObject(it.readText())
            }
            val manifest = context.assets.open("vcpkg/runtime.json").bufferedReader(Charsets.UTF_8).use {
                JSONObject(it.readText())
            }
            val manager = VcpkgRuntimeManager(context)
            val runtime = manager.prepare(Build.SUPPORTED_ABIS.first())
            stages.appendText("${SystemClock.elapsedRealtime()} prepare:complete\n", Charsets.UTF_8)
            val executable = File(runtime.root, "vcpkg")
            assertEquals(catalog.getString("revision"), runtime.root.name)
            assertEquals(catalog.getString("revision"), File(runtime.root, ".tina-source-ready").readText(Charsets.UTF_8))
            assertTrue(File(runtime.root, "scripts/buildsystems/vcpkg.cmake").isFile)
            val digest = MessageDigest.getInstance("SHA-256").digest(executable.readBytes())
                .joinToString("") { "%02x".format(it) }
            assertEquals(manifest.getString("cliSha256"), digest)

            val firstModified = executable.lastModified()
            assertEquals(runtime.root, manager.prepare(Build.SUPPORTED_ABIS.first()).root)
            assertEquals("Reuse the existing CLI", firstModified, executable.lastModified())
            stages.appendText("${SystemClock.elapsedRealtime()} reuse:verified\n", Charsets.UTF_8)
            val log = File(context.cacheDir, "vcpkg-bundled-runtime-smoke.log")
            val process = NativeExecutableRunner.createProcessBuilder(
                executable = executable.absolutePath,
                args = listOf("version", "--disable-metrics"),
                workingDir = runtime.root,
                nativeLibDir = context.applicationInfo.nativeLibraryDir,
                tmpDir = context.cacheDir.absolutePath,
                homeDir = context.filesDir.absolutePath,
                tinaExecContext = context,
            ).apply {
                environment().putAll(runtime.environment)
                environment()["VCPKG_ROOT"] = runtime.root.absolutePath
                environment()["VCPKG_FORCE_SYSTEM_BINARIES"] = "1"
                redirectErrorStream(true)
                redirectOutput(log)
            }.start()
            try {
                assertTrue("vcpkg version timed out", process.waitFor(10, TimeUnit.SECONDS))
                val output = log.readText(Charsets.UTF_8)
                assertEquals(output, 0, process.exitValue())
                assertTrue(output, output.contains("vcpkg package management program version"))
                stages.appendText("${SystemClock.elapsedRealtime()} version:verified\n", Charsets.UTF_8)
            } finally {
                if (process.isAlive) process.destroyForcibly()
            }
        }
    }
}

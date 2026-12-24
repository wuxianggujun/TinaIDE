package com.wuxianggujun.tinaide.core.proot

import android.os.Process as AndroidProcess
import android.system.Os
import android.system.OsConstants
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Opt-in app-domain probe for a locally supplied uProot fixture.
 *
 * The fixture is injected only into the androidTest APK (as
 * lib/arm64-v8a/libuproot.so) and is never part of the production APK. The
 * Ubuntu rootfs and probe directory are expected under the target app's
 * files/uproot-smoke directory.
 */
@RunWith(AndroidJUnit4::class)
@LargeTest
class UProotAppDomainSmokeTest {

    @Test(timeout = 60_000)
    fun ubuntuGuestSmokeRunsInApplicationDomain() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val target = instrumentation.targetContext
        val test = instrumentation.context
        val smokeDir = File(target.filesDir, "uproot-smoke")
        val rootfs = File(smokeDir, "rootfs")
        val probe = File(smokeDir, "probe")
        val testNativeDir = File(requireNotNull(test.applicationInfo.nativeLibraryDir))
        val uproot = File(testNativeDir, "libuproot.so")

        assumeTrue(
            "Install the local uProot app-domain fixture before running this opt-in test",
            uproot.isFile &&
                File(rootfs, "usr/bin/sh").isFile &&
                File(probe, "smoke.sh").isFile,
        )

        val domain = File("/proc/self/attr/current").readText().trim()
        val processUid = AndroidProcess.myUid()
        val targetUid = target.applicationInfo.uid
        assertTrue("Expected a normal application SELinux domain, got $domain", domain.startsWith("u:r:untrusted_app"))
        assertEquals("Instrumentation must run with the target app UID", targetUid, processUid)

        val outputFile = File(target.cacheDir, "uproot-app-domain-${UUID.randomUUID()}.log")
        val command = listOf(
            uproot.absolutePath,
            "-r", rootfs.absolutePath,
            "-b", "${probe.absolutePath}:/tina-probe",
            "-b", "/dev",
            "-b", "/proc",
            "-w", "/tina-probe/work dir",
            "-e", "TINA_SMOKE_VALUE=environment with spaces",
            "--kill-on-exit",
            "--",
            "/bin/sh",
            "/tina-probe/smoke.sh",
            "argument with spaces",
        )

        var process: Process? = null
        var startFailure: Throwable? = null
        var finished = false
        var exitCode = -1
        try {
            process = ProcessBuilder(command)
                .redirectErrorStream(true)
                .redirectOutput(outputFile)
                .start()
            finished = process.waitFor(45, TimeUnit.SECONDS)
            if (finished) {
                exitCode = process.exitValue()
            } else {
                process.destroy()
                if (!process.waitFor(1, TimeUnit.SECONDS)) {
                    process.destroyForcibly()
                    process.waitFor(1, TimeUnit.SECONDS)
                }
            }
        } catch (error: Throwable) {
            startFailure = error
            process?.destroyForcibly()
        } finally {
            outputFile.outputStream().use { }
        }

        val output = outputFile.readText()
        val report = buildString {
            appendLine("PROCESS_DOMAIN=$domain")
            appendLine("PROCESS_UID=$processUid")
            appendLine("TARGET_UID=$targetUid")
            appendLine("HOST_PAGE_SIZE=${Os.sysconf(OsConstants._SC_PAGE_SIZE)}")
            appendLine("RUNNER_PATH=${uproot.absolutePath}")
            appendLine("RUNNER_CAN_EXECUTE=${uproot.canExecute()}")
            appendLine("COMMAND=${command.joinToString(" ")}")
            appendLine("FINISHED=$finished")
            appendLine("EXIT_CODE=$exitCode")
            startFailure?.let { appendLine("START_FAILURE=${it.javaClass.name}: ${it.message}") }
            append(output)
        }
        File(smokeDir, "app-domain-result.txt").writeText(report)
        outputFile.delete()

        assertTrue("uProot failed to start:\n$report", startFailure == null)
        assertTrue("uProot timed out:\n$report", finished)
        assertEquals("uProot guest smoke failed:\n$report", 0, exitCode)
        for (marker in REQUIRED_PASS_MARKERS) {
            assertTrue("Missing '$marker' in uProot output:\n$report", output.contains(marker))
        }
        assertTrue("Guest is not AArch64:\n$report", output.contains("GUEST_ARCH=aarch64"))
        assertTrue("Guest did not report its page size:\n$report", output.contains("GUEST_PAGE_SIZE="))
    }

    private companion object {
        val REQUIRED_PASS_MARKERS = listOf(
            "PASS bind_cwd_read_write",
            "PASS environment_arguments",
            "PASS guest_libc",
            "PASS child_chain_16",
            "PASS parallel_children_4",
            "PASS guest_pty",
            "PASS package_tools_read_only",
            "PASS TINA_GUEST_SMOKE_OK",
        )
    }
}

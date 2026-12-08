package com.wuxianggujun.tinaide.core.proot

import com.google.common.truth.Truth.assertThat
import com.wuxianggujun.tinaide.core.linux.LinuxEnvironment
import com.wuxianggujun.tinaide.core.linux.LinuxExecutionResult
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.Test

class GuestInstalledPackagesTest {
    @Test
    fun `apt query returns only fully installed packages without error flags`(): Unit = runBlocking {
        val environment = environmentWithOutput(
            """
            ready	1.0	installed	ok
            removed	1.0	config-files	ok
            unpacked	1.0	unpacked	ok
            interrupted	1.0	half-configured	ok
            broken	1.0	installed	reinstreq
            """.trimIndent(),
        )

        val versions = GuestSystemPackageManager.queryInstalledVersions(
            linuxEnvironment = environment,
            packageManager = RootfsPackageManager.APT,
            packages = listOf("ready", "removed", "unpacked", "interrupted", "broken", "missing"),
        )

        assertThat(versions["ready"]).isEqualTo("1.0")
        listOf("removed", "unpacked", "interrupted", "broken", "missing").forEach { name ->
            assertThat(versions[name]).isNull()
        }
    }

    @Test
    fun `apt query must not trust a version without installation status`(): Unit = runBlocking {
        val versions = GuestSystemPackageManager.queryInstalledVersions(
            linuxEnvironment = environmentWithOutput("python3-pip\t24.0\n"),
            packageManager = RootfsPackageManager.APT,
            packages = listOf("python3-pip"),
        )

        assertThat(versions["python3-pip"]).isNull()
    }

    @Test
    fun `apt partial query can retain installed packages while reporting missing ones`(): Unit = runBlocking {
        val versions = GuestSystemPackageManager.queryInstalledVersions(
            linuxEnvironment = environmentWithOutput("python3\t3.12.3\tinstalled\tok\n", exitCode = 1),
            packageManager = RootfsPackageManager.APT,
            packages = listOf("python3", "python3-pip"),
        )

        assertThat(versions["python3"]).isEqualTo("3.12.3")
        assertThat(versions["python3-pip"]).isNull()
    }

    private fun environmentWithOutput(output: String, exitCode: Int = 0): LinuxEnvironment {
        val environment = mockk<LinuxEnvironment>()
        coEvery { environment.execute(any(), any(), any(), any(), any()) } returns
            LinuxExecutionResult(exitCode, output, "", 1)
        return environment
    }
}

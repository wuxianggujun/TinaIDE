package com.wuxianggujun.tinaide.core.packages.backend

import com.google.common.truth.Truth.assertThat
import com.wuxianggujun.tinaide.core.i18n.AppStrings
import com.wuxianggujun.tinaide.core.linux.LinuxExecutionResult
import com.wuxianggujun.tinaide.core.packages.model.InstallProgressEvent
import com.wuxianggujun.tinaide.core.packages.model.InstallResult
import com.wuxianggujun.tinaide.core.packages.model.UninstallResult
import com.wuxianggujun.tinaide.core.proot.PRootEnvironment
import com.wuxianggujun.tinaide.core.proot.RootfsPackageManager
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ApkPackageBackendTest {
    private val environment = mockk<PRootEnvironment>()
    private val backend = ApkPackageBackend(environment)
    private val gate = CompletableDeferred<Unit>()

    @Before fun setUp() {
        AppStrings.initialize(RuntimeEnvironment.getApplication())
        coEvery { environment.withRootfsOperationLock<Any?>(any()) } coAnswers {
            gate.await()
            firstArg<suspend () -> Any?>().invoke()
        }
        every { environment.isInstalled() } returns true
    }

    @Test fun queuedMutationsObserveRemovalAndCancelledInstallReleasesBusyFlag() = runBlocking {
        val events = mutableListOf<InstallProgressEvent>()
        val cancelled = async(start = CoroutineStart.UNDISPATCHED) { backend.install("git", "git", "1", events::add) }
        cancelled.cancelAndJoin()
        val install = async(start = CoroutineStart.UNDISPATCHED) { backend.install("git", "git", "1", events::add) }
        val uninstall = async(start = CoroutineStart.UNDISPATCHED) { backend.uninstall("git", "git") }
        verify(exactly = 0) { environment.isInstalled() }
        every { environment.isInstalled() } returns false
        gate.complete(Unit)
        withTimeout(5_000) {
            assertThat(install.await()).isInstanceOf(InstallResult.Failure::class.java)
            assertThat(uninstall.await()).isInstanceOf(UninstallResult.Failure::class.java)
        }
        verify(exactly = 2) { environment.isInstalled() }
        assertThat(events.single()).isInstanceOf(InstallProgressEvent.Failed::class.java)
        coVerify(exactly = 0) { environment.execute(any(), any(), any(), any(), any()) }
    }

    @Test fun timeoutWithZeroExitCodeStopsIndexUpdateAndFailsRemoval() = runBlocking {
        gate.complete(Unit)
        every { environment.getActiveGuestPackageManager() } returns RootfsPackageManager.APT
        coEvery { environment.queryInstalledPackageVersions(any()) } returns emptyMap()
        coEvery { environment.execute(any(), any(), any(), any(), any()) } returns
            LinuxExecutionResult(0, "", "", 1, timedOut = true)
        assertThat(backend.install("git", "git", "1") {}).isInstanceOf(InstallResult.Failure::class.java)
        assertThat(backend.uninstall("git", "git")).isInstanceOf(UninstallResult.Failure::class.java)
        coVerify(exactly = 2) { environment.execute(any(), any(), any(), any(), any()) }
    }
}

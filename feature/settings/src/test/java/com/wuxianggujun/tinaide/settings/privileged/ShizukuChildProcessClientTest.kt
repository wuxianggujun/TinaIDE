package com.wuxianggujun.tinaide.settings.privileged

import android.app.Application
import android.content.ComponentName
import android.content.ServiceConnection
import android.content.pm.PackageManager
import com.google.common.truth.Truth.assertThat
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import rikka.shizuku.Shizuku

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ShizukuChildProcessClientTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val permissionListener = slot<Shizuku.OnRequestPermissionResultListener>()
    private val code = slot<Int>()

    @Before
    fun setUp() {
        Dispatchers.setMain(StandardTestDispatcher())
        mockkStatic(Shizuku::class)
        every { Shizuku.pingBinder() } returns true
        every { Shizuku.isPreV11() } returns false
        every { Shizuku.getVersion() } returns 13
        every { Shizuku.checkSelfPermission() } returns PackageManager.PERMISSION_DENIED
        every { Shizuku.shouldShowRequestPermissionRationale() } returns false
        every { Shizuku.addRequestPermissionResultListener(capture(permissionListener)) } just Runs
        every { Shizuku.removeRequestPermissionResultListener(any()) } returns true
        every { Shizuku.addBinderDeadListener(any()) } just Runs
        every { Shizuku.removeBinderDeadListener(any()) } returns true
        every { Shizuku.requestPermission(capture(code)) } just Runs
        every { Shizuku.unbindUserService(any(), any(), any()) } just Runs
    }

    @After
    fun tearDown() {
        unmockkStatic(Shizuku::class)
        Dispatchers.resetMain()
    }

    @Test
    fun noManagerNeverRequestsPermissionOrBinds() = runTest {
        every { Shizuku.pingBinder() } returns false
        val error = runCatching { ShizukuChildProcessClient.execute(context, ChildProcessOperation.RELAX) }.exceptionOrNull()
        assertThat(error).isInstanceOf(ManagerUnavailable::class.java)
        verify(exactly = 0) { Shizuku.requestPermission(any()) }
        verify(exactly = 0) { Shizuku.bindUserService(any(), any()) }
    }

    @Test
    fun deniedOrUnrelatedGrantCannotDispatchCommand() = runTest {
        var failure: Throwable? = null
        val request = launch {
            failure = runCatching { ShizukuChildProcessClient.execute(context, ChildProcessOperation.RELAX) }.exceptionOrNull()
        }
        runCurrent()
        permissionListener.captured.onRequestPermissionResult(code.captured + 1, PackageManager.PERMISSION_GRANTED)
        runCurrent()
        assertThat(request.isActive).isTrue()
        permissionListener.captured.onRequestPermissionResult(code.captured, PackageManager.PERMISSION_DENIED)
        request.join()
        assertThat(failure).isInstanceOf(SecurityException::class.java)
        verify(exactly = 0) { Shizuku.bindUserService(any(), any()) }
        verify(exactly = 1) { Shizuku.removeRequestPermissionResultListener(permissionListener.captured) }
    }

    @Test
    fun leavingDuringPermissionPromptDoesNotRunALateGrant() = runTest {
        val request = launch { ShizukuChildProcessClient.execute(context, ChildProcessOperation.RELAX) }
        runCurrent()
        request.cancelAndJoin()
        permissionListener.captured.onRequestPermissionResult(code.captured, PackageManager.PERMISSION_GRANTED)
        runCurrent()
        verify(exactly = 0) { Shizuku.bindUserService(any(), any()) }
        verify(exactly = 1) { Shizuku.removeRequestPermissionResultListener(permissionListener.captured) }
    }

    @Test
    fun bindTimeoutReleasesConnectionWithoutExecuting() = runTest {
        every { Shizuku.checkSelfPermission() } returns PackageManager.PERMISSION_GRANTED
        every { Shizuku.bindUserService(any(), any()) } just Runs
        val error = runCatching { ShizukuChildProcessClient.execute(context, ChildProcessOperation.RELAX) }.exceptionOrNull()
        assertThat(error).isInstanceOf(IllegalStateException::class.java)
        verify(exactly = 1) { Shizuku.unbindUserService(any(), any(), true) }
        verify(exactly = 1) { Shizuku.unbindUserService(any(), any(), false) }
    }

    @Test
    fun grantedRequestDispatchesOnlySelectedOperationAndClosesService() = runTest {
        val calls = mutableListOf<ChildProcessOperation>()
        val service = object : IChildProcessSettings.Stub() {
            override fun readOverride(): String { calls.add(ChildProcessOperation.READ); return "true" }
            override fun relaxAndRead(): String { calls.add(ChildProcessOperation.RELAX); return "false" }
            override fun clearAndRead(): String { calls.add(ChildProcessOperation.CLEAR_OVERRIDE); return "null" }
            override fun destroy() = Unit
        }
        every { Shizuku.requestPermission(any()) } answers {
            permissionListener.captured.onRequestPermissionResult(firstArg(), PackageManager.PERMISSION_GRANTED)
        }
        every { Shizuku.bindUserService(any(), any()) } answers {
            secondArg<ServiceConnection>().onServiceConnected(ComponentName(context, ChildProcessUserService::class.java), service)
        }
        assertThat(ShizukuChildProcessClient.execute(context, ChildProcessOperation.RELAX)).isEqualTo("false")
        assertThat(calls).containsExactly(ChildProcessOperation.RELAX)
        verify(exactly = 1) { Shizuku.removeRequestPermissionResultListener(any()) }
        verify(exactly = 1) { Shizuku.unbindUserService(any(), any(), true) }
    }
}

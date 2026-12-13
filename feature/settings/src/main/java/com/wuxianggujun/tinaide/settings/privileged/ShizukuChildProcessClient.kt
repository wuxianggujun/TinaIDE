package com.wuxianggujun.tinaide.settings.privileged

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.Process
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import timber.log.Timber

internal class ManagerUnavailable : IllegalStateException("No compatible Shizuku service")

internal object ShizukuChildProcessClient {
    private const val MIN_SERVICE_VERSION = 12 // Non-daemon UserService support.
    private const val SERVICE_VERSION = 1
    private const val PERMISSION_TIMEOUT_MS = 60_000L
    private const val BIND_TIMEOUT_MS = 10_000L
    private val lock = Mutex()
    private var nextRequestCode = 1000

    suspend fun execute(context: Context, operation: ChildProcessOperation): String =
        withContext(Dispatchers.Main.immediate) {
            lock.withLock {
                if (!Shizuku.pingBinder() || Shizuku.isPreV11() || Shizuku.getVersion() < MIN_SERVICE_VERSION) {
                    throw ManagerUnavailable()
                }
                ensurePermission()
                runWithService(context.applicationContext, operation)
            }
        }

    private suspend fun ensurePermission() {
        if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) return
        if (Shizuku.shouldShowRequestPermissionRationale()) throw SecurityException("Grant access in manager")

        // A late response to a dismissed dialog must not authorize a different pending action.
        val code = nextRequestCode++
        val result = CompletableDeferred<Int>()
        val listener = Shizuku.OnRequestPermissionResultListener { requestCode, grant ->
            if (requestCode == code) result.complete(grant)
        }
        val dead = Shizuku.OnBinderDeadListener { result.completeExceptionally(ManagerUnavailable()) }
        Shizuku.addRequestPermissionResultListener(listener)
        Shizuku.addBinderDeadListener(dead)
        try {
            Shizuku.requestPermission(code)
            val grant = withTimeoutOrNull(PERMISSION_TIMEOUT_MS) { result.await() }
                ?: throw IllegalStateException("Shizuku permission request timed out")
            if (grant != PackageManager.PERMISSION_GRANTED) throw SecurityException("Shizuku permission denied")
        } finally {
            Shizuku.removeBinderDeadListener(dead)
            Shizuku.removeRequestPermissionResultListener(listener)
        }
    }

    private suspend fun runWithService(context: Context, operation: ChildProcessOperation): String {
        val args = Shizuku.UserServiceArgs(ComponentName(context, ChildProcessUserService::class.java))
            .tag("child-process-settings-${Process.myUid()}")
            .processNameSuffix("child_process_settings")
            .daemon(false)
            .version(SERVICE_VERSION)
        val ready = CompletableDeferred<IChildProcessSettings>()
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                ready.complete(IChildProcessSettings.Stub.asInterface(binder))
            }

            override fun onServiceDisconnected(name: ComponentName) {
                ready.completeExceptionally(ManagerUnavailable())
            }
        }
        val dead = Shizuku.OnBinderDeadListener { ready.completeExceptionally(ManagerUnavailable()) }
        Shizuku.addBinderDeadListener(dead)
        try {
            Shizuku.bindUserService(args, connection)
            val service = withTimeoutOrNull(BIND_TIMEOUT_MS) { ready.await() }
                ?: throw IllegalStateException("Shizuku UserService did not connect")
            return withContext(Dispatchers.IO) {
                when (operation) {
                    ChildProcessOperation.READ -> service.readOverride()
                    ChildProcessOperation.RELAX -> service.relaxAndRead()
                    ChildProcessOperation.CLEAR_OVERRIDE -> service.clearAndRead()
                }
            }
        } finally {
            Shizuku.removeBinderDeadListener(dead)
            // Detach the local callback (also on bind timeout), then stop the privileged process.
            for (remove in listOf(false, true)) {
                try {
                    Shizuku.unbindUserService(args, connection, remove)
                } catch (e: RuntimeException) {
                    Timber.w(e, "Could not unbind child process settings service (remove=%s)", remove)
                }
            }
        }
    }
}

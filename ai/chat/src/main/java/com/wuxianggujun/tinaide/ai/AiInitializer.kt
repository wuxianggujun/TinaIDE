package com.wuxianggujun.tinaide.ai

import android.app.Application
import android.util.Log
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationManagerCompat
import com.whl.quickjs.android.QuickJSLoader
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import me.rerere.common.android.appTempFolder
import com.wuxianggujun.tinaide.ai.data.datastore.SettingsStore
import com.wuxianggujun.tinaide.ai.data.files.FileFolders
import com.wuxianggujun.tinaide.ai.data.files.FilesManager
import com.wuxianggujun.tinaide.ai.data.repository.WorkspaceRepository
import com.wuxianggujun.tinaide.ai.di.appModule
import com.wuxianggujun.tinaide.ai.di.dataSourceModule
import com.wuxianggujun.tinaide.ai.di.repositoryModule
import com.wuxianggujun.tinaide.ai.di.viewModelModule
import com.wuxianggujun.tinaide.ai.utils.DatabaseUtil
import me.rerere.workspace.WorkspaceManager
import org.koin.core.context.GlobalContext
import org.koin.core.context.loadKoinModules

object AiInitializer {
    private const val TAG = "AiInitializer"

    @Volatile
    private var initialized = false

    fun initializeEmbedded(application: Application) {
        synchronized(this) {
            if (initialized) return
            loadKoinModules(listOf(appModule, viewModelModule, dataSourceModule, repositoryModule))
            initializeAfterKoin(application)
            initialized = true
        }
    }

    private fun initializeAfterKoin(application: Application) {
        application.createNotificationChannel()
        DatabaseUtil.setCursorWindowSize(32 * 1024 * 1024)

        runCatching {
            QuickJSLoader.init()
        }.onFailure { error ->
            Log.w(TAG, "QuickJSLoader.init failed", error)
        }

        application.deleteTempFiles()
        application.cleanupToolOutputs()
        application.cleanupWorkspaceTempDirs()
        application.checkWorkspaceIntegrity()
        application.syncManagedFiles()
        incrementLaunchCount()
    }

    private fun incrementLaunchCount() {
        get<AppScope>().launch {
            runCatching {
                val store = get<SettingsStore>()
                val current = store.settingsFlowRaw.first()
                store.update(current.copy(launchCount = current.launchCount + 1))
                Log.i(TAG, "incrementLaunchCount: ${store.settingsFlowRaw.first().launchCount}")
            }.onFailure { error ->
                Log.e(TAG, "incrementLaunchCount failed", error)
            }
        }
    }

    private fun Application.cleanupWorkspaceTempDirs() {
        get<AppScope>().launch(Dispatchers.IO) {
            runCatching {
                get<WorkspaceManager>().cleanupAllTempDirs()
            }.onFailure { error ->
                Log.e(TAG, "cleanupWorkspaceTempDirs failed", error)
            }
        }
    }

    private fun Application.checkWorkspaceIntegrity() {
        get<AppScope>().launch(Dispatchers.IO) {
            runCatching {
                get<WorkspaceRepository>().checkIntegrity()
            }.onFailure { error ->
                Log.e(TAG, "checkWorkspaceIntegrity failed", error)
            }
        }
    }

    private fun Application.deleteTempFiles() {
        get<AppScope>().launch(Dispatchers.IO) {
            val dir = appTempFolder
            if (dir.exists()) {
                dir.deleteRecursively()
            }
        }
    }

    private fun Application.cleanupToolOutputs() {
        get<AppScope>().launch(Dispatchers.IO) {
            runCatching {
                val dir = File(filesDir, FileFolders.TOOL_OUTPUTS)
                if (dir.exists()) {
                    dir.deleteRecursively()
                }
            }
        }
    }

    private fun Application.syncManagedFiles() {
        get<AppScope>().launch(Dispatchers.IO) {
            runCatching {
                get<FilesManager>().syncFolder()
            }.onFailure { error ->
                Log.e(TAG, "syncManagedFiles failed", error)
            }
        }
    }

    private fun Application.createNotificationChannel() {
        val notificationManager = NotificationManagerCompat.from(this)
        val chatCompletedChannel = NotificationChannelCompat
            .Builder(
                CHAT_COMPLETED_NOTIFICATION_CHANNEL_ID,
                NotificationManagerCompat.IMPORTANCE_HIGH
            )
            .setName(getString(R.string.notification_channel_chat_completed))
            .setVibrationEnabled(true)
            .build()
        notificationManager.createNotificationChannel(chatCompletedChannel)

        val chatLiveUpdateChannel = NotificationChannelCompat
            .Builder(
                CHAT_LIVE_UPDATE_NOTIFICATION_CHANNEL_ID,
                NotificationManagerCompat.IMPORTANCE_LOW
            )
            .setName(getString(R.string.notification_channel_chat_live_update))
            .setVibrationEnabled(false)
            .build()
        notificationManager.createNotificationChannel(chatLiveUpdateChannel)

    }

    private inline fun <reified T : Any> get(): T = GlobalContext.get().get()
}

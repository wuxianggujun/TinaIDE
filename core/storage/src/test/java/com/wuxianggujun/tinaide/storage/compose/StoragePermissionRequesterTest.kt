package com.wuxianggujun.tinaide.storage.compose

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import com.google.common.truth.Truth.assertThat
import com.wuxianggujun.tinaide.storage.DeniedAllFilesAccessEnvironment
import com.wuxianggujun.tinaide.storage.StorageManager
import io.mockk.every
import io.mockk.mockk
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE, shadows = [DeniedAllFilesAccessEnvironment::class])
class StoragePermissionRequesterTest {
    @Test
    @Config(sdk = [29])
    fun legacyReadGrantAloneDoesNotGrantPublicProjectWriteAccess() {
        val context = mockk<Context>()
        every { context.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) } returns PackageManager.PERMISSION_GRANTED
        every { context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) } returns PackageManager.PERMISSION_DENIED
        val permissions = mutableListOf<String>()

        StoragePermissionRequester(
            storageManager = StorageManager(context),
            launchSettings = { error("Android 10 should request runtime permissions") },
            launchRuntime = { permissions.addAll(it) },
            onResult = { error("Wait for the runtime result") },
        ).request()

        assertThat(permissions).containsExactly(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE)
    }

    @Test
    fun missingAppSettingsOpensGlobalListAndWaitsForReturn() {
        val launches = mutableListOf<Intent>()
        val context = RuntimeEnvironment.getApplication()
        StoragePermissionRequester(
            storageManager = StorageManager(context),
            launchSettings = {
                launches += it
                if (it.action == Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION) throw ActivityNotFoundException()
            },
            launchRuntime = { error("Android 11+ must not request legacy permissions") },
            onResult = { error("Wait for the global settings result") },
        ).request()

        assertThat(launches.map { it.action }).containsExactly(
            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
            Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION,
        ).inOrder()
        assertThat(launches.first().dataString).isEqualTo("package:${context.packageName}")
        assertThat(launches.last().data).isNull()
    }

    @Test
    fun managementUsesTheSameSettingsFallbackWithoutReportingARequestResult() {
        val managementActions = mutableListOf<String?>()
        val requester = StoragePermissionRequester(
            storageManager = StorageManager(RuntimeEnvironment.getApplication()),
            launchSettings = { error("Do not start a permission request") },
            launchRuntime = { error("Do not start a runtime permission request") },
            onResult = { error("Do not report a permission request result") },
            launchManagementSettings = {
                managementActions += it.action
                if (it.action == Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION) throw SecurityException()
            },
        )

        assertThat(requester.openSettingsForManagement()).isTrue()
        assertThat(managementActions).containsExactly(
            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
            Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION,
        ).inOrder()
    }

    @Test
    fun bothSettingsScreensBlockedReportsDenialOnce() {
        val results = mutableListOf<Boolean>()
        var attempts = 0
        StoragePermissionRequester(
            storageManager = StorageManager(RuntimeEnvironment.getApplication()),
            launchSettings = {
                attempts++
                throw SecurityException("settings unavailable")
            },
            launchRuntime = { error("Android 11+ must not request legacy permissions") },
            onResult = { results += it },
        ).request()

        assertThat(attempts).isEqualTo(2)
        assertThat(results).containsExactly(false)
    }
}

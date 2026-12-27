package com.wuxianggujun.tinaide.core.proot

import android.content.Context
import com.google.common.truth.Truth.assertThat
import com.wuxianggujun.tinaide.core.config.ConfigManager
import com.wuxianggujun.tinaide.storage.ProjectPaths
import java.io.File
import kotlin.io.path.createTempDirectory
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RootfsProfileStoreTest {
    private lateinit var context: Context
    private lateinit var testDir: File
    private lateinit var store: RootfsProfileStore

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication().applicationContext
        File(ProjectPaths.getPRootRoot(context), "rootfs_profiles.json").delete()
        testDir = createTempDirectory("rootfs-profile-store").toFile()
        store = RootfsProfileStore(
            context = context,
            configManager = ConfigManager(context, File(testDir, "config.json")),
        )
    }

    @After
    fun tearDown() {
        File(ProjectPaths.getPRootRoot(context), "rootfs_profiles.json").delete()
        testDir.deleteRecursively()
    }

    @Test
    fun deletingProfileOnlyRemovesManagedRootfsAndPreservesExternalDirectories() {
        val managedRoot = File(SelfHostedLinuxDistroRuntime.defaultRuntimeDir(context), "installed-rootfs")
        val managed = File(managedRoot, "ubuntu-test").apply { mkdirs() }
        val outside = File(testDir, "other").apply { mkdirs() }
        val marker = File(outside, "keep").apply { writeText("keep") }
        val profile = profile("linux-distro:ubuntu", "ubuntu", RootfsPackageManager.APT)
        for (dir in listOf(managedRoot, outside, managed)) {
            store.upsertProfile(profile.copy(rootfsPath = dir.absolutePath), makeActive = true)
            store.deleteProfile(profile.id)
            assertThat(managedRoot.exists()).isTrue()
            assertThat(managed.exists()).isEqualTo(dir != managed)
            assertThat(marker.readText()).isEqualTo("keep")
        }
    }

    @Test
    fun activeProfileForDistro_shouldResolveUbuntuWithoutUsingAnotherDistro() {
        val debian = profile(
            id = "linux-distro:debian",
            distroId = "debian",
            packageManager = RootfsPackageManager.APT,
        )
        val ubuntu = profile(
            id = "linux-distro:ubuntu",
            distroId = "ubuntu",
            packageManager = RootfsPackageManager.APT,
        )

        store.upsertProfile(debian, makeActive = true)
        store.upsertProfile(ubuntu, makeActive = false)

        assertThat(store.getActiveProfile().id).isEqualTo(debian.id)
        assertThat(store.getActiveProfileForDistro("ubuntu")?.id).isEqualTo(ubuntu.id)
        assertThat(store.listProfilesForDistro("ubuntu").map { profile -> profile.id })
            .containsExactly(ubuntu.id)
    }

    @Test
    fun activeProfileForDistro_shouldPreferTheExplicitlySelectedUbuntuProfile() {
        val first = profile(
            id = "linux-distro:ubuntu",
            distroId = "ubuntu",
            packageManager = RootfsPackageManager.APT,
        )
        val second = profile(
            id = "linux-distro:ubuntu-secondary",
            distroId = "ubuntu",
            packageManager = RootfsPackageManager.APT,
        )

        store.upsertProfile(first, makeActive = true)
        store.upsertProfile(second, makeActive = false)
        store.setActiveProfileForDistro(profileId = second.id, distroId = "ubuntu")

        assertThat(store.getActiveProfileForDistro("ubuntu")?.id).isEqualTo(second.id)
    }

    @Test
    fun setActiveProfileForDistro_shouldRejectProfilesFromAnotherDistro() {
        val debian = profile(
            id = "linux-distro:debian",
            distroId = "debian",
            packageManager = RootfsPackageManager.APT,
        )
        store.upsertProfile(debian, makeActive = true)

        assertThrows(IllegalArgumentException::class.java) {
            store.setActiveProfileForDistro(profileId = debian.id, distroId = "ubuntu")
        }
    }

    @Test
    fun isInstalled_shouldRequireSuccessfulBootstrapMarker() {
        val rootfs = File(testDir, "ready-rootfs").apply { mkdirs() }
        File(rootfs, "bin/sh").apply {
            parentFile?.mkdirs()
            writeText("shell", Charsets.UTF_8)
        }
        val installedProfile = profile(
            id = "linux-distro:ready-rootfs",
            distroId = "ubuntu",
            packageManager = RootfsPackageManager.APT,
        ).copy(rootfsPath = rootfs.absolutePath)

        assertThat(store.isInstalled(installedProfile)).isFalse()

        RootfsBootstrapStateStore.markComplete(rootfs)

        assertThat(store.isInstalled(installedProfile)).isTrue()
        RootfsBootstrapStateStore.clear(rootfs)
        assertThat(store.isInstalled(installedProfile)).isFalse()
    }

    private fun profile(
        id: String,
        distroId: String,
        packageManager: RootfsPackageManager,
    ): RootfsProfile = RootfsProfile(
        id = id,
        displayName = distroId.replaceFirstChar(Char::uppercase),
        distroId = distroId,
        distroName = distroId,
        rootfsPath = File(testDir, distroId).absolutePath,
        sourceType = RootfsSourceType.LINUX_DISTRO,
        packageManager = packageManager,
        createdAt = 1L,
        updatedAt = 1L,
    )
}

package com.wuxianggujun.tinaide.core.proot

import android.content.Context
import com.google.common.truth.Truth.assertThat
import com.wuxianggujun.tinaide.storage.ProjectPaths
import java.io.File
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PRootManagerTest {

    private lateinit var context: Context
    private lateinit var nativeLibDir: File
    private lateinit var rootfsDir: File

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        nativeLibDir = File(context.filesDir, "native-libs").resetDirectory()
        rootfsDir = File(context.filesDir, "test-rootfs").resetDirectory()
        ProjectPaths.getPRootRoot(context).resetDirectory()

        context.applicationInfo.nativeLibraryDir = nativeLibDir.absolutePath
        File(nativeLibDir, "libproot.so").writeBytes(byteArrayOf(0x7F, 0x45, 0x4C, 0x46))
        File(nativeLibDir, "libproot-loader.so").writeText("loader", Charsets.UTF_8)
    }

    @Test
    fun buildExecEnvironment_shouldApplyCachedLaunchConfigWithoutOuterLdPreload() {
        File(ProjectPaths.getPRootRoot(context), "proot-launch-config.txt").apply {
            parentFile?.mkdirs()
            writeText("${PRootManager.LAUNCH_CONFIG_VERSION}|linker", Charsets.UTF_8)
        }
        val manager = PRootManager(context, rootfsDir.absolutePath)

        val env = manager.buildExecEnvironment(
            extraEnv = mapOf(
                "LANG" to "C.UTF-8",
                "CUSTOM_ENV" to "1",
            ),
        )

        assertThat(env).containsEntry("ROOTFS_PATH", rootfsDir.absolutePath)
        assertThat(env).containsEntry("PROOT_BIN", File(nativeLibDir, "libproot.so").absolutePath)
        assertThat(env).containsEntry("PROOT_LOADER", File(nativeLibDir, "libproot-loader.so").absolutePath)
        assertThat(env).containsEntry("PROOT_LAUNCH_MODE", "linker")
        assertThat(env).containsEntry("PROJECTS_HOST_DIR", ProjectPaths.getPrivateProjectsRoot(context).absolutePath)
        assertThat(env).containsEntry("PUBLIC_PROJECTS_HOST_DIR", ProjectPaths.getPublicProjectsRoot(context).absolutePath)
        assertThat(env).containsEntry("WORKSPACE_HOST_DIR", ProjectPaths.getWorkspaceRoot(context).absolutePath)
        assertThat(env).containsEntry("LANG", "C.UTF-8")
        assertThat(env).containsEntry("CUSTOM_ENV", "1")
        assertThat(env).containsEntry("HOME", "/root")
        assertThat(env).containsEntry("TINA_BASE", context.filesDir.absolutePath)
        assertThat(env).doesNotContainKey("LD_PRELOAD")
    }

    @Test
    fun buildExecEnvironment_shouldIgnoreInvalidCachedLaunchConfig() {
        File(ProjectPaths.getPRootRoot(context), "proot-launch-config.txt").apply {
            parentFile?.mkdirs()
            writeText("${PRootManager.LAUNCH_CONFIG_VERSION}|invalid", Charsets.UTF_8)
        }
        val manager = PRootManager(context, rootfsDir.absolutePath)

        val env = manager.buildExecEnvironment()

        assertThat(env).doesNotContainKey("PROOT_LAUNCH_MODE")
        assertThat(env).containsEntry("PROOT_BIN", File(nativeLibDir, "libproot.so").absolutePath)
    }

    @Test
    fun buildPRootCommandLine_shouldUseInitScriptWrapperAndPreserveCommand() {
        val manager = PRootManager(context, rootfsDir.absolutePath)
        val command = listOf("/bin/sh", "-lc", "echo ok")

        val prootCommand = manager.buildPRootCommandLine(command, workDir = "/workspace")

        assertThat(prootCommand.take(2)).containsExactly(
            "/system/bin/sh",
            File(ProjectPaths.getPRootRoot(context), "init-proot.sh").absolutePath,
        ).inOrder()
        assertThat(prootCommand.drop(2)).containsExactlyElementsIn(command).inOrder()
    }

    @Test
    fun initScript_isRepairedOnUpgrade_reusedAcrossLaunches_andRestoredAfterDeletion() {
        val file = File(ProjectPaths.getPRootRoot(context), "init-proot.sh")
        val asset = context.assets.open("proot/init-proot.sh").use { it.readBytes() }
        file.writeBytes(ByteArray(asset.size)) // Same length as the new asset.
        val manager = PRootManager(context, rootfsDir.absolutePath)
        fun launch(manager: PRootManager) = manager.buildPRootCommandLine(listOf("/bin/true"), "/")
        launch(manager)
        assertThat(file.readBytes()).isEqualTo(asset)

        val oldTime = 1_600_000_000_000L
        assertThat(file.setLastModified(oldTime)).isTrue()
        launch(manager)
        launch(PRootManager(context, rootfsDir.absolutePath))
        assertThat(file.lastModified()).isEqualTo(oldTime)
        assertThat(file.delete()).isTrue()
        launch(manager)
        assertThat(file.readBytes()).isEqualTo(asset)
    }

    @Test
    fun probe_requiresSuccessfulExitAndMarkerOnItsOwnStdoutLine() {
        val marker = "__TINA_PROOT_OK__"
        assertThat(PRootManager.isSuccessfulLaunchProbe(0, "$marker\n")).isTrue()
        assertThat(PRootManager.isSuccessfulLaunchProbe(0, "debug: /bin/true && echo $marker")).isFalse()
        assertThat(PRootManager.isSuccessfulLaunchProbe(0, "")).isFalse()
        assertThat(PRootManager.isSuccessfulLaunchProbe(127, marker)).isFalse()
        assertThat(PRootManager.isSuccessfulLaunchProbe(null, marker)).isFalse()
    }

    @Test
    fun isInstalled_shouldRequireBootstrapMarker() {
        File(rootfsDir, "bin/sh").apply {
            parentFile?.mkdirs()
            writeText("shell", Charsets.UTF_8)
        }
        val manager = PRootManager(context, rootfsDir.absolutePath)

        assertThat(manager.isInstalled()).isFalse()

        RootfsBootstrapStateStore.markComplete(rootfsDir)

        assertThat(manager.isInstalled()).isTrue()
    }

    @Test
    fun toGuestPath_shouldMapManagedProjectRoots() {
        val manager = PRootManager(context, rootfsDir.absolutePath)
        val projectFile = File(ProjectPaths.getPrivateProjectsRoot(context), "demo/main.c")
        val workspaceFile = File(ProjectPaths.getWorkspaceRoot(context), "build/out.o")
        val publicProjectFile = File(ProjectPaths.getPublicProjectsRoot(context), "shared/main.c")

        assertThat(manager.toGuestPath(projectFile.absolutePath)).isEqualTo("/projects/demo/main.c")
        assertThat(manager.toGuestPath(workspaceFile.absolutePath)).isEqualTo("/workspace/build/out.o")
        assertThat(manager.toGuestPath(publicProjectFile.absolutePath)).isEqualTo("/external-projects/shared/main.c")
        assertThat(manager.toGuestPath("/workspace/build/out.o")).isEqualTo("/workspace/build/out.o")
    }

    @Test
    fun buildHostLaunchPlan_shouldMapPublicProjectWorkingDirectory() {
        val manager = PRootManager(context, rootfsDir.absolutePath)
        val publicProject = File(ProjectPaths.getPublicProjectsRoot(context), "Locat-Industry-v1")

        val plan = manager.buildHostLaunchPlan(
            command = listOf("/bin/sh"),
            workDir = publicProject.absolutePath,
        )

        assertThat(plan.environment).containsEntry("WORK_DIR", "/external-projects/Locat-Industry-v1")
        assertThat(plan.environment).containsEntry("PUBLIC_PROJECTS_HOST_DIR", publicProject.parent)
        assertThat(plan.argv.last()).isEqualTo("/bin/sh")
    }

    private fun File.resetDirectory(): File {
        deleteRecursively()
        mkdirs()
        return this
    }
}

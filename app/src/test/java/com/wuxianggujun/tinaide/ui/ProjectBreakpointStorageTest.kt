package com.wuxianggujun.tinaide.ui

import android.app.Application
import com.google.common.truth.Truth.assertThat
import com.wuxianggujun.tinaide.core.debug.Breakpoint
import java.io.File
import java.security.MessageDigest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], manifest = Config.NONE)
class ProjectBreakpointStorageTest {
    @Test fun persistsOnlyProjectLocalConfigurationAndDropsRuntimeState() {
        val app = RuntimeEnvironment.getApplication()
        val a = File(app.filesDir, "项目").apply { mkdirs() }
        val b = File(app.filesDir, "项目二").apply { mkdirs() }
        val file = File(a, "源 码.cpp").apply { createNewFile() }
        val other = File(b, "源 码.cpp").apply { createNewFile() }
        val storage = ProjectBreakpointStorage(app, a)
        val point = Breakpoint(12, file.path, 4, false, "i == 2", 11, 0x123L, true, 3)
        storage.save(listOf(point, point.copy(file = other.path), point.copy(file = File(a, "missing").path)))
        assertThat(ProjectBreakpointStorage(app, a).read()).containsExactly(
            Breakpoint(0, file.path, 4, false, condition = "i == 2", ignoreCount = 3)
        )
        assertThat(ProjectBreakpointStorage(app, b).read()).isEmpty()
        storage.save(emptyList())
        assertThat(storage.read()).isEmpty()
    }

    @Test fun readsLegacyRowsWithoutConditionOrIgnoreCount() {
        val app = RuntimeEnvironment.getApplication()
        val root = File(app.filesDir, "legacy-project").apply { mkdirs() }
        val file = File(root, "legacy.cpp").apply { createNewFile() }
        val key = MessageDigest.getInstance("SHA-256").digest(root.absolutePath.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        app.getSharedPreferences("tinaide_project_breakpoints", android.content.Context.MODE_PRIVATE)
            .edit().putStringSet(key, setOf("1\t8\tlegacy.cpp")).commit()

        assertThat(ProjectBreakpointStorage(app, root).read()).containsExactly(
            Breakpoint(0, file.absolutePath, 8)
        )
    }

    @Test fun persistenceCanBeDisabledPerProjectAndReenabled() {
        val app = RuntimeEnvironment.getApplication()
        val root = File(app.filesDir, "optional-persistence").apply { mkdirs() }
        val file = File(root, "main.cpp").apply { createNewFile() }
        val storage = ProjectBreakpointStorage(app, root)
        val point = Breakpoint(1, file.absolutePath, 2, condition = "ready", ignoreCount = 4)
        storage.save(listOf(point))

        storage.setPersistenceEnabled(false)
        storage.save(listOf(point))
        assertThat(ProjectBreakpointStorage(app, root).read()).isEmpty()

        storage.setPersistenceEnabled(true)
        storage.save(listOf(point))
        assertThat(ProjectBreakpointStorage(app, root).read()).containsExactly(
            Breakpoint(0, file.absolutePath, 2, condition = "ready", ignoreCount = 4)
        )
    }
}

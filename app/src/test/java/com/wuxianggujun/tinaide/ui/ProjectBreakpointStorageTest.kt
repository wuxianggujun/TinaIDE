package com.wuxianggujun.tinaide.ui

import android.app.Application
import com.google.common.truth.Truth.assertThat
import com.wuxianggujun.tinaide.core.debug.Breakpoint
import java.io.File
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], manifest = Config.NONE)
class ProjectBreakpointStorageTest {
    @Test fun persistsOnlyProjectLocalLocationsAndEnabledState() {
        val app = RuntimeEnvironment.getApplication()
        val a = File(app.filesDir, "项目").apply { mkdirs() }
        val b = File(app.filesDir, "项目二").apply { mkdirs() }
        val file = File(a, "源 码.cpp").apply { createNewFile() }
        val other = File(b, "源 码.cpp").apply { createNewFile() }
        val storage = ProjectBreakpointStorage(app, a)
        val point = Breakpoint(12, file.path, 4, false, "i == 2", 11, 0x123L, true, 3)
        storage.save(listOf(point, point.copy(file = other.path), point.copy(file = File(a, "missing").path)))
        assertThat(ProjectBreakpointStorage(app, a).read()).containsExactly(Breakpoint(0, file.path, 4, false))
        assertThat(ProjectBreakpointStorage(app, b).read()).isEmpty()
        storage.save(emptyList())
        assertThat(storage.read()).isEmpty()
    }
}

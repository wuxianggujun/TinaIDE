package com.wuxianggujun.tinaide.ui

import android.app.Application
import com.google.common.truth.Truth.assertThat
import com.wuxianggujun.tinaide.core.debug.SourceLocation
import com.wuxianggujun.tinaide.storage.ProjectPaths
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], manifest = Config.NONE)
class DebugSourceTest {
    @Test fun publicProjectsSupportGuestDiagnosticsAndPersistentBreakpointsWithoutEscapingTheirRoot() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val root = ProjectPaths.getPublicProjectDir(app, "my demo").apply { mkdirs() }
        val file = File(root, "源 码.cpp").apply { writeText("int main() {}") }
        File(root.parentFile, "other.cpp").createNewFile()
        val storage = ProjectBreakpointStorage(app, root)
        assertThat(storage.accepts(file)).isTrue()
        storage.save(listOf(com.wuxianggujun.tinaide.core.debug.Breakpoint(1, file.absolutePath, 0)))
        assertThat(storage.read().single().file).isEqualTo(file.absolutePath)
        for (path in listOf(file.path, file.name, "/external-projects/my demo/源 码.cpp")) {
            assertThat(resolveEditorSource(app, root.path, SourceLocation(path, 1, 5)))
                .isEqualTo(EditorSource(file.canonicalFile, 0, 4))
        }
        for (path in listOf("/external-projects/other.cpp", "/external-projects/my demo/../other.cpp", "/external-projectsX/my demo/源 码.cpp")) {
            assertThat(resolveEditorSource(app, root.path, SourceLocation(path, 1))).isNull()
        }
    }

    @Test fun parsesOnlyLocatedCompilerDiagnostics() {
        assertThat(parseBuildLocation("12:03:00  \u001b[31msrc/源 码.cpp:10:3: error: invalid\u001b[0m"))
            .isEqualTo(SourceLocation("src/源 码.cpp", 10, 3))
        assertThat(parseBuildLocation("main.c:4: warning: unused"))
            .isEqualTo(SourceLocation("main.c", 4, 0))
        assertThat(parseBuildLocation("main.c:0: error: unknown")).isNull()
        assertThat(parseBuildLocation("building main.c")).isNull()
    }

    @Test fun hostAndGuestMustResolveToAnExistingFileInTheSameProject() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val root = File(ProjectPaths.getPrivateProjectsRoot(app), "demo").apply { mkdirs() }
        val file = File(root, "main.c").apply { writeText("int main() {}", Charsets.UTF_8) }
        val other = File(root.parentFile, "other.c").apply { createNewFile() }
        for (path in listOf("main.c", file.path, "/projects/demo/main.c")) {
            assertThat(resolveEditorSource(app, root.path, SourceLocation(path, 1, 5)))
                .isEqualTo(EditorSource(file.canonicalFile, 0, 4))
        }
        for (path in listOf("../other.c", other.path, "missing.c", "./", "main.c\n", "/projects/other.c")) {
            assertThat(resolveEditorSource(app, root.path, SourceLocation(path, 1))).isNull()
        }
    }
}

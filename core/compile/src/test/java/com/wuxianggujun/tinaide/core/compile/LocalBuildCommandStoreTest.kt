package com.wuxianggujun.tinaide.core.compile

import android.app.Application
import com.wuxianggujun.tinaide.core.util.ShellCommandVariables
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE, application = Application::class)
class LocalBuildCommandStoreTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun configurationJsonDoesNotSupplyACommandAndLocalSavesAreIsolated() {
        val context = RuntimeEnvironment.getApplication()
        val store = LocalBuildCommandStore(context)
        val project = temporary.newFolder("Project one")
        val other = temporary.newFolder("Project two")
        val config = "../../imported-id"
        File(project, ".tinaide/run_configs.json").apply {
            parentFile!!.mkdirs()
            writeText("""{"configurations":[{"id":"$config","customBuildCommand":"echo imported"}]}""")
        }
        assertNull(store.read(project, config))
        val command = "clang main.c -o {{OUTPUT_FILE}}"
        store.save(project, config, command)
        assertEquals(command, LocalBuildCommandStore(context).read(File(project, "."), config))
        assertNull(store.read(project, "another"))
        assertNull(store.read(other, config))
        val updated = "clang -O2 main.c -o {{OUTPUT_FILE}}"
        store.save(project, config, updated)
        assertEquals(updated, LocalBuildCommandStore(context).read(project, config))
        store.save(project, config, " ")
        assertNull(store.read(project, config))
    }

    @Test
    fun expansionsQuotePathsAndDoNotExpandInsertedPlaceholders() {
        val actual = ShellCommandVariables.expand(
            "cd {{PROJECT_DIR}} && cc main.c -o {{OUTPUT_FILE}}",
            "/projects/A B/{{OUTPUT_FILE}}",
            "/build/C'D/program",
        )
        assertEquals("cd '/projects/A B/{{OUTPUT_FILE}}' && cc main.c -o '/build/C'\"'\"'D/program'", actual)
        assertEquals("cd '/projects/A B' && echo {{OUTPUT_FILE}}", ShellCommandVariables.expand(
            "cd {{PROJECT_DIR}} && echo {{OUTPUT_FILE}}", "/projects/A B",
        ))
    }
}

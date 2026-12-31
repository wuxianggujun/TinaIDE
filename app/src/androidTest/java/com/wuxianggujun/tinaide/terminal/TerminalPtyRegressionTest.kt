package com.wuxianggujun.tinaide.terminal

import android.app.Application
import android.view.KeyEvent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.termux.terminal.TerminalSession
import com.termux.view.TerminalView
import com.wuxianggujun.tinaide.terminal.persistence.ProjectTerminalState
import com.wuxianggujun.tinaide.terminal.persistence.TerminalSessionSnapshot
import com.wuxianggujun.tinaide.terminal.persistence.TerminalStateStorage
import com.wuxianggujun.tinaide.terminal.preferences.TerminalPreferences
import com.wuxianggujun.tinaide.terminal.session.SessionStatus
import com.wuxianggujun.tinaide.terminal.session.TerminalSessionManager
import com.wuxianggujun.tinaide.terminal.shell.TerminalBackend
import com.wuxianggujun.tinaide.terminal.ui.TinaTerminalViewClient
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TerminalPtyRegressionTest {
    @Test
    fun closingBeforeFirstLayoutPreventsLateShellStart() = withSessions { manager, project ->
        val id = manager.createSession(workDir = project)
        await { manager.getSessionById(id)?.session != null }
        val pending = checkNotNull(manager.getSessionById(id)?.session)
        assertEquals(0, pending.pid)
        manager.closeSession(id, createReplacement = false)
        pending.updateSize(80, 24, 10, 20)
        assertFalse(pending.isRunning)
        assertEquals(-1, pending.pid)
        assertTrue(pending.emulator == null)
    }

    @Test
    fun startupRunsInNewAndRestartedHostShellsOnly() = withSessions { manager, project ->
        manager.setProjectPath(project)
        val id = manager.createSession(workDir = project)
        val first = attach(manager, id)
        await { "TINA_STARTUP_RAN" in first.transcript() }
        assertFalse("TINA_TERMINAL_STARTUP" in first.transcript())
        first.queryStartup()
        await { "VALUE=loaded" in first.transcript() && "DIR=work dir's" in first.transcript() }

        manager.restartSession(id, project)
        val restarted = attach(manager, id)
        await { "TINA_STARTUP_RAN" in restarted.transcript() }
        assertFalse("TINA_TERMINAL_STARTUP" in restarted.transcript())
        restarted.queryStartup()
        await { "VALUE=loaded" in restarted.transcript() && "DIR=work dir's" in restarted.transcript() }

        manager.cleanup()
        TerminalStateStorage(application()).save(
            project,
            ProjectTerminalState(
                activeSessionId = id,
                sessions = listOf(TerminalSessionSnapshot(id = id, workingDirectory = project)),
            ),
        )
        manager.restoreState(project, project)
        val restored = attach(manager, id)
        restored.queryStartup()
        await { "VALUE=unset" in restored.transcript() }
        assertFalse("TINA_STARTUP_RAN" in restored.transcript())

        val command = "printf 'VALUE=%s\n' \"\${TINA_STARTUP_TEST-unset}\""
        val runId = manager.createSession(workDir = project, initialCommand = command)
        val run = attach(manager, runId)
        await { manager.getSessionById(runId)?.status == SessionStatus.EXITED }
        assertTrue("VALUE=unset" in run.transcript())
        assertFalse("TINA_STARTUP_RAN" in run.transcript())

        manager.restartSession(runId, project, initialCommand = command)
        val retriedRun = attach(manager, runId)
        await { manager.getSessionById(runId)?.status == SessionStatus.EXITED }
        assertTrue("VALUE=unset" in retriedRun.transcript())
        assertFalse("TINA_STARTUP_RAN" in retriedRun.transcript())

        // An explicitly requested PRoot session may fall back on unsupported devices.
        // Even in that case it must not execute a HOST-only startup command.
        val guestId = manager.createSession(workDir = project, backend = TerminalBackend.PROOT)
        val fallback = attach(manager, guestId)
        fallback.queryStartup()
        await { "VALUE=unset" in fallback.transcript() }
        assertFalse("TINA_STARTUP_RAN" in fallback.transcript())
    }

    @Test
    fun keepsOutputTailAndExitCodeAfterSustainedOutput() = withSessions { manager, project ->
        // Android sh forks /system/bin/printf for each call, while echo is a builtin.
        val id = manager.createSession(
            workDir = project,
            initialCommand = "i=0; while [ \"\$i\" -lt 6000 ]; do " +
                "echo \"\$i output line with a payload\"; i=\$((i + 1)); done; " +
                "printf 'TINA_PTY_FINAL_LINE\n'; exit 7",
        )
        val session = attach(manager, id)
        await { manager.getSessionById(id)?.status == SessionStatus.EXITED }
        assertEquals(7, session.exitStatus)
        assertTrue("5999 output line with a payload" in session.transcript())
        assertTrue("TINA_PTY_FINAL_LINE" in session.transcript())
    }

    @Test
    fun keepsScrollPositionAcrossTabsViewRecreationAndVerticalResize() = withSessions { manager, project ->
        val first = attach(manager, manager.createSession(workDir = project))
        val second = attach(manager, manager.createSession(workDir = project))
        first.write("i=0; while [ \"\$i\" -lt 100 ]; do echo \"row \$i\"; i=\$((i + 1)); done\n")
        await { first.emulator.screen.activeTranscriptRows > 30 }
        val view = terminalView()
        view.attachSession(first)
        view.topRow = -15
        view.attachSession(second)
        assertEquals(0, view.topRow)
        view.attachSession(first)
        assertEquals(-15, view.topRow)
        view.layout(0, 0, 800, 450)
        assertEquals(-15, view.topRow)
        val replacement = terminalView()
        replacement.attachSession(first)
        assertEquals(-15, replacement.topRow)
        assertFalse(replacement.onKeyDown(KeyEvent.KEYCODE_LANGUAGE_SWITCH, KeyEvent(
            KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_LANGUAGE_SWITCH,
        )))
    }

    private fun withSessions(block: suspend (TerminalSessionManager, String) -> Unit) = runBlocking {
        withTimeout(20_000) {
            withContext(Dispatchers.Main) {
                val app = application()
                val project = Files.createTempDirectory(app.cacheDir.toPath(), "tina-terminal-test-").toFile()
                val child = project.resolve("work dir's").apply { check(mkdir()) }
                val preferences = TerminalPreferences.get(app)
                val oldStartup = preferences.hostStartupCommand
                val oldShell = preferences.shellType
                val oldBackend = preferences.backendMode
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
                val manager = TerminalSessionManager(app, scope, terminalPreferences = preferences)
                manager.initialize()
                try {
                    preferences.shellType = "sh"
                    preferences.backendMode = "auto"
                    preferences.hostStartupCommand = "cd {{PROJECT_DIR}}/\"work dir's\"\n" +
                        "export TINA_STARTUP_TEST=loaded\nprintf 'TINA_STARTUP_RAN\n'"
                    block(manager, project.absolutePath)
                } finally {
                    manager.cleanup()
                    scope.cancel()
                    preferences.hostStartupCommand = oldStartup
                    preferences.shellType = oldShell
                    preferences.backendMode = oldBackend
                    withContext(NonCancellable) { TerminalStateStorage(app).clear(project.absolutePath) }
                    child.delete()
                    project.delete()
                }
            }
        }
    }

    private suspend fun attach(manager: TerminalSessionManager, id: String): TerminalSession {
        await {
            val state = manager.getSessionById(id)
            check(state?.status != SessionStatus.ERROR) { state?.errorMessage.orEmpty() }
            state?.session != null
        }
        return checkNotNull(manager.getSessionById(id)?.session).apply { updateSize(80, 24, 10, 20) }
    }

    private fun TerminalSession.queryStartup() {
        write("printf 'VALUE=%s\\nDIR=%s\\n' \"\${TINA_STARTUP_TEST-unset}\" \"\${PWD##*/}\"\n")
    }

    private fun TerminalSession.transcript(): String = emulator.screen.transcriptText

    private fun terminalView() = TerminalView(application(), null).apply {
        setTerminalViewClient(TinaTerminalViewClient(application()))
        setTextSize(20)
        layout(0, 0, 800, 600)
    }

    private suspend fun await(condition: () -> Boolean) {
        withTimeout(8_000) { while (!condition()) delay(20) }
    }

    private fun application(): Application =
        InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
}

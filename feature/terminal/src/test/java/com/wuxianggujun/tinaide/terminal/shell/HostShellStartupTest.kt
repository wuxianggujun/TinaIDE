package com.wuxianggujun.tinaide.terminal.shell

import com.wuxianggujun.tinaide.core.terminal.ExtraKeysLayout
import com.wuxianggujun.tinaide.terminal.preferences.TerminalPreferences
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class HostShellStartupTest {
    @get:Rule val cache = TemporaryFolder()

    @Test fun interactiveStartupUsesPerSessionEnvironmentWithoutSavingCommands() {
        for (shell in listOf("sh", "bash", "zsh")) {
            val base = ShellResolution(TerminalBackend.HOST, TerminalPreferences.ShellType.SH, shell,
                "/bin/$shell", arrayOf(shell, "-i"), arrayOf("HOME=/project"), "/project")
            val session = base.withHostStartup(cache.root, "export PROBE=first")
            val other = base.withHostStartup(cache.root, "export PROBE=second")
            assertTrue("TINA_TERMINAL_STARTUP=export PROBE=first" in session.env)
            assertTrue("TINA_TERMINAL_STARTUP=export PROBE=second" in other.env)
            assertTrue("-i" in session.argv)
            val script = when (shell) {
                "bash" -> File(session.argv[2])
                "zsh" -> File(session.env.single { it.startsWith("ZDOTDIR=") }.substringAfter('='), ".zlogin")
                else -> File(session.env.single { it.startsWith("ENV=") }.substringAfter('='))
            }.readText()
            assertFalse(script.contains("PROBE"))
            assertTrue(script.contains("unset TINA_TERMINAL_STARTUP"))
        }
    }

    @Test fun layoutPreservesSymbolsAndRejectsInvalidKeys() {
        assertEquals(2, ExtraKeysLayout.parse("")!!.size)
        assertEquals(listOf(listOf("ESC", "|", "a"), listOf("ALT", "TAB")), ExtraKeysLayout.parse("esc | a\nALT TAB"))
        assertNull(ExtraKeysLayout.parse("UNKNOWN"))
        assertNull(ExtraKeysLayout.parse("+\n-\n/\n="))
        assertNull(ExtraKeysLayout.parse("x ".repeat(33)))
    }
}

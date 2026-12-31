package com.wuxianggujun.tinaide.terminal.shell

import com.google.common.truth.Truth.assertThat
import com.wuxianggujun.tinaide.terminal.preferences.TerminalPreferences.BackendMode
import org.junit.Test

class TerminalShellResolverProbeTest {

    @Test
    fun defaultBackendOnlyChecksLinuxForExplicitPRootPreference() {
        assertThat(defaultTerminalBackend(BackendMode.AUTO) { error("Unexpected PRoot probe") })
            .isEqualTo(TerminalBackend.HOST)
        assertThat(defaultTerminalBackend(BackendMode.HOST) { error("Unexpected PRoot probe") })
            .isEqualTo(TerminalBackend.HOST)
        assertThat(defaultTerminalBackend(BackendMode.PROOT) { true }).isEqualTo(TerminalBackend.PROOT)
        assertThat(defaultTerminalBackend(BackendMode.PROOT) { false }).isEqualTo(TerminalBackend.HOST)
    }

    @Test
    fun buildOneShotShellArgv_shouldPassInternalCommandAsSingleNonInteractiveArgument() {
        val command = "cd '/project with spaces' && printf 'Hello, test!\\n'"

        assertThat(buildOneShotShellArgv("/system/bin/sh", command).toList()).containsExactly(
            "/system/bin/sh",
            "-c",
            command,
        ).inOrder()
    }

    @Test
    fun buildGuestCommandAvailabilityProbe_shouldUseShellTestForAbsolutePath() {
        assertThat(buildGuestCommandAvailabilityProbe(" /usr/bin/zsh ")).isEqualTo(
            listOf("/bin/sh", "-lc", "[ -x '/usr/bin/zsh' ]")
        )
    }

    @Test
    fun buildGuestCommandAvailabilityProbe_shouldUseCommandVForPathCommand() {
        assertThat(buildGuestCommandAvailabilityProbe(" sh ")).isEqualTo(
            listOf("/bin/sh", "-lc", "command -v 'sh' >/dev/null 2>&1")
        )
    }
}

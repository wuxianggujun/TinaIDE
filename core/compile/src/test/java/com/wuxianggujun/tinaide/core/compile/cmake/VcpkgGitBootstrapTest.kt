package com.wuxianggujun.tinaide.core.compile.cmake

import com.google.common.truth.Truth.assertThat
import com.wuxianggujun.tinaide.core.packages.VcpkgRuntime
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VcpkgGitBootstrapTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun ordinaryManifestDoesNotInitializeGitOrContactRemote() = runTest {
        val runtime = VcpkgRuntime(temporary.newFolder(), emptyMap())
        VcpkgGitBootstrap.prepare(runtime, null) { error("Unexpected Git command: $it") }
        assertThat(File(runtime.root, ".git").exists()).isFalse()
    }

    @Test fun pinnedManifestOnlyFetchesMissingRevisionsOnce() = runTest {
        val revision = "a".repeat(40)
        val baseline = "b".repeat(40)
        val runtime = VcpkgRuntime(temporary.newFolder(revision), mapOf("PATH" to temporary.root.path))
        val fetched = mutableListOf<String>()
        for (pin in listOf(revision, baseline, baseline)) {
            VcpkgGitBootstrap.prepare(runtime, pin) { command ->
                if ("init" in command) File(runtime.root, ".git").mkdir()
                if ("fetch" in command) fetched += command.last()
            }
        }
        assertThat(fetched).containsExactly(revision, baseline).inOrder()
    }

    @Test fun malformedBaselineFailsBeforeAnyGitCommand() = runTest {
        val runtime = VcpkgRuntime(temporary.newFolder("a".repeat(40)), emptyMap())
        val failure = runCatching { VcpkgGitBootstrap.prepare(runtime, "invalid") { error("Unexpected Git command") } }
        assertThat(failure.exceptionOrNull()).isInstanceOf(IllegalArgumentException::class.java)
    }
}

package com.wuxianggujun.tinaide.core.proot

import com.google.common.truth.Truth.assertThat
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class InstallLogManagerTest {
    @get:Rule val folder = TemporaryFolder()
    private val scheduler = TestCoroutineScheduler()
    private val disk = StandardTestDispatcher(scheduler)
    private fun manager() = InstallLogManager({ folder.root }, "test.app", disk)
    private fun restored() = manager().also { scheduler.advanceUntilIdle() }

    @Test fun freshInstallAndExplicitClearRemainDistinctAfterRestart() = runBlocking {
        val fresh = restored()
        assertThat(fresh.hasNoHistory()).isTrue()
        fresh.clear()
        assertThat(fresh.hasNoHistory()).isFalse()
        assertThat(restored().hasNoHistory()).isFalse()
    }

    @Test fun latestSessionRestoresLevelsEscapesAndUtf8WithoutResurrectingClearedLogs() {
        val log = manager()
        log.beginSession("first")
        scheduler.advanceUntilIdle()
        File(requireNotNull(log.getLogFilePath())).setLastModified(1000)
        log.beginSession("检查 🚀")
        log.warning("path\\n\r\nline 2")
        log.success("ready")
        log.error("failure")
        val loaded = restored()
        assertThat(loaded.logs.value.map { it.message }).containsExactlyElementsIn(log.logs.value.map { it.message }).inOrder()
        assertThat(loaded.logs.value.map { it.level.char }).containsExactly('I', 'W', 'S', 'E').inOrder()
        loaded.clear()
        assertThat(restored().logs.value).isEmpty()
    }

    @Test fun restorationKeepsPendingAppendsButCannotOverwriteNewSessionOrClear() {
        File(folder.root, "install_old.log").writeText("[123] [WARNING] old\nbad line\n", Charsets.UTF_8)
        val log = manager()
        log.info("new")
        scheduler.advanceUntilIdle()
        assertThat(log.logs.value.map { it.message }).containsExactly("old", "new").inOrder()
        assertThat(log.logs.value.first().level).isEqualTo(InstallLogLevel.WARN)
        val replacement = manager()
        replacement.beginSession("replacement")
        scheduler.advanceUntilIdle()
        assertThat(replacement.logs.value.map { it.message }).containsExactly("replacement")
        val cleared = manager()
        cleared.clear()
        cleared.info("after clear")
        assertThat(restored().logs.value.map { it.message }).containsExactly("after clear")
    }

    @Test fun concurrentWritersDoNotLoseEntriesOrLeakSensitiveDetails() = runTest {
        val log = manager()
        (1..64).map { n -> launch(Dispatchers.Default) { log.info("item $n") } }.joinAll()
        log.error("token=test-secret /data/user/0/test.app/files/private")
        val loaded = restored()
        assertThat(loaded.logs.value.map { it.message }).containsExactlyElementsIn(log.logs.value.map { it.message }).inOrder()
        assertThat(loaded.logs.value.size).isEqualTo(65)
        assertThat(loaded.getFullLogText()).doesNotContain("test-secret")
        assertThat(File(requireNotNull(log.getLogFilePath())).readText()).doesNotContain("/private")
    }

    @Test fun historyIsBoundedAndUnrelatedFilesAreNotDeleted() {
        val other = File(folder.root, "install_log_export.txt").apply { writeText("export") }
        repeat(12) { File(folder.root, "install_$it.log").writeText("[1] [INFO] $it") }
        val log = restored()
        assertThat(folder.root.listFiles()!!.size).isEqualTo(13)
        log.beginSession("fresh")
        repeat(InstallLogManager.MAX_LOG_LINES) { log.info("entry $it") }
        val loaded = restored()
        assertThat(loaded.logs.value.size).isEqualTo(InstallLogManager.MAX_LOG_LINES)
        assertThat(loaded.logs.value.first().message).isEqualTo("entry 0")
        assertThat(folder.root.listFiles()!!.count { it.extension == "log" }).isEqualTo(10)
        assertThat(other.readText()).isEqualTo("export")
    }
}

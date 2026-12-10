package com.wuxianggujun.tinaide.ui.compose.screens.settings.sections

import com.google.common.truth.Truth.assertThat
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CompilerArchiveStagingTest {
    @get:Rule val cache = TemporaryFolder()

    @Test
    fun copiesOffCallerThreadUsesOnlyTheFormatHintAndRemovesOnlyItsOwnFile() = runBlocking<Unit> {
        val caller = Thread.currentThread()
        val otherImport = cache.newFile("existing.tar.xz")
        val bytes = ByteArray(ARCHIVE_COPY_BUFFER_BYTES + 3) { it.toByte() }
        val borrowed = withStagedCompilerArchive(cache.root, "../wrong/package.TAR.XZ", {
            assertThat(Thread.currentThread()).isNotSameInstanceAs(caller)
            bytes.inputStream()
        }) { file ->
            assertThat(file.parentFile).isEqualTo(cache.root)
            assertThat(file.name).endsWith(".tar.xz")
            assertThat(file.readBytes()).isEqualTo(bytes)
            file
        }
        assertThat(borrowed.exists()).isFalse()
        assertThat(cache.root.listFiles()!!.asList()).containsExactly(otherImport)
    }

    @Test
    fun brokenProviderNeverPassesPartialDataToInstaller() = runBlocking {
        var consumed = false
        val readFailure = IOException("read failed")
        val stream = object : InputStream() {
            var suppliedByte = false
            var closed = false
            override fun read(): Int = error("Bulk read expected")
            override fun read(buffer: ByteArray, off: Int, len: Int): Int {
                if (suppliedByte) throw readFailure
                suppliedByte = true
                buffer[off] = 1
                return 1
            }
            override fun close() { closed = true }
        }
        val failure = runCatching {
            withStagedCompilerArchive(cache.root, "bad.tar", { stream }) { consumed = true }
        }.exceptionOrNull()
        assertThat(failure).isInstanceOf(IOException::class.java)
        assertThat(failure).hasMessageThat().isEqualTo(readFailure.message)
        assertThat(stream.closed).isTrue()
        assertThat(consumed).isFalse()
        assertThat(cache.root.listFiles()!!.asList()).isEmpty()
    }

    @Test
    fun validationFailurePropagatesAfterCleanup() = runBlocking {
        val rejected = IllegalArgumentException("not a sysroot")
        val failure = runCatching {
            withStagedCompilerArchive(cache.root, "profile.tar", { byteArrayOf(1).inputStream() }) { throw rejected }
        }.exceptionOrNull()
        assertThat(failure).isInstanceOf(IllegalArgumentException::class.java)
        assertThat(failure).hasMessageThat().isEqualTo(rejected.message)
        assertThat(cache.root.listFiles()!!.asList()).isEmpty()
    }

    @Test
    fun cancellationInterruptsSlowReadAndDoesNotStartInstall() = runBlocking {
        val reading = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        var consumed = false
        val stream = object : InputStream() {
            var closed = false
            override fun read(): Int {
                reading.complete(Unit)
                check(release.await(10, TimeUnit.SECONDS)) { "Read was not interrupted" }
                return -1
            }
            override fun close() { closed = true }
        }
        val job = launch {
            withStagedCompilerArchive(cache.root, "slow.tar.gz", { stream }) { consumed = true }
        }
        try {
            withTimeout(5_000) {
                reading.await()
                job.cancelAndJoin()
            }
        } finally {
            release.countDown()
        }
        assertThat(job.isCancelled).isTrue()
        assertThat(stream.closed).isTrue()
        assertThat(consumed).isFalse()
        assertThat(cache.root.listFiles()!!.asList()).isEmpty()
    }
}

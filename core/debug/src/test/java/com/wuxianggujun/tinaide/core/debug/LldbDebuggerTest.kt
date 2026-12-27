package com.wuxianggujun.tinaide.core.debug

import com.google.common.truth.Truth.assertThat
import com.wuxianggujun.tinaide.core.proot.InteractiveProcess
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.LinkedBlockingQueue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test

class LldbDebuggerTest {
    @Test fun stockPipeWithoutInitialPromptHandlesByteSplitEchoesAndKeepsInspectionPrivate() = runBlocking {
        val process = FakeProcess(stock = true)
        val debugger = LldbDebugger("lldb", stockPipe = true) { argv, _ ->
            val setPrompt = argv.single { it.startsWith("settings set prompt ") }
            assertThat(argv).containsExactly(
                "lldb", "--batch", "-o", setPrompt, "-o", "command source -c false -e false -s false /proc/self/fd/0",
                "--no-use-colors", "--no-lldbinit", "--file", "/test dir/main", "--", "a b", "-v",
            ).inOrder()
            process.prompt = setPrompt.substringAfter("settings set prompt ").trim('"')
            process
        }
        val events = StringBuffer()
        val listener = launch(start = CoroutineStart.UNDISPATCHED) { debugger.output.collect { events.append(it.text) } }
        try {
            withTimeout(5_000) {
                debugger.start("/test dir/main", listOf("a b", "-v"), workingDirectory = "/", environment = mapOf(
                    "WORK_DIR" to "testing only", "LD_LIBRARY_PATH" to "/guest/lib", "bad name" to "ignored",
                )).getOrThrow()
                assertThat(process.receivedCommands).contains(
                    "settings set target.env-vars \"WORK_DIR=testing only\" \"LD_LIBRARY_PATH=/guest/lib\""
                )
                assertThat(debugger.sendCommand("run").getOrThrow()).isEqualTo("Process 42 stopped\n")
                assertThat(debugger.sendCommand("expression -- missing").getOrThrow()).isEqualTo("error: undeclared identifier\n")
                assertThat(debugger.sendCommand("thread list").getOrThrow()).contains("Process 42 stopped")
                assertThat(debugger.sendCommand("continue").getOrThrow()).contains("exited with status")
                while (!events.endsWith("0\n")) kotlinx.coroutines.yield()
                assertThat(events.toString()).isEqualTo("Process 42 stopped\nProcess 42 exited with status = 0\n")
            }
        } finally { debugger.close(); listener.cancelAndJoin() }
    }

    @Test fun environmentCannotAddASecondLldbCommand() = runBlocking {
        val process = FakeProcess()
        val debugger = LldbDebugger("lldb") { _, _ -> process }
        for (value in listOf("a\nrun", "a\rcontinue", "`expression`", "\u0000")) {
            assertThat(debugger.start("main", workingDirectory = "/", environment = mapOf("VAR" to value)).isFailure).isTrue()
        }
        assertThat(process.receivedCommands).isEmpty()
    }

    @Test fun utf8SurvivesSingleByteReadsAndOrdinaryLldbTextIsNotAPrompt() = runBlocking {
        val process = FakeProcess()
        val debugger = LldbDebugger("lldb") { _, _ -> process }
        try {
            debugger.start("main", workingDirectory = "/").getOrThrow()
            val output = debugger.sendCommand("unicode").getOrThrow()
            assertThat(output).isEqualTo("中文🙂 (lldb) is target output\n")
        } finally { debugger.close() }
    }

    @Test fun timeoutInvalidatesSessionAndSameInstanceCanRestart() = runBlocking {
        val processes = mutableListOf<FakeProcess>()
        val debugger = LldbDebugger("lldb") { _, _ -> FakeProcess().also { processes += it } }
        try {
            debugger.start("main", workingDirectory = "/").getOrThrow()
            assertThat(debugger.sendCommand("hang", 50).isFailure).isTrue()
            assertThat(processes.first().isRunning()).isFalse()
            assertThat(debugger.sendCommand("unicode").isFailure).isTrue()
            debugger.start("main", workingDirectory = "/").getOrThrow()
            assertThat(debugger.sendCommand("unicode").getOrThrow()).contains("中文🙂")
        } finally { debugger.close() }
    }

    @Test fun eofFailsPendingCommandImmediately() = runBlocking {
        val process = FakeProcess()
        val debugger = LldbDebugger("lldb") { _, _ -> process }
        try {
            debugger.start("main", workingDirectory = "/").getOrThrow()
            withTimeout(2_000) { assertThat(debugger.sendCommand("exit", 60_000).isFailure).isTrue() }
        } finally { debugger.close() }
    }

    @Test fun stopUnblocksInFlightCommandWithoutWaitingForItsTimeout() = runBlocking {
        val process = FakeProcess()
        val debugger = LldbDebugger("lldb") { _, _ -> process }
        try {
            debugger.start("main", workingDirectory = "/").getOrThrow()
            val pending = async { debugger.sendCommand("hang", 60_000) }
            withTimeout(2_000) {
                process.hanging.await()
                debugger.stop().getOrThrow()
                assertThat(pending.await().isFailure).isTrue()
            }
        } finally { debugger.close() }
    }

    @Test fun nativeSetupCommandsRunBeforeTheSessionIsReady() = runBlocking {
        val process = FakeProcess()
        val debugger = LldbDebugger("lldb", setupCommands = listOf("settings set target.disable-aslr false")) { argv, _ ->
            assertThat(argv).containsExactly("lldb", "--no-use-colors", "--no-lldbinit", "--file", "main", "--").inOrder()
            process
        }
        try {
            debugger.start("main", workingDirectory = "/").getOrThrow()
            assertThat(process.receivedCommands.last()).isEqualTo("settings set target.disable-aslr false")
        } finally { debugger.close() }
    }

    @Test fun rejectedSetupCommandFailsStartupAndClosesTheProcess() = runBlocking {
        val process = FakeProcess()
        val debugger = LldbDebugger("lldb", setupCommands = listOf("invalid setup")) { _, _ -> process }
        try {
            val result = debugger.start("main", workingDirectory = "/")
            assertThat(result.exceptionOrNull()).hasMessageThat().contains("error: unsupported setting")
            assertThat(process.isRunning()).isFalse()
            assertThat(debugger.sendCommand("run").isFailure).isTrue()
        } finally { debugger.close() }
    }

    private class ByteStream : InputStream() {
        private val bytes = LinkedBlockingQueue<Int>()
        fun offer(text: String) { text.toByteArray(Charsets.UTF_8).forEach { bytes.put(it.toInt() and 255) } }
        override fun read(): Int = bytes.take()
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            val value = read()
            if (value < 0) return -1
            buffer[offset] = value.toByte()
            return 1
        }
        override fun close() { bytes.offer(-1) }
    }

    private class FakeProcess(private val stock: Boolean = false) : InteractiveProcess {
        override val stdout = ByteStream().apply { if (!stock) offer("(lldb) ") }
        override val stderr = ByteStream()
        var prompt = "(lldb) "
        @Volatile private var running = true
        val hanging = CompletableDeferred<Unit>()
        val receivedCommands = mutableListOf<String>()
        override val stdin: OutputStream = object : ByteArrayOutputStream() {
            override fun flush() {
                val request = toString("UTF-8").trimEnd('\n')
                val command = request.substringBefore('\n')
                reset()
                receivedCommands += command
                if (stock) {
                    check(request == "$command\nsettings show prompt")
                    stdout.offer("$prompt$command\n")
                    when {
                        command == "expression -- missing" -> stdout.offer("error: undeclared identifier\n")
                        command == "run" || command == "thread list" -> stdout.offer("Process 42 stopped\n")
                        command == "continue" -> stdout.offer("Process 42 exited with status = 0\n")
                    }
                    stdout.offer("${prompt}settings show prompt\nprompt (string) = \"$prompt\"\n")
                    return
                }
                when {
                    command.startsWith("settings set prompt ") -> {
                        prompt = command.substringAfter("settings set prompt ").trim('"')
                        stdout.offer(prompt)
                    }
                    command == "unicode" -> stdout.offer("中文🙂 (lldb) is target output\n$prompt")
                    command == "hang" -> hanging.complete(Unit)
                    command == "exit" -> stdout.close()
                    command == "invalid setup" -> stdout.offer("error: unsupported setting\n$prompt")
                    else -> stdout.offer(prompt)
                }
            }
        }
        override fun isRunning() = running
        override fun waitFor(timeout: Long) = if (running) -1 else 0
        override fun destroy() { running = false; stdout.close(); stderr.close() }
    }
}

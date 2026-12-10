package com.wuxianggujun.tinaide.settings.privileged

import android.os.Build
import java.io.IOException
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/** Instantiated only by Shizuku in a separate, non-daemon UserService process. */
class ChildProcessUserService : IChildProcessSettings.Stub() {
    override fun readOverride(): String = execute(ChildProcessOperation.READ)
    override fun relaxAndRead(): String = execute(ChildProcessOperation.RELAX)
    override fun clearAndRead(): String = execute(ChildProcessOperation.CLEAR_OVERRIDE)
    override fun destroy(): Unit = exitProcess(0)

    private fun execute(operation: ChildProcessOperation): String {
        val policy = checkNotNull(ChildProcessPolicy.forSdk(Build.VERSION.SDK_INT))
        return policy.execute(operation, ::runSystemCommand)
    }

    private fun runSystemCommand(arguments: List<String>): String {
        val process = try {
            ProcessBuilder(arguments).redirectErrorStream(true).start()
        } catch (e: IOException) {
            throw IllegalStateException("Could not start Android cmd", e)
        }
        val output = FutureTask {
            process.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                val buffer = CharArray(512)
                buildString {
                    while (true) {
                        val count = reader.read(buffer)
                        if (count == -1) break
                        check(length + count <= MAX_OUTPUT_CHARS) { "Unexpectedly long Android cmd response" }
                        append(buffer, 0, count)
                    }
                }
            }
        }
        try {
            process.outputStream.close()
            thread(isDaemon = true, name = "child-setting-output") { output.run() }
            check(process.waitFor(COMMAND_TIMEOUT_SECONDS, TimeUnit.SECONDS)) { "Android cmd timed out" }
            check(process.exitValue() == 0) { "Android cmd exited with ${process.exitValue()}" }
            return output.get(1, TimeUnit.SECONDS)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IllegalStateException("Android cmd interrupted", e)
        } catch (e: TimeoutException) {
            throw IllegalStateException("Android cmd output timed out", e)
        } catch (e: ExecutionException) {
            throw IllegalStateException("Could not read Android cmd response", e.cause)
        } finally {
            if (process.isAlive) process.destroyForcibly()
            output.cancel(true)
        }
    }

    private companion object {
        const val COMMAND_TIMEOUT_SECONDS = 5L
        const val MAX_OUTPUT_CHARS = 4096
    }
}

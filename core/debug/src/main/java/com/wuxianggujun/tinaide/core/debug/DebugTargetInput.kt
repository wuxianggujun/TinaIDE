package com.wuxianggujun.tinaide.core.debug

import android.content.Context
import android.system.Os
import android.system.OsConstants
import com.wuxianggujun.tinaide.core.proot.PRootManager
import com.wuxianggujun.tinaide.storage.ProjectPaths
import java.io.Closeable
import java.io.File
import java.io.FileDescriptor
import java.util.UUID

/** One private FIFO per inferior. LLDB keeps its own stdin exclusively for commands. */
internal class DebugTargetInput private constructor(
    private val file: File,
    private val descriptor: FileDescriptor,
    val targetPath: String,
) : Closeable {
    private var closed = false

    @Synchronized
    fun sendLine(line: String) {
        check(!closed)
        val bytes = (line + "\n").toByteArray(Charsets.UTF_8)
        // Linux PIPE_BUF. Nonblocking writes of at most this size are atomic or fail with EAGAIN.
        require(bytes.size <= 4096 && line.none { it == '\n' || it == '\r' || it == '\u0000' })
        check(Os.write(descriptor, bytes, 0, bytes.size) == bytes.size)
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        try { Os.close(descriptor) } finally { file.delete() }
    }

    companion object {
        fun open(context: Context, manager: PRootManager?): DebugTargetInput {
            val directory = if (manager == null) context.cacheDir else ProjectPaths.getWorkspaceRoot(context)
            check(directory.isDirectory || directory.mkdirs())
            val file = File(directory, ".debug-stdin-${UUID.randomUUID()}")
            val path = manager?.toGuestProjectFile(file.absolutePath) ?: file.absolutePath
            Os.mkfifo(file.absolutePath, OsConstants.S_IRUSR or OsConstants.S_IWUSR)
            try {
                // A read/write handle lets the launcher open the read end before the first user input.
                val flags = OsConstants.O_RDWR or OsConstants.O_NONBLOCK or OsConstants.O_CLOEXEC or OsConstants.O_NOFOLLOW
                return DebugTargetInput(file, Os.open(file.absolutePath, flags, 0), path)
            } catch (error: Exception) {
                file.delete()
                throw error
            }
        }
    }
}

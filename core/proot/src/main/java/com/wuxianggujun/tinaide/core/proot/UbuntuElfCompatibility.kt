package com.wuxianggujun.tinaide.core.proot

import android.content.Context
import android.system.Os
import android.system.OsConstants
import com.wuxianggujun.tinaide.core.i18n.Strings
import com.wuxianggujun.tinaide.core.i18n.strOr
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Check the guest libc itself. Neither APK alignment nor p_align proves PT_LOAD congruence. */
internal object UbuntuElfCompatibility {
    private val systemPageSize by lazy { runCatching { Os.sysconf(OsConstants._SC_PAGESIZE) }.getOrDefault(0L) }

    fun requireCompatible(context: Context, root: File) {
        if (hasPageMismatch(root)) {
            throw AbiMismatchException(Strings.proot_guest_page_mismatch.strOr(context, systemPageSize / 1024))
        }
    }

    fun hasPageMismatch(root: File, pageSize: Long = systemPageSize): Boolean {
        if (pageSize <= 4096) return false
        // Ubuntu 24.04 uses merged /usr. Unknown layouts are left to the actual launch probe.
        return runCatching {
            val base = root.canonicalFile
            val libc = listOf("x86_64-linux-gnu", "aarch64-linux-gnu")
                .map { File(base, "usr/lib/$it/libc.so.6") }
                .firstOrNull { it.isFile && it.canonicalFile.startsWith(base) } ?: return false
            RandomAccessFile(libc, "r").use { file ->
                val buffer = ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN)
                file.readFully(buffer.array())
                if (buffer.getInt(0) != 0x464c457f || buffer.get(4).toInt() != 2 || buffer.get(5).toInt() != 1) return false
                val table = buffer.getLong(32)
                val size = buffer.getShort(54).toInt()
                val count = buffer.getShort(56).toInt()
                if (size != 56 || count !in 1..256 || table !in 64L..(file.length() - size * count)) return false
                file.seek(table)
                repeat(count) {
                    file.readFully(buffer.array(), 0, size)
                    if (buffer.getInt(0) == 1 && (buffer.getLong(16) - buffer.getLong(8)) % pageSize != 0L) return true
                }
                false
            }
        }.getOrDefault(false)
    }
}

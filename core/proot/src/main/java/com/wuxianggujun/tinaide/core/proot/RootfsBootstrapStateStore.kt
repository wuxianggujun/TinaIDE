package com.wuxianggujun.tinaide.core.proot

import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Persists the small readiness marker for the guest bootstrap.
 *
 * A rootfs directory and /bin/sh are not sufficient to claim that the guest is
 * usable: package indexes and required bootstrap commands must have been verified.
 */
internal object RootfsBootstrapStateStore {

    private const val MARKER_PATH = "/.tinaide/bootstrap-complete"
    private const val MARKER_CONTENT = "bootstrapVersion=1\n"

    fun isComplete(rootfsDir: File): Boolean = rootfsDir.isDirectory &&
        RootfsFileChecks.readTextOrNull(rootfsDir, MARKER_PATH)?.trim() == MARKER_CONTENT.trim()

    fun clear(rootfsDir: File) {
        Files.deleteIfExists(File(rootfsDir, MARKER_PATH.removePrefix("/")).toPath())
    }

    fun markComplete(rootfsDir: File) {
        require(rootfsDir.isDirectory) { "Rootfs directory does not exist: ${rootfsDir.absolutePath}" }
        val target = File(rootfsDir, MARKER_PATH.removePrefix("/"))
        val parent = target.parentFile ?: error("Bootstrap marker has no parent directory")
        check(parent.isDirectory || parent.mkdirs()) {
            "Failed to create bootstrap marker directory: ${parent.absolutePath}"
        }

        val temporary = Files.createTempFile(parent.toPath(), "bootstrap-complete-", ".tmp").toFile()
        try {
            temporary.writeText(MARKER_CONTENT, Charsets.US_ASCII)
            try {
                Files.move(
                    temporary.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(
                    temporary.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                )
            }
        } finally {
            Files.deleteIfExists(temporary.toPath())
        }
    }
}

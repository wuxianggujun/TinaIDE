package com.wuxianggujun.tinaide.core.compile

import android.content.Context
import com.wuxianggujun.tinaide.core.compile.pipeline.BuildContextFactory
import java.io.File
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.StandardCopyOption

/** Device-local commands. Run configuration JSON never contains shell commands. */
class LocalBuildCommandStore(context: Context) {
    private val root = File(context.noBackupFilesDir, "build-commands")

    fun read(projectRoot: File, configurationId: String): String? {
        val file = fileFor(projectRoot, configurationId)
        return try {
            Files.readAllBytes(file.toPath()).toString(Charsets.UTF_8).takeIf { it.isNotBlank() }
        } catch (_: NoSuchFileException) {
            null
        }
    }

    fun save(projectRoot: File, configurationId: String, command: String) {
        val path = fileFor(projectRoot, configurationId).toPath()
        if (command.isBlank()) {
            Files.deleteIfExists(path)
            return
        }
        Files.createDirectories(path.parent)
        val pending = Files.createTempFile(path.parent, "command-", ".tmp")
        try {
            Files.write(pending, command.toByteArray(Charsets.UTF_8))
            Files.move(pending, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(pending)
        }
    }

    private fun fileFor(projectRoot: File, configurationId: String): File {
        val projectKey = BuildContextFactory.projectIdFor(projectRoot.canonicalFile)
        val configurationKey = configurationKey(configurationId)
        return File(root, "$projectKey/$configurationKey.sh")
    }

    internal companion object {
        fun configurationKey(id: String): String = java.util.UUID.nameUUIDFromBytes(id.toByteArray()).toString()
    }
}

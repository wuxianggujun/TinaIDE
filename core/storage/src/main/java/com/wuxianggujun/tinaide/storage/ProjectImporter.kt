package com.wuxianggujun.tinaide.storage

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.wuxianggujun.tinaide.core.common.io.ArchiveExtractionBudget
import com.wuxianggujun.tinaide.core.common.io.ArchiveExtractionLimits
import com.wuxianggujun.tinaide.core.common.io.ArchiveLimitException
import com.wuxianggujun.tinaide.core.common.io.ArchivePathSafety
import com.wuxianggujun.tinaide.core.common.io.TarExtractor
import com.wuxianggujun.tinaide.core.common.io.ZipArchiveValidator
import com.wuxianggujun.tinaide.core.i18n.Strings
import com.wuxianggujun.tinaide.core.i18n.strOr
import com.wuxianggujun.tinaide.project.ProjectIdentity
import com.wuxianggujun.tinaide.project.ProjectMetadata
import com.wuxianggujun.tinaide.project.ProjectMetadataStore
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.UUID
import java.util.zip.ZipFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import timber.log.Timber

object ProjectImporter {

    private const val TAG = "ProjectImporter"
    private const val MEBIBYTE = 1024L * 1024L
    private const val COPY_BUFFER_SIZE = 32 * 1024
    private const val MAX_DIRECTORY_DEPTH = 64
    private val archiveLimits = ArchiveExtractionLimits(
        maxArchiveBytes = 256L * MEBIBYTE,
        maxExpandedBytes = 1024L * MEBIBYTE,
        maxEntryBytes = 256L * MEBIBYTE,
        maxEntryCount = 50_000,
        maxCompressionRatio = 500L,
        maxPathDepth = MAX_DIRECTORY_DEPTH,
    )

    private val tarSuffixes = listOf(
        ".tar.gz",
        ".tgz",
        ".tar.xz",
        ".txz",
        ".tar.zst",
        ".tar"
    )

    suspend fun importDirectory(
        context: Context,
        uri: Uri,
        projectsRoot: File,
        projectLocationManager: ProjectLocationManager,
        storageManager: StorageManager
    ): Result<File> = withContext(Dispatchers.IO) {
        importResult(context) {
            ensureImportDestination(context, storageManager, projectsRoot)
            val source = ProjectDocumentTree(context, uri)

            val targetName = ProjectImportNamePolicy.projectName(source.displayName())
            val targetDir = File(projectsRoot, targetName)
            if (source.containsDestination(projectsRoot)) {
                throw IllegalArgumentException(Strings.error_project_import_recursive_source.strOr(context))
            }
            if (targetDir.isDirectory && source.isSameDirectory(targetDir)) {
                projectLocationManager.registerProjectAndAwait(targetDir)
                return@importResult targetDir
            }
            if (targetDir.exists()) {
                throw IllegalArgumentException(Strings.error_project_name_exists.strOr(context))
            }

            val stagingDir = File(projectsRoot, ".import-${UUID.randomUUID()}")
            val copiedProjectDir = File(stagingDir, targetName)
            if (!stagingDir.mkdirs()) {
                throw IllegalStateException(Strings.toast_import_failed.strOr(context))
            }

            var publishedProjectDir: File? = null
            var importedMetadata: ProjectMetadata? = null
            try {
                val jobContext = currentCoroutineContext()
                source.copyTo(copiedProjectDir, archiveLimits) { jobContext.ensureActive() }
                jobContext.ensureActive()

                if (!copiedProjectDir.renameTo(targetDir)) {
                    throw IllegalStateException(Strings.toast_import_failed.strOr(context))
                }
                publishedProjectDir = targetDir
                importedMetadata = ensureUniqueImportedProjectIdentity(
                    projectDir = targetDir,
                    projectsRoot = projectsRoot,
                    projectLocationManager = projectLocationManager,
                )

                projectLocationManager.registerProjectAndAwait(targetDir)
                targetDir
            } catch (error: Throwable) {
                publishedProjectDir?.let { published ->
                    importedMetadata?.id?.let { projectId ->
                        unregisterImportedProjectMapping(
                            projectLocationManager = projectLocationManager,
                            projectId = projectId,
                            projectDir = published,
                            error = error,
                        )
                    }
                    if (published.exists() && !published.deleteRecursively()) {
                        error.addSuppressed(IllegalStateException("Failed to roll back imported project"))
                    }
                }
                throw error
            } finally {
                if (stagingDir.exists()) {
                    stagingDir.deleteRecursively()
                }
            }
        }
    }

    private fun ensureImportDestination(context: Context, storageManager: StorageManager, projectsRoot: File) {
        check(storageManager.hasProjectStoragePermission(projectsRoot)) {
            Strings.public_projects_access_denied.strOr(context)
        }
        if ((!projectsRoot.exists() && !projectsRoot.mkdirs()) || !projectsRoot.isDirectory) {
            throw IllegalStateException(Strings.error_create_project_dir.strOr(context))
        }
    }

    /** Cancellation is control flow, never an import failure for the UI to toast. */
    private inline fun importResult(context: Context, importProject: () -> File): Result<File> = try {
        Result.success(importProject())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (denied: SecurityException) {
        Result.failure(IOException(Strings.project_import_access_lost.strOr(context), denied))
    } catch (missing: FileNotFoundException) {
        Result.failure(IOException(Strings.project_import_source_unavailable.strOr(context), missing))
    } catch (limit: ArchiveLimitException) {
        Result.failure(IllegalArgumentException(Strings.error_project_import_too_large.strOr(context), limit))
    } catch (failure: IOException) {
        Result.failure(IOException(Strings.project_import_io_failed.strOr(context), failure))
    } catch (failure: Exception) {
        Result.failure(failure)
    }

    suspend fun importArchive(
        context: Context,
        uri: Uri,
        projectsRoot: File,
        projectLocationManager: ProjectLocationManager,
        storageManager: StorageManager,
    ): Result<File> = withContext(Dispatchers.IO) {
        importResult(context) {
            require(uri.scheme == ContentResolver.SCHEME_CONTENT) {
                Strings.project_import_source_unavailable.strOr(context)
            }
            ensureImportDestination(context, storageManager, projectsRoot)

            val displayName = queryDisplayName(context, uri)
                ?.takeIf { it.isNotBlank() }
                ?: "imported_project.zip"
            val jobContext = currentCoroutineContext()
            val tempArchive = copyArchiveToCache(context, uri, displayName) { jobContext.ensureActive() }
            val stagingDir = File(projectsRoot, ".import-${UUID.randomUUID()}")
            var importedProjectDir: File? = null
            var importedMetadata: ProjectMetadata? = null

            if (!stagingDir.mkdirs()) {
                tempArchive.delete()
                throw IllegalStateException(Strings.toast_import_failed.strOr(context))
            }

            try {
                jobContext.ensureActive()
                extractArchive(context, tempArchive, stagingDir, displayName) { jobContext.ensureActive() }
                jobContext.ensureActive()
                importedProjectDir = finalizeImportedProject(context, stagingDir, projectsRoot, displayName)
                importedMetadata = ensureUniqueImportedProjectIdentity(
                    projectDir = importedProjectDir,
                    projectsRoot = projectsRoot,
                    projectLocationManager = projectLocationManager,
                )
                projectLocationManager.registerProjectAndAwait(importedProjectDir)
                importedProjectDir
            } catch (error: Throwable) {
                importedProjectDir?.let { projectDir ->
                    importedMetadata?.id?.let { projectId ->
                        unregisterImportedProjectMapping(
                            projectLocationManager = projectLocationManager,
                            projectId = projectId,
                            projectDir = projectDir,
                            error = error,
                        )
                    }
                }
                importedProjectDir?.let { projectDir ->
                    if (projectDir.exists() && !projectDir.deleteRecursively()) {
                        error.addSuppressed(IllegalStateException("Failed to roll back imported project"))
                    }
                }
                throw error
            } finally {
                runCatching { tempArchive.delete() }
                if (stagingDir.exists()) {
                    stagingDir.deleteRecursively()
                }
            }
        }
    }

    private fun copyArchiveToCache(context: Context, uri: Uri, displayName: String, ensureActive: () -> Unit): File {
        val cacheDir = File(context.cacheDir, "project-imports").apply { mkdirs() }
        val tempArchive = File(
            cacheDir,
            "project-import-${UUID.randomUUID()}-${ProjectImportNamePolicy.cacheFileName(displayName)}"
        )

        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                tempArchive.outputStream().use { output ->
                    val buffer = ByteArray(COPY_BUFFER_SIZE)
                    var copiedBytes = 0L
                    while (true) {
                        ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        copiedBytes += read.toLong()
                        if (copiedBytes > archiveLimits.maxArchiveBytes) {
                            throw IllegalArgumentException(Strings.error_project_import_too_large.strOr(context))
                        }
                        output.write(buffer, 0, read)
                    }
                }
            } ?: throw IllegalStateException(Strings.project_import_source_unavailable.strOr(context))
        } catch (error: Throwable) {
            runCatching { tempArchive.delete() }.onFailure(error::addSuppressed)
            throw error
        }

        return tempArchive
    }

    private fun extractArchive(
        context: Context,
        archiveFile: File,
        targetDir: File,
        displayName: String,
        ensureActive: () -> Unit,
    ) {
        when (detectArchiveKind(archiveFile, displayName)) {
            ArchiveKind.ZIP -> extractZip(context, archiveFile, targetDir, ensureActive)
            ArchiveKind.TAR -> TarExtractor.extract(
                archiveFile,
                targetDir,
                symlinkPolicy = TarExtractor.SymlinkPolicy.REJECT_LINKS,
                ensureActive = ensureActive,
                limits = archiveLimits,
            )
            null -> throw IllegalArgumentException(Strings.error_invalid_project_archive.strOr(context))
        }
    }

    private fun finalizeImportedProject(
        context: Context,
        stagingDir: File,
        projectsRoot: File,
        displayName: String
    ): File {
        val topLevelEntries = stagingDir.listFiles()
            ?.filterNot(::shouldIgnoreTopLevelEntry)
            .orEmpty()

        if (topLevelEntries.isEmpty()) {
            throw IllegalArgumentException(Strings.error_project_archive_empty.strOr(context))
        }

        val sourceDir = topLevelEntries.singleOrNull()
            ?.takeIf { it.isDirectory }
            ?: stagingDir
        val projectName = ProjectImportNamePolicy.projectName(
            if (sourceDir == stagingDir) stripArchiveSuffix(displayName) else sourceDir.name
        )
        val targetDir = File(projectsRoot, projectName)

        if (targetDir.exists()) {
            throw IllegalArgumentException(Strings.error_project_name_exists.strOr(context))
        }

        if (!sourceDir.renameTo(targetDir)) {
            throw IllegalStateException(Strings.toast_import_failed.strOr(context))
        }

        if (sourceDir != stagingDir && stagingDir.exists()) {
            stagingDir.deleteRecursively()
        }

        return targetDir
    }

    private fun extractZip(context: Context, archiveFile: File, targetDir: File, ensureActive: () -> Unit) {
        ZipArchiveValidator.validate(archiveFile, archiveLimits, ensureActive)
        val budget = ArchiveExtractionBudget(archiveLimits, archiveFile.length())
        ZipFile(archiveFile).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                ensureActive()
                val entry = entries.nextElement()
                val safeName = ArchivePathSafety.sanitizeRelativePath(entry.name)
                if (safeName.isBlank()) throw IllegalArgumentException("Invalid archive path: ${entry.name}")
                budget.beginEntry(safeName, entry.size)

                val entryFile = ArchivePathSafety.resolveEntryFile(targetDir, safeName, "project archive entry")
                if (entry.isDirectory) {
                    ensureDirectory(context, entryFile)
                } else {
                    entryFile.parentFile?.let { ensureDirectory(context, it) }
                    zip.getInputStream(entry).use { input ->
                        entryFile.outputStream().use { output ->
                            budget.copyEntry(input, output, safeName, ensureActive)
                        }
                    }
                }
            }
        }
    }

    private fun ensureDirectory(context: Context, directory: File) {
        if ((!directory.exists() && !directory.mkdirs()) || !directory.isDirectory) {
            throw IllegalStateException(Strings.toast_import_failed.strOr(context))
        }
    }

    private suspend fun ensureUniqueImportedProjectIdentity(
        projectDir: File,
        projectsRoot: File,
        projectLocationManager: ProjectLocationManager,
    ): ProjectMetadata {
        val metadata = ProjectMetadataStore.ensure(projectDir, displayNameFallback = projectDir.name)
        val projectPath = projectDir.canonicalOrAbsolutePath()
        val registeredConflict = projectLocationManager.getProjectLocation(metadata.id)
            ?.takeIf { it.sourceRootPath != projectPath }
            ?.let { File(it.sourceRootPath).isDirectory }
            ?: false
        var managedConflict = false
        for (other in projectsRoot.listFiles().orEmpty()) {
            if (!other.isDirectory || other.canonicalOrAbsolutePath() == projectPath) continue
            if (ProjectMetadataStore.read(other)?.id == metadata.id) {
                managedConflict = true
                break
            }
        }
        if (!registeredConflict && !managedConflict) return metadata

        val reidentified = metadata.copy(id = ProjectIdentity.create())
        check(ProjectMetadataStore.write(projectDir, reidentified)) {
            "Failed to assign a unique imported project identity"
        }
        return reidentified
    }

    private suspend fun unregisterImportedProjectMapping(
        projectLocationManager: ProjectLocationManager,
        projectId: String,
        projectDir: File,
        error: Throwable,
    ) {
        val expectedPath = projectDir.canonicalOrAbsolutePath()
        val mappedToImportedProject = projectLocationManager.getProjectLocation(projectId)
            ?.sourceRootPath == expectedPath
        if (!mappedToImportedProject) return

        // A cancelled import must still undo its registration before deleting the published files.
        runCatching {
            withContext(NonCancellable) {
                projectLocationManager.unregisterProjectAndAwait(projectId, deleteWorkspace = false)
            }
        }.onFailure(error::addSuppressed)
    }

    private fun detectArchiveKind(archiveFile: File, displayName: String): ArchiveKind? {
        val lowerName = displayName.lowercase()
        return when {
            lowerName.endsWith(".zip") -> ArchiveKind.ZIP
            tarSuffixes.any { lowerName.endsWith(it) } -> ArchiveKind.TAR
            isZipFile(archiveFile) -> ArchiveKind.ZIP
            else -> null
        }
    }

    private fun isZipFile(file: File): Boolean {
        val header = ByteArray(4)
        val bytesRead = file.inputStream().use { input ->
            input.read(header)
        }
        return bytesRead >= 4 &&
            header[0] == 0x50.toByte() &&
            header[1] == 0x4B.toByte() &&
            header[2] == 0x03.toByte() &&
            header[3] == 0x04.toByte()
    }

    private fun shouldIgnoreTopLevelEntry(file: File): Boolean = file.name == "__MACOSX" || file.name == ".DS_Store"

    private fun stripArchiveSuffix(fileName: String): String {
        val matchedSuffix = tarSuffixes
            .plus(".zip")
            .firstOrNull { fileName.endsWith(it, ignoreCase = true) }

        return when {
            matchedSuffix != null -> fileName.dropLast(matchedSuffix.length)
            else -> fileName.substringBeforeLast('.', fileName)
        }
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? {
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (!cursor.moveToFirst()) return@use null
                    val columnIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (columnIndex < 0) return@use null
                    cursor.getString(columnIndex)
                }
        } catch (unsupported: UnsupportedOperationException) {
            // A display name is optional; access denial and cancellation, on the other hand, are not.
            Timber.tag(TAG).d("Document provider does not support querying the archive name")
            null
        }
    }

    private enum class ArchiveKind {
        ZIP,
        TAR
    }

    private fun File.canonicalOrAbsolutePath(): String = runCatching { canonicalPath }.getOrElse { absolutePath }
}

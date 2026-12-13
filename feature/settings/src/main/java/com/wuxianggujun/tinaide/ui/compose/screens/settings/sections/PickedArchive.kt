package com.wuxianggujun.tinaide.ui.compose.screens.settings.sections

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.wuxianggujun.tinaide.core.i18n.Strings
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import timber.log.Timber

internal const val ARCHIVE_COPY_BUFFER_BYTES = 64 * 1024

internal data class ArchiveMetadata(val displayName: String?, val sizeBytes: Long?)

internal suspend fun queryArchiveMetadata(context: Context, uri: Uri): ArchiveMetadata =
    runInterruptible(Dispatchers.IO) {
        try {
            context.contentResolver.query(
                uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null,
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val name = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val size = cursor.getColumnIndex(OpenableColumns.SIZE)
                ArchiveMetadata(
                    if (name >= 0) cursor.getString(name) else null,
                    if (size >= 0 && !cursor.isNull(size)) cursor.getLong(size) else null,
                )
            } ?: ArchiveMetadata(null, null)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: RuntimeException) {
            Timber.w("Could not query archive metadata: %s", error.javaClass.simpleName)
            ArchiveMetadata(null, null)
        }
    }

internal fun deleteTemporaryArchive(file: File) {
    try {
        if (file.exists() && !file.delete()) Timber.w("Could not remove temporary archive")
    } catch (error: SecurityException) {
        Timber.w("Could not remove temporary archive: %s", error.javaClass.simpleName)
    }
}

internal fun Context.openPickedArchive(uri: Uri): InputStream =
    try {
        contentResolver.openInputStream(uri) ?: throw FileNotFoundException()
    } catch (error: FileNotFoundException) {
        throw IOException(getString(Strings.toast_log_archive_import_failed), error)
    } catch (error: SecurityException) {
        throw IOException(getString(Strings.toast_log_archive_import_failed), error)
    }

/** The provider supplies bytes and a format hint, never a cache path. The consumer borrows the file. */
internal suspend fun <T> withStagedCompilerArchive(
    cacheDir: File,
    displayName: String,
    openInput: () -> InputStream,
    consume: suspend (File) -> T,
): T = withContext(Dispatchers.IO) {
    val operation = currentCoroutineContext()
    val extension = CompilerSettingsSectionSupport.resolveArchiveExtension(displayName)
    val archive = File.createTempFile("compiler-import-", extension, cacheDir)
    try {
        runInterruptible {
            openInput().use { input ->
                archive.outputStream().use { output ->
                    val buffer = ByteArray(ARCHIVE_COPY_BUFFER_BYTES)
                    while (true) {
                        operation.ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                    }
                }
            }
        }
        operation.ensureActive()
        consume(archive)
    } finally {
        deleteTemporaryArchive(archive)
    }
}

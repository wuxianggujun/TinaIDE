package com.wuxianggujun.tinaide.storage

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import com.wuxianggujun.tinaide.core.common.io.ArchiveExtractionBudget
import com.wuxianggujun.tinaide.core.common.io.ArchiveExtractionLimits
import com.wuxianggujun.tinaide.core.common.io.ArchivePathSafety
import com.wuxianggujun.tinaide.core.i18n.Strings
import com.wuxianggujun.tinaide.core.i18n.strOr
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardOpenOption

/** Reads a single user-selected SAF tree; document IDs are opaque and never used as file paths. */
internal class ProjectDocumentTree(private val context: Context, private val tree: Uri) {
    init {
        require(tree.scheme == ContentResolver.SCHEME_CONTENT && DocumentsContract.isTreeUri(tree)) {
            Strings.project_import_source_unavailable.strOr(context)
        }
    }

    private val rootId = DocumentsContract.getTreeDocumentId(tree)
    private val resolver = context.contentResolver

    fun displayName(): String = query(documentUri(rootId), ROOT_COLUMNS) { cursor ->
        if (!cursor.moveToFirst() || cursor.string(Document.COLUMN_MIME_TYPE) != Document.MIME_TYPE_DIR) unavailable()
        cursor.string(Document.COLUMN_DISPLAY_NAME)?.takeIf(String::isNotBlank) ?: unavailable()
    }

    // Only compare identities for the platform provider. Even here, all source reads go via the URI grant.
    private fun volumeRelativePath(dir: File): String? {
        if (tree.authority != "com.android.externalstorage.documents" || ':' !in rootId) return null
        val base = when (rootId.substringBefore(':')) {
            "primary" -> Environment.getExternalStorageDirectory()
            "home" -> Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
            else -> return null
        }.canonicalFile.toPath()
        val path = dir.canonicalFile.toPath()
        return if (path.startsWith(base)) base.relativize(path).joinToString("/") else null
    }

    fun isSameDirectory(dir: File): Boolean = volumeRelativePath(dir) == rootId.substringAfter(':').trimEnd('/')

    fun containsDestination(dir: File): Boolean {
        val destination = volumeRelativePath(dir) ?: return false
        val source = rootId.substringAfter(':').trimEnd('/')
        return source.isEmpty() || destination == source || destination.startsWith("$source/")
    }

    fun copyTo(target: File, limits: ArchiveExtractionLimits, ensureActive: () -> Unit) {
        val root = target.canonicalFile
        check(root.mkdir()) { Strings.toast_import_failed.strOr(context) }
        val budget = ArchiveExtractionBudget(limits)
        val directories = ArrayDeque<Pair<String, String>>()
        val visitedDirectories = mutableSetOf(rootId)
        directories.add(rootId to "")
        while (directories.isNotEmpty()) {
            ensureActive()
            val (id, relativeParent) = directories.removeLast()
            forEachChild(id) { childId, name, isDirectory, size ->
                ensureActive()
                // An opaque provider may expose our own staging directory under the selected tree.
                require(!isDirectory || name != root.parentFile?.name) {
                    Strings.error_project_import_recursive_source.strOr(context)
                }
                val path = if (relativeParent.isEmpty()) name else "$relativeParent/$name"
                val output = try {
                    ArchivePathSafety.resolveEntryFile(root, path).also { ArchivePathSafety.requireNoSymlinkComponents(root, it) }
                } catch (invalid: IllegalArgumentException) {
                    invalidEntry(invalid)
                }
                if (output.exists()) invalidEntry()
                budget.beginEntry(path, size, isDirectory)
                if (isDirectory) {
                    if (!visitedDirectories.add(childId)) invalidEntry()
                    check(output.mkdir()) { Strings.toast_import_failed.strOr(context) }
                    directories.add(childId to path)
                } else {
                    val input = resolver.openInputStream(documentUri(childId)) ?: unavailable()
                    input.use {
                        Files.newOutputStream(output.toPath(), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE).use { destination ->
                            budget.copyEntry(input, destination, path, ensureActive)
                        }
                    }
                }
            }
        }
    }

    private fun forEachChild(id: String, visit: (String, String, Boolean, Long) -> Unit) {
        query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, id), CHILD_COLUMNS) { cursor ->
            val sizeColumn = cursor.getColumnIndex(Document.COLUMN_SIZE)
            while (cursor.moveToNext()) {
                val childId = cursor.string(Document.COLUMN_DOCUMENT_ID)?.takeIf(String::isNotEmpty) ?: invalidEntry()
                val name = cursor.string(Document.COLUMN_DISPLAY_NAME) ?: invalidEntry()
                if (name.isBlank() || name == "." || name == ".." || '/' in name || '\\' in name || '\u0000' in name) invalidEntry()
                val type = cursor.string(Document.COLUMN_MIME_TYPE) ?: invalidEntry()
                val size = if (sizeColumn < 0 || cursor.isNull(sizeColumn)) -1L else cursor.getLong(sizeColumn)
                visit(childId, name, type == Document.MIME_TYPE_DIR, size)
            }
        }
    }

    private fun Cursor.string(column: String): String? {
        val index = getColumnIndex(column)
        return if (index < 0 || isNull(index)) null else getString(index)
    }

    private fun documentUri(id: String): Uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)

    private inline fun <T> query(uri: Uri, columns: Array<String>, read: (Cursor) -> T): T {
        return resolver.query(uri, columns, null, null, null)?.use { cursor ->
            if (cursor.extras.getBoolean(DocumentsContract.EXTRA_LOADING) || cursor.extras.containsKey(DocumentsContract.EXTRA_ERROR)) {
                unavailable()
            }
            read(cursor)
        } ?: unavailable()
    }

    private fun unavailable(): Nothing = throw IllegalStateException(Strings.project_import_source_unavailable.strOr(context))

    private fun invalidEntry(cause: Throwable? = null): Nothing =
        throw IllegalArgumentException(Strings.project_import_invalid_document.strOr(context), cause)

    private companion object {
        val ROOT_COLUMNS = arrayOf(Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE)
        val CHILD_COLUMNS = arrayOf(
            Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE,
        )
    }
}

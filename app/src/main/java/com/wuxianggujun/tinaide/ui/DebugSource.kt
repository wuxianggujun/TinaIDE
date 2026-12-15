package com.wuxianggujun.tinaide.ui

import android.content.Context
import com.wuxianggujun.tinaide.core.compile.BuildDiagnosticParser
import com.wuxianggujun.tinaide.core.debug.SourceLocation
import com.wuxianggujun.tinaide.core.security.PathValidator
import com.wuxianggujun.tinaide.storage.ProjectPaths
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** LLDB and compiler positions are one-based. Convert only at this boundary. */
internal data class EditorSource(val file: File, val line: Int, val column: Int)

private val logTimestamp = Regex("""^\p{Nd}{2}:\p{Nd}{2}:\p{Nd}{2}  """)
private val terminalColors = Regex("""\x1B\[[0-9;]*m""")

internal fun parseBuildLocation(line: String): SourceLocation? {
    val message = line.replaceFirst(logTimestamp, "").replace(terminalColors, "").trimStart()
    val diagnostic = BuildDiagnosticParser.parse(message).singleOrNull() ?: return null
    if (diagnostic.line <= 0 || diagnostic.file.isBlank()) return null
    return SourceLocation(diagnostic.file, diagnostic.line, diagnostic.column)
}

internal suspend fun resolveEditorSource(context: Context, root: String?, location: SourceLocation): EditorSource? =
    withContext(Dispatchers.IO) {
        if (root.isNullOrBlank() || location.line <= 0 || location.file.isBlank()) return@withContext null
        val validator = PathValidator(context.applicationContext)
        val path = location.file
        val hostPath = when {
            path.startsWith("/projects/") || path.startsWith("/workspace/") -> {
                if (!validator.isGuestPathAllowed(path)) return@withContext null
                val base = if (path.startsWith("/projects/")) ProjectPaths.getPrivateProjectsRoot(context)
                    else ProjectPaths.getWorkspaceRoot(context)
                File(base, path.substringAfter('/', "").substringAfter('/')).path
            }
            else -> path
        }
        val source = resolveProjectFile(File(root), hostPath) ?: return@withContext null
        if (!validator.isHostPathAllowed(source.path) || !source.isFile) return@withContext null
        EditorSource(source, location.line - 1, location.column.coerceAtLeast(1) - 1)
    }

internal fun resolveProjectFile(project: File, path: String): File? {
    if (path.isBlank() || path.any { it.isISOControl() }) return null
    return try {
        val root = project.canonicalFile
        val candidate = File(path).let { if (it.isAbsolute) it else File(root, path) }.canonicalFile
        candidate.takeIf { it != root && it.startsWith(root) }
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    }
}

package com.wuxianggujun.tinaide.ui

import android.content.Context
import com.wuxianggujun.tinaide.core.debug.Breakpoint
import com.wuxianggujun.tinaide.core.security.PathValidator
import java.io.File
import java.security.MessageDigest

/** Private, per-project editor preferences. Only stable source locations are persisted. */
internal class ProjectBreakpointStorage(context: Context, val root: File) {
    private val prefs = context.getSharedPreferences("tinaide_project_breakpoints", Context.MODE_PRIVATE)
    private val validator = PathValidator(context.applicationContext)
    private val key = MessageDigest.getInstance("SHA-256").digest(root.absolutePath.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

    fun accepts(file: File): Boolean {
        if (!file.startsWith(root) || !file.isFile) return false
        val resolved = resolveProjectFile(root, file.absolutePath) ?: return false
        return validator.isHostPathAllowed(resolved.path)
    }

    fun read(): List<Breakpoint> = prefs.getStringSet(key, emptySet()).orEmpty().asSequence()
        .mapNotNull { row ->
            val fields = row.split('\t', limit = 3)
            if (fields.size != 3 || fields[0] !in setOf("0", "1")) return@mapNotNull null
            val line = fields[1].toIntOrNull()?.takeIf { it in 0 until Int.MAX_VALUE } ?: return@mapNotNull null
            val relative = File(fields[2])
            if (relative.isAbsolute || relative.normalize() != relative) return@mapNotNull null
            val file = File(root, fields[2])
            if (!accepts(file)) return@mapNotNull null
            Breakpoint(id = 0, file = file.absolutePath, line = line, enabled = fields[0] == "1")
        }.sortedWith(compareBy({ it.file }, { it.line })).toList()

    fun save(points: List<Breakpoint>) {
        val rows = points.mapNotNullTo(mutableSetOf()) { point ->
            val file = File(point.file)
            if (!file.startsWith(root) || point.line < 0 || point.file.any { it.isISOControl() }) return@mapNotNullTo null
            val relative = file.relativeTo(root).invariantSeparatorsPath
            "${if (point.enabled) 1 else 0}\t${point.line}\t$relative"
        }
        val editor = prefs.edit()
        if (rows.isEmpty()) editor.remove(key) else editor.putStringSet(key, rows)
        editor.apply()
    }
}

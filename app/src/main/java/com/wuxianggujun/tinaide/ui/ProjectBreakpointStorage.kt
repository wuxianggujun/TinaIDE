package com.wuxianggujun.tinaide.ui

import android.content.Context
import com.wuxianggujun.tinaide.core.debug.Breakpoint
import com.wuxianggujun.tinaide.core.debug.isValidDebugExpression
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

    fun isPersistenceEnabled(): Boolean = prefs.getBoolean(persistenceKey, true)

    fun setPersistenceEnabled(enabled: Boolean) {
        val editor = prefs.edit().putBoolean(persistenceKey, enabled)
        if (!enabled) editor.remove(key)
        editor.apply()
    }

    fun read(): List<Breakpoint> {
        if (!isPersistenceEnabled()) return emptyList()
        return prefs.getStringSet(key, emptySet()).orEmpty().asSequence()
            .mapNotNull { row ->
                val fields = row.split('\t', limit = 5)
                if (fields.size != 3 && fields.size != 5) return@mapNotNull null
                if (fields[0] !in setOf("0", "1")) return@mapNotNull null
                val line = fields[1].toIntOrNull()?.takeIf { it in 0 until Int.MAX_VALUE }
                    ?: return@mapNotNull null
                val relative = File(fields[2])
                if (relative.isAbsolute || relative.normalize() != relative) return@mapNotNull null
                val file = File(root, fields[2])
                if (!accepts(file)) return@mapNotNull null
                val condition = fields.getOrNull(3)?.takeIf(String::isNotEmpty)
                    ?.takeIf(::isValidDebugExpression)
                val ignoreCount = if (fields.size == 5) {
                    fields[4].toIntOrNull()?.takeIf { it >= 0 } ?: return@mapNotNull null
                } else 0
                Breakpoint(
                    id = 0,
                    file = file.absolutePath,
                    line = line,
                    enabled = fields[0] == "1",
                    condition = condition,
                    ignoreCount = ignoreCount,
                )
            }
            .sortedWith(compareBy({ it.file }, { it.line }))
            .toList()
    }

    fun save(points: List<Breakpoint>) {
        if (!isPersistenceEnabled()) {
            prefs.edit().remove(key).apply()
            return
        }
        val rows = points.mapNotNullTo(mutableSetOf()) { point ->
            val file = File(point.file)
            if (!file.startsWith(root) || point.line < 0 || point.file.any { it.isISOControl() }) return@mapNotNullTo null
            val relative = file.relativeTo(root).invariantSeparatorsPath
            val condition = point.condition?.takeIf(::isValidDebugExpression).orEmpty()
            val ignoreCount = point.ignoreCount.coerceAtLeast(0)
            "${if (point.enabled) 1 else 0}\t${point.line}\t$relative\t$condition\t$ignoreCount"
        }
        val editor = prefs.edit()
        if (rows.isEmpty()) editor.remove(key) else editor.putStringSet(key, rows)
        editor.apply()
    }

    private val persistenceKey: String get() = "${key}_persistence_enabled"
}

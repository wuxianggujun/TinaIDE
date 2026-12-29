package com.wuxianggujun.tinaide.core.debug

private val createdId = Regex("""(?m)^\s*Breakpoint (\d+):""")
private val listedId = Regex("""^\s*(?:Breakpoint )?(\d+):""")
private val hits = Regex("""\bhit count = (\d+)""")
private val unresolved = Regex("""(?i)\bpending\b|\b0 locations?\b|\b(?:locations|resolved) = 0\b|\berror:""")

internal fun quoted(value: String): String {
    require(value.none { it.isISOControl() || it == '`' })
    return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
}

internal fun Breakpoint.setCommand(): String = buildString {
    require(file.isNotBlank() && file.none { it.isISOControl() || it == '`' })
    require(line in 0 until Int.MAX_VALUE && ignoreCount >= 0)
    append("breakpoint set --file ").append(quoted(file)).append(" --line ").append(line + 1)
    condition?.let {
        require(isValidDebugExpression(it))
        append(" --condition ").append(quoted(it))
    }
    if (ignoreCount > 0) append(" --ignore-count ").append(ignoreCount)
}

internal fun temporaryBreakpointCommand(file: String, line: Int): String =
    Breakpoint(id = 0, file = file, line = line).setCommand() + " --one-shot true"

internal fun parseCreatedBreakpointId(output: String): Long? =
    createdId.find(output)?.groupValues?.get(1)?.toLongOrNull()

internal fun isBreakpointResolved(output: String): Boolean = !unresolved.containsMatchIn(output)

/** LLDB assigns its own ids. Keep unchanged breakpoints installed so their counters survive edits. */
internal class LldbBreakpoints(private val mapFile: (String) -> String = { it }) {
    private val installed = mutableMapOf<Breakpoint, Long>()
    private var initialized = false

    fun temporaryCommand(file: String, line: Int): String = temporaryBreakpointCommand(mapFile(file), line)

    /** Stop the batch on a null reply. Only a live session can retry a rejected edit. */
    suspend fun sync(store: BreakpointStore, command: suspend (String) -> String?): Boolean {
        // Reconcile leftover LLDB entries once. Later edits must preserve hit counters.
        if (!initialized) {
            val listing = command("breakpoint list") ?: return false
            val ids = listing.lineSequence().mapNotNull {
                listedId.find(it)?.groupValues?.get(1)?.toLongOrNull()
            }.distinct()
            for (id in ids) {
                val result = command("breakpoint delete $id") ?: return false
                check(!result.contains("error:", ignoreCase = true)) { result.trim() }
            }
            initialized = true
        }
        // LLDB may take long enough for the user to edit more breakpoints before Continue.
        // Recheck the configuration after each batch, ignoring verification and hit counts.
        while (true) {
            val enabled = store.getEnabled().map { it.configuration() }.toSet()
            if (installed.keys == enabled) return true
            for (point in installed.keys - enabled) {
                val output = command("breakpoint delete ${installed.getValue(point)}") ?: return false
                if (!output.contains("error:", ignoreCase = true)) installed.remove(point)
                else error(output.trim())
            }
            for (point in enabled - installed.keys) {
                // Store and reconcile by editor identity, only translate at the LLDB boundary.
                val output = command(point.copy(file = mapFile(point.file)).setCommand()) ?: return false
                val id = parseCreatedBreakpointId(output)
                    ?: error(output.trim().ifBlank { "LLDB did not return a breakpoint id" })
                installed[point] = id
                store.updateRuntime(point, verified = isBreakpointResolved(output), hitCount = 0)
            }
        }
    }

    suspend fun refreshCounts(store: BreakpointStore, command: suspend (String) -> String?): Boolean {
        if (installed.isEmpty()) return true
        val byId = installed.entries.associate { it.value to it.key }
        val listing = command("breakpoint list") ?: return false
        listing.lineSequence().forEach { line ->
            val id = listedId.find(line)?.groupValues?.get(1)?.toLongOrNull() ?: return@forEach
            val point = byId[id] ?: return@forEach
            val count = hits.find(line)?.groupValues?.get(1)?.toIntOrNull() ?: return@forEach
            store.updateRuntime(point, verified = !unresolved.containsMatchIn(line), hitCount = count)
        }
        return true
    }
}

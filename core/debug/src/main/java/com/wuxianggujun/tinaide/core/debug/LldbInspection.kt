package com.wuxianggujun.tinaide.core.debug

private val threadLine = Regex("""^\s*(\*?)\s*thread #(\d+)\b[:,]?\s*(.*)$""")
private val stopReason = Regex("""stop reason = ([^\r\n]+)""", RegexOption.IGNORE_CASE)
private val breakpointId = Regex("""^breakpoint (\d+)\b""", RegexOption.IGNORE_CASE)
private val entryFunction = Regex("""(?:^|`)main(?:\(|\s|$)""")
private val signalName = Regex("""\bSIG[A-Z0-9]+\b""")

internal fun parseThreads(output: String): List<DebugThread> = output.lineSequence().mapNotNull { line ->
    val match = threadLine.matchEntire(line) ?: return@mapNotNull null
    val index = match.groupValues[2].toIntOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
    DebugThread(index, match.groupValues[3].take(256))
}.distinctBy { it.index }.toList()

internal data class LldbStop(val reason: PauseReason, val detail: String?, val thread: Int)

internal fun parseLldbStop(
    output: String,
    entryId: Long?,
    fallback: LldbStop,
    function: String? = null,
    runtime: RuntimeBreakpoints = RuntimeBreakpoints(),
): LldbStop {
    val selected = output.lineSequence().mapNotNull { threadLine.matchEntire(it) }
        .firstOrNull { it.groupValues[1] == "*" }
    val thread = selected?.groupValues?.get(2)?.toIntOrNull() ?: fallback.thread
    val reason = stopReason.find(selected?.value ?: output)?.groupValues?.get(1)?.trim()?.removePrefix("one-shot ")
        ?: return fallback.copy(thread = thread)
    val signal = signalName.find(reason)?.value
    val kind = when {
        reason.startsWith("exception", true) -> PauseReason.EXCEPTION
        reason.startsWith("watchpoint ", true) -> {
            val id = reason.substringAfter(' ').substringBefore(' ').toLongOrNull()
            return LldbStop(PauseReason.WATCHPOINT, runtime.writes[id] ?: id?.let { "#$it" }, thread)
        }
        reason.startsWith("signal", true) -> if (signal == "SIGINT") PauseReason.USER_REQUEST else PauseReason.SIGNAL
        reason.startsWith("breakpoint", true) -> {
            val id = breakpointId.find(reason)?.groupValues?.get(1)?.toLongOrNull()
            if (id != null && id == runtime.cppThrowId) return LldbStop(PauseReason.EXCEPTION, "C++", thread)
            // With linker64 the one-shot site may be deleted before the stop is rendered.
            // A site number is not a breakpoint id. Use the first main frame only in that case.
            val entry = when {
                fallback.reason == PauseReason.ENTRY && function != null -> entryFunction.containsMatchIn(function)
                entryId != null && id != null -> id == entryId
                fallback.reason != PauseReason.ENTRY -> false
                function == null -> return fallback.copy(thread = thread)
                else -> entryFunction.containsMatchIn(function)
            }
            if (entry) PauseReason.ENTRY else PauseReason.BREAKPOINT
        }
        reason.startsWith("step", true) || reason.startsWith("instruction step", true) ||
            reason.startsWith("plan complete", true) -> PauseReason.STEP
        else -> return fallback.copy(thread = thread)
    }
    val detail = when (kind) {
        PauseReason.SIGNAL -> signal ?: reason.removePrefix("signal ").take(100)
        PauseReason.EXCEPTION -> reason.substringAfter(' ', "").take(100).ifBlank { null }
        else -> null
    }
    return LldbStop(kind, detail, thread)
}

private val identifier = Regex("""[\p{L}_][\p{L}\p{N}_]*""")
private val subscript = Regex("""\[\d+]""")

/** Parse only data already printed by LLDB. Never evaluate a member while expanding it. */
internal fun parseVariables(output: String): List<Variable> {
    val roots = mutableListOf<Variable>()
    val parents = ArrayDeque<Variable>()
    val children = ArrayDeque<MutableList<Variable>>()
    fun append(variable: Variable) {
        (children.lastOrNull() ?: roots).add(variable)
    }
    fun closeParent() {
        val parent = parents.removeLast().copy(children = children.removeLast())
        append(parent)
    }
    var overflow = 0
    for (raw in output.lineSequence()) {
        val line = raw.trim()
        if (line == "}" || line == "},") {
            if (overflow > 0) overflow-- else if (parents.isNotEmpty()) closeParent()
            continue
        }
        val split = line.indexOf(" = ")
        if (split < 1) continue
        val value = line.substring(split + 3).trim()
        val composite = value == "{" || value.endsWith(" {")
        if (overflow > 0 || parents.size >= 32) {
            if (composite) overflow++
            continue
        }
        val left = line.substring(0, split).trim()
        val typed = left.startsWith('(') && ") " in left
        val name = if (typed) left.substringAfterLast(") ").trim() else left.substringAfterLast(' ')
        if (name.isEmpty()) continue
        val type = if (typed) left.substringBeforeLast(") ").drop(1) else left.substringBeforeLast(' ', "")
        val parent = parents.lastOrNull()
        val expression = when {
            parent == null -> name.takeIf(identifier::matches)
            parent.expression == null -> null
            subscript.matches(name) -> parent.expression + name
            identifier.matches(name) -> parent.expression + "." + name
            else -> null
        }?.takeIf(::isValidDebugExpression)
        val variable = Variable(name, if (composite) value.dropLast(1).trimEnd() + "{…}" else value, type, expression = expression)
        if (composite) {
            parents.addLast(variable)
            children.addLast(mutableListOf())
        } else append(variable)
    }
    while (parents.isNotEmpty()) closeParent()
    return roots
}

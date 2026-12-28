package com.wuxianggujun.tinaide.core.debug

private val threadLine = Regex("""^\s*(\*?)\s*thread #(\d+)\b[:,]?\s*(.*)$""")
private val stopReason = Regex("""stop reason = ([^\r\n]+)""", RegexOption.IGNORE_CASE)
private val breakpointId = Regex("""^breakpoint (\d+)\b""", RegexOption.IGNORE_CASE)
private val entryFunction = Regex("""(?:^|`)main(?:\(|\s|$)""")
private val signalName = Regex("""\bSIG[A-Z0-9]+\b""")

private fun threadHeaders(output: String) = output.lineSequence().mapNotNull { threadLine.matchEntire(it) }

internal fun selectedThreadIndex(output: String): Int? = threadHeaders(output)
    .firstOrNull { it.groupValues[1] == "*" }?.groupValues?.get(2)?.toIntOrNull()

/** LLDB can print several threads in one stop. Keep headerless replies usable as well. */
internal fun selectedThreadLines(
    output: String,
    fallbackThread: Int,
    marked: Int? = selectedThreadIndex(output),
): Sequence<String> = sequence {
    // A partial stop can precede 'thread list'. Never guess between unmarked threads.
    val target = marked ?: fallbackThread.takeIf { it > 0 } ?: threadHeaders(output)
        .mapNotNull { it.groupValues[2].toIntOrNull() }.distinct().singleOrNull()
    var include = marked == null
    for (line in output.lineSequence()) {
        val header = threadLine.matchEntire(line)
        if (header != null) {
            val index = header.groupValues[2].toIntOrNull()
            include = target != null && index == target && (marked == null || header.groupValues[1] == "*")
        }
        if (include) yield(line)
    }
}

internal fun parseThreads(output: String): List<DebugThread> = threadHeaders(output).mapNotNull { match ->
    val index = match.groupValues[2].toIntOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
    DebugThread(index, match.groupValues[3].take(256))
}.distinctBy { it.index }.toList()

internal data class LldbStop(val reason: PauseReason, val detail: String?, val thread: Int) {
    fun faultStack(frames: List<StackFrame>): DebugFaultStack? {
        if (frames.isEmpty() || (reason != PauseReason.SIGNAL && reason != PauseReason.EXCEPTION)) return null
        return DebugFaultStack(reason, detail, thread, frames.take(64))
    }
}

// LLDB on Linux/Android can print only the signal number on exit. A program may also
// return that number itself, so this is evidence of a preceding stop, not proof of a crash.
internal fun DebugFaultStack.matchesExit(signal: String?, exitCode: Int?): Boolean {
    if (reason != PauseReason.SIGNAL || detail == null) return false
    if (signal != null) return detail == signal
    val number = when (detail) {
        "SIGILL" -> 4
        "SIGTRAP" -> 5
        "SIGABRT" -> 6
        "SIGBUS" -> 7
        "SIGFPE" -> 8
        "SIGSEGV" -> 11
        "SIGSYS" -> 31
        else -> return false
    }
    return exitCode == number
}

internal fun parseLldbStop(
    output: String,
    entryId: Long?,
    fallback: LldbStop,
    function: String? = null,
    runtime: RuntimeBreakpoints = RuntimeBreakpoints(),
): LldbStop {
    val marked = selectedThreadIndex(output)
    val thread = marked ?: fallback.thread
    // Once a thread header is present, source excerpts below it cannot supply a stop reason.
    val summary = selectedThreadLines(output, fallback.thread, marked)
        .firstOrNull { threadLine.matches(it) || stopReason.containsMatchIn(it) }
        ?: return fallback.copy(thread = thread)
    val reason = stopReason.find(summary)?.groupValues?.get(1)?.trim()?.removePrefix("one-shot ")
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
private val fixedArray = Regex("""[^\[\]()]+\[([0-9]+)]""")
private const val MAX_ARRAY_PAGE = 24

/** Only a unique local with a contiguous, indexed preview can be addressed unambiguously. */
internal fun parseVariables(output: String): List<Variable> {
    val variables = parseVariableTree(output)
    val counts = variables.groupingBy { it.name }.eachCount()
    return variables.map { variable ->
        val preview = variable.children
        if (preview.isEmpty() || variable.expression != variable.name || counts[variable.name] != 1) return@map variable
        val total = fixedArray.matchEntire(variable.type)?.groupValues?.get(1)?.toIntOrNull() ?: return@map variable
        if (total <= preview.size || preview.indices.any { preview[it].name != "[$it]" }) return@map variable
        if (variable.name.length + "[${total - 1}]".length > MAX_DEBUG_EXPRESSION_LENGTH) return@map variable
        val page = DebugArrayPage(0, minOf(preview.size, MAX_ARRAY_PAGE), total)
        // LLDB omits child types in the preview but prints them for explicitly requested indices.
        val elementType = variable.type.substringBefore('[').trim()
        val elements = preview.take(page.pageSize).map { if (it.type.isEmpty()) it.copy(type = elementType) else it }
        variable.copy(children = elements, arrayPage = page)
    }
}

/** Use LLDB's variable paths only. A range such as a[1-3] denotes a bitfield, not an array slice. */
internal fun Variable.arrayPageCommand(first: Int): String? {
    val page = arrayPage ?: return null
    if (expression != name || !identifier.matches(name) || page.pageSize !in 1..MAX_ARRAY_PAGE) return null
    if (first == page.first || first !in 0 until page.total || first % page.pageSize != 0) return null
    val last = page.copy(first = first).last
    return (first..last).joinToString(" ", prefix = "frame variable -T -D 2 -- ") { "$name[$it]" }
}

internal fun Variable.withArrayPage(first: Int, output: String): Variable? {
    val page = arrayPage?.copy(first = first) ?: return null
    val elements = parseVariableTree(output, array = this)
    if (elements.size != page.last - first + 1) return null
    if (elements.indices.any { elements[it].expression != "$name[${first + it}]" }) return null
    return copy(children = elements, arrayPage = page)
}

/** Parse only data already printed by LLDB. Never evaluate a member while expanding it. */
private fun parseVariableTree(output: String, array: Variable? = null): List<Variable> {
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
        val printed = if (typed) left.substringAfterLast(") ").trim() else left.substringAfterLast(' ')
        val name = if (parents.isEmpty() && array != null) {
            if (!printed.startsWith(array.name)) return emptyList()
            printed.removePrefix(array.name)
        } else printed
        if (name.isEmpty()) continue
        val type = if (typed) left.substringBeforeLast(") ").drop(1) else left.substringBeforeLast(' ', "")
        val parent = parents.lastOrNull() ?: array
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
    if (array != null && parents.isNotEmpty()) return emptyList()
    while (parents.isNotEmpty()) closeParent()
    return roots
}

package com.wuxianggujun.tinaide.core.debug

/** LLDB assigns these ids within a process. Never persist a watched stack address. */
data class RuntimeBreakpoints(
    val cppThrowId: Long? = null,
    val writes: Map<Long, String> = emptyMap(),
)

private val createdWatchpoint = Regex("""(?m)^\s*(?:Watchpoint created: )?Watchpoint (\d+):""")
private val simpleVariable = Regex("""[\p{L}_][\p{L}\p{N}_]*""")

// A null command reply means the session changed or ended, so the edit cannot proceed.
internal suspend fun RuntimeBreakpoints.withCppThrow(
    enabled: Boolean,
    command: suspend (String) -> String?,
): RuntimeBreakpoints {
    if (enabled == (cppThrowId != null)) return this
    if (!enabled) {
        command("breakpoint delete $cppThrowId") ?: return this
        return copy(cppThrowId = null)
    }
    val reply = command("breakpoint set --language-exception c++ --on-throw true --on-catch false") ?: return this
    val id = checkNotNull(parseCreatedBreakpointId(reply)) { reply.trim() }
    if (!isBreakpointResolved(reply)) {
        command("breakpoint delete $id") ?: return this
        error(reply.trim())
    }
    return copy(cppThrowId = id)
}

internal suspend fun RuntimeBreakpoints.withWriteWatch(
    variable: Variable,
    command: suspend (String) -> String?,
): RuntimeBreakpoints {
    require(variable.name == variable.expression && simpleVariable.matches(variable.name))
    val reply = command("watchpoint set variable --watch write -- ${variable.name}") ?: return this
    val id = checkNotNull(createdWatchpoint.find(reply)?.groupValues?.get(1)?.toLongOrNull()) { reply.trim() }
    return copy(writes = writes + (id to variable.name))
}

internal suspend fun RuntimeBreakpoints.withoutWriteWatch(
    id: Long,
    command: suspend (String) -> String?,
): RuntimeBreakpoints {
    if (id !in writes) return this
    command("watchpoint delete $id") ?: return this
    return copy(writes = writes - id)
}

package com.wuxianggujun.tinaide.core.debug

private val framePattern = Regex("""^\s*\*?\s*frame #(\d+):\s+0x([0-9a-fA-F]+)\s+(.+)$""")
private val sourcePattern = Regex("""^(.+?):(\d+)(?::(\d+))?$""")

internal fun parseBacktrace(output: String, fallbackThread: Int = 0): List<StackFrame> =
    selectedThreadLines(output, fallbackThread).mapNotNull(::parseFrame).distinctBy { it.id }.toList()

private fun parseFrame(line: String): StackFrame? {
    val match = framePattern.matchEntire(line.trimEnd()) ?: return null
    val id = match.groupValues[1].toIntOrNull() ?: return null
    val address = match.groupValues[2].toULongOrNull(16)?.toLong() ?: 0L
    val description = match.groupValues[3]
    val source = sourcePattern.matchEntire(description.substringAfterLast(" at ", ""))
    return StackFrame(
        id = id,
        name = if (source == null) description else description.substringBeforeLast(" at "),
        file = source?.groupValues?.get(1),
        line = source?.groupValues?.get(2)?.toIntOrNull()?.takeIf { it > 0 },
        address = address,
        column = source?.groupValues?.get(3)?.toIntOrNull() ?: 0,
    )
}

internal fun StackFrame.sourceLocation(): SourceLocation? {
    val path = file?.takeIf { it.isNotBlank() } ?: return null
    val number = line?.takeIf { it > 0 } ?: return null
    return SourceLocation(path, number, column, name, address)
}

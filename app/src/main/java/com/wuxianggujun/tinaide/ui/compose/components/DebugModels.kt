package com.wuxianggujun.tinaide.ui.compose.components

import com.wuxianggujun.tinaide.core.debug.isValidDebugExpression

/**
 * 断点数据（用于UI显示）
 */
data class BreakpointInfo(
    val id: Int,
    val file: String,
    val line: Int,
    val enabled: Boolean,
    val verified: Boolean = false,
    val condition: String? = null,
    val ignoreCount: Int = 0,
    val hitCount: Int = 0,
)

/**
 * 调试状态
 */
enum class DebugStatus {
    IDLE, // 空闲
    STARTING, // 启动中
    PAUSED, // 暂停（可以单步）
    RUNNING, // 运行中
    TERMINATED // 已终止
}

typealias DebugVariable = com.wuxianggujun.tinaide.core.debug.Variable

private val constQualifier = Regex("""\bconst\b""")
private val pointerType = Regex("""\*\s*(?:(?:const|volatile)\s*)*&?$""")
private val nullAddress = Regex("""^(?:0[xX]0+|0|nullptr|NULL|\(nil\))(?:\s|$)""")
private val voidType = Regex("""(?:(?:const|volatile)\s+)*void(?:\s+(?:const|volatile))*""")

private val DebugVariable.hasValue: Boolean
    get() = value.isNotBlank() && !value.startsWith('<') && !value.endsWith("{…}")

// Only LLDB paths already parsed from frame variables can be used as the assignment target.
internal val DebugVariable.canAssign: Boolean
    get() = expression != null && hasValue && children.isEmpty() && !type.endsWith(']') &&
        !constQualifier.containsMatchIn(type.substringAfterLast('*'))

internal fun DebugVariable.assignment(input: String): String? {
    if (!canAssign || input.isBlank()) return null
    return "($expression) = (${input.trim()})".takeIf(::isValidDebugExpression)
}

internal val DebugVariable.dereference: String?
    get() {
        if (expression == null || !hasValue || !pointerType.containsMatchIn(type) || nullAddress.containsMatchIn(value)) return null
        if (voidType.matches(type.substringBeforeLast('*').trim())) return null
        return "*($expression)".takeIf(::isValidDebugExpression)
    }

/**
 * 栈帧数据
 */
data class StackFrame(
    val id: Int,
    val name: String,
    val file: String,
    val line: Int,
    val column: Int = 0,
)

internal fun com.wuxianggujun.tinaide.core.debug.StackFrame.toUiFrame() =
    StackFrame(id, name, file.orEmpty(), line ?: 0, column)

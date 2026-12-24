package com.wuxianggujun.tinaide.ui.compose.components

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

package com.wuxianggujun.tinaide.core.debug

/**
 * 调试会话状态机
 *
 * 状态转换:
 * - Idle -> Starting: 用户点击调试
 * - Starting -> Paused: 目标就绪/首次断点
 * - Starting -> Terminated: 启动失败
 * - Paused -> Running: Continue/Step
 * - Running -> Paused: 命中断点/单步完成
 * - Running -> Terminated: 程序退出/崩溃
 * - Paused -> Terminated: 用户停止
 * - * -> Idle: 会话清理完成
 */
sealed class DebugState {

    /** 空闲状态，无调试任务 */
    object Idle : DebugState()

    /** 正在启动调试会话 */
    data class Starting(
        val sessionId: String,
        val programPath: String,
        val entrySymbol: String
    ) : DebugState()

    /** 目标暂停（断点/单步/首次入口） */
    data class Paused(
        val sessionId: String,
        val reason: PauseReason,
        val location: SourceLocation? = null,
        val threadId: Int = 0,
        val stopId: Long = 0,
        val stopDetail: String? = null,
        val threads: List<DebugThread> = emptyList(),
    ) : DebugState()

    /** 目标正在执行 */
    data class Running(
        val sessionId: String,
        val canPause: Boolean = false,
    ) : DebugState()

    /** 会话已终止 */
    data class Terminated(
        val sessionId: String,
        val reason: TerminateReason,
        val exitCode: Int? = null,
        val message: String? = null
    ) : DebugState()
}

/** 暂停原因 */
enum class PauseReason {
    ENTRY, // 首次入口
    BREAKPOINT, // 命中断点
    STEP, // 单步完成
    EXCEPTION, // 异常
    SIGNAL, // 信号
    USER_REQUEST, // 用户请求暂停
    THREAD_SELECTED,
    WATCHPOINT,
}

/** 终止原因 */
enum class TerminateReason {
    NORMAL_EXIT, // 正常退出
    CRASH, // 崩溃
    TIMEOUT, // 超时
    USER_STOP, // 用户停止
    ERROR // 内部错误
}

enum class DebugRefreshStatus {
    IDLE,
    REFRESHING,
    FAILED,
}

/** 源码位置 */
data class SourceLocation(
    val file: String,
    val line: Int,
    val column: Int = 0,
    val function: String? = null,
    val address: Long = 0
)

/** 断点信息 */
data class Breakpoint(
    val id: Int,
    val file: String,
    val line: Int,
    val enabled: Boolean = true,
    val condition: String? = null,
    val hitCount: Int = 0,
    val address: Long = 0,
    val verified: Boolean = false,
    val ignoreCount: Int = 0,
)

internal fun Breakpoint.configuration() = copy(verified = false, address = 0, hitCount = 0)

const val MAX_DEBUG_EXPRESSION_LENGTH = 512

fun isValidDebugExpression(value: String): Boolean = value.isNotBlank() &&
    value.length <= MAX_DEBUG_EXPRESSION_LENGTH && value.none { it.isISOControl() || it == '`' }

data class WatchExpression(val expression: String, val result: String? = null, val failed: Boolean = false)

/** LLDB thread index (#N), not the system tid. */
data class DebugThread(val index: Int, val description: String)

/** 调用栈帧 */
data class StackFrame(
    val id: Int,
    val name: String,
    val file: String?,
    val line: Int?,
    val address: Long,
    val column: Int = 0,
)

/** 变量信息 */
data class Variable(
    val name: String,
    val value: String,
    val type: String,
    val children: List<Variable> = emptyList(),
    val expression: String? = null,
)

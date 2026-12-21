package com.wuxianggujun.tinaide.terminal.persistence

/**
 * 终端会话快照的持久化边界。
 *
 * 把存储抽象出来是为了让保存/恢复的时序可以在不创建真实 Termux 会话的情况下回归，
 * 也避免状态协调逻辑直接依赖 Room 实现。
 */
internal interface TerminalStateStore {
    suspend fun load(projectPath: String): ProjectTerminalState?

    suspend fun save(projectPath: String, state: ProjectTerminalState)

    suspend fun clear(projectPath: String)
}

internal class RoomTerminalStateStore(
    private val storage: TerminalStateStorage,
) : TerminalStateStore {
    override suspend fun load(projectPath: String): ProjectTerminalState? = storage.load(projectPath)

    override suspend fun save(projectPath: String, state: ProjectTerminalState) = storage.save(projectPath, state)

    override suspend fun clear(projectPath: String) = storage.clear(projectPath)
}

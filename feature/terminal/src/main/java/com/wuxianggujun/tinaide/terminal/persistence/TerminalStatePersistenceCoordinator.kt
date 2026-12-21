package com.wuxianggujun.tinaide.terminal.persistence

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 串行化终端状态的恢复、保存和清理。
 *
 * 终端 Activity 的恢复是异步的，而 onPause 保存是同步触发的。若用户在恢复完成前旋转屏幕或切后台，
 * 内存中尚未恢复的空列表不能覆盖项目原有的会话快照。恢复期间只记录待保存意图，恢复结束后
 * 再重新捕获当前状态写入。
 */
internal class TerminalStatePersistenceCoordinator(
    private val store: TerminalStateStore,
    private val scope: CoroutineScope,
) {
    private val guard = Any()
    private val writeMutex = Mutex()
    private var restoringProjectPath: String? = null
    private var pendingSaveAfterRestore: String? = null
    private var latestSaveGeneration = 0L

    fun restore(
        projectPath: String,
        loadAndApply: suspend () -> Unit,
        captureCurrentState: suspend () -> ProjectTerminalState,
    ) {
        synchronized(guard) {
            if (restoringProjectPath != null) return
            restoringProjectPath = projectPath
        }

        scope.launch(Dispatchers.IO) {
            writeMutex.withLock {
                try {
                    loadAndApply()
                } finally {
                    val shouldSave = synchronized(guard) {
                        if (restoringProjectPath == projectPath) restoringProjectPath = null
                        if (pendingSaveAfterRestore == projectPath) {
                            pendingSaveAfterRestore = null
                            true
                        } else {
                            false
                        }
                    }
                    if (shouldSave) {
                        try {
                            val state = captureCurrentState()
                            store.save(projectPath, state)
                        } catch (cancellation: CancellationException) {
                            throw cancellation
                        } catch (_: Exception) {
                            // 恢复成功不应因后续保存失败被当成失败。
                        }
                    }
                }
            }
        }
    }

    fun save(projectPath: String, state: ProjectTerminalState) {
        val generation = synchronized(guard) {
            if (restoringProjectPath != null) {
                // 此时内存可能仍处于恢复前的空列表；只记录保存意图，避免把空快照写入。
                pendingSaveAfterRestore = projectPath
                return
            }
            ++latestSaveGeneration
        }
        scope.launch(Dispatchers.IO) {
            writeMutex.withLock {
                try {
                    while (true) {
                        val canWrite = synchronized(guard) {
                            generation == latestSaveGeneration && restoringProjectPath == null
                        }
                        if (canWrite) break
                        if (generation != synchronized(guard) { latestSaveGeneration }) return@withLock
                        delay(10)
                    }
                    store.save(projectPath, state)
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (_: Exception) {
                    // 异常由下一次生命周期保存重试，不终止共享作用域。
                }
            }
        }
    }

    fun clear(projectPath: String) {
        synchronized(guard) {
            ++latestSaveGeneration
            if (pendingSaveAfterRestore == projectPath) pendingSaveAfterRestore = null
        }
        scope.launch(Dispatchers.IO) {
            writeMutex.withLock {
                try {
                    store.clear(projectPath)
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (_: Exception) {
                    // 清理失败不应终止共享作用域。
                }
            }
        }
    }
}

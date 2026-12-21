package com.wuxianggujun.tinaide.core.debug

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * 断点存储
 *
 * 独立于调试会话的断点管理，支持:
 * - 在代码编辑时添加/删除断点
 * - 调试会话启动时同步到调试器
 * - 持久化断点配置
 */
class BreakpointStore {

    private val _breakpoints = MutableStateFlow<List<Breakpoint>>(emptyList())
    val breakpoints: StateFlow<List<Breakpoint>> = _breakpoints.asStateFlow()

    private var nextId = AtomicInteger(1)

    /** Publish one project snapshot without carrying over runtime IDs, addresses or verification. */
    fun restore(saved: List<Breakpoint>) {
        _breakpoints.value = saved.distinctBy { it.file to it.line }.map {
            Breakpoint(
                id = nextId.getAndIncrement(),
                file = it.file,
                line = it.line,
                enabled = it.enabled,
                condition = it.condition?.takeIf(::isValidDebugExpression),
                ignoreCount = it.ignoreCount.coerceAtLeast(0),
            )
        }
    }

    /**
     * Keep line breakpoints attached to source when an edit changes the line layout.
     * Breakpoints in removed middle lines are discarded; the final affected line follows
     * its surviving suffix, and a newline inserted at column zero moves the original line.
     */
    fun onSourceEdited(
        file: String,
        startLine: Int,
        startColumn: Int,
        endLine: Int,
        lineDelta: Int,
        newLineBreakCount: Int,
        pureInsertion: Boolean,
    ): Boolean {
        if (lineDelta == 0 || startLine < 0 || endLine < startLine) return false
        var changed = false
        _breakpoints.update { points ->
            val transformed = points.mapNotNull { point ->
                if (point.file != file) return@mapNotNull (point to point.line)
                val newLine = when {
                    point.line < startLine -> point.line
                    point.line > endLine -> point.line + lineDelta
                    point.line == endLine && endLine > startLine -> startLine + newLineBreakCount
                    point.line == startLine && pureInsertion && startColumn == 0 && lineDelta > 0 ->
                        point.line + lineDelta
                    point.line == startLine -> startLine
                    else -> null
                }
                if (newLine == null) {
                    changed = true
                    null
                } else if (newLine != point.line) {
                    changed = true
                    point.configuration().copy(line = newLine) to point.line
                } else {
                    point to point.line
                }
            }
            val uniqueByLocation = linkedMapOf<Pair<String, Int>, Pair<Breakpoint, Int>>()
            transformed.forEach { (point, originalLine) ->
                val location = point.file to point.line
                val existing = uniqueByLocation[location]
                if (existing == null) {
                    uniqueByLocation[location] = point to originalLine
                } else {
                    changed = true
                    if (point.file == file && originalLine == startLine && existing.second != startLine) {
                        uniqueByLocation[location] = point to originalLine
                    }
                }
            }
            val unique = uniqueByLocation.values.map { it.first }
            if (unique.size != transformed.size) changed = true
            unique
        }
        return changed
    }

    /**
     * 添加断点
     */
    fun add(file: String, line: Int, condition: String? = null): Breakpoint {
        require(condition == null || isValidDebugExpression(condition))
        val bp = Breakpoint(
            id = nextId.getAndIncrement(),
            file = file,
            line = line,
            condition = condition
        )
        _breakpoints.update { it + bp }
        return bp
    }

    /**
     * 移除断点
     */
    fun remove(id: Int): Boolean {
        var found = false
        _breakpoints.update { list ->
            val newList = list.filter { it.id != id }
            found = newList.size < list.size
            newList
        }
        return found
    }

    /**
     * 按文件和行号移除断点
     */
    fun removeByLocation(file: String, line: Int): Boolean {
        var found = false
        _breakpoints.update { list ->
            val newList = list.filter { !(it.file == file && it.line == line) }
            found = newList.size < list.size
            newList
        }
        return found
    }

    /** 行号只显示已启用的断点。点击未显示的禁用断点时恢复配置，不要悄悄删除。 */
    fun toggle(file: String, line: Int): Breakpoint? {
        val existing = getAt(file, line) ?: return add(file, line)
        if (!existing.enabled) {
            toggleEnabled(existing.id)
            return getAt(file, line)
        }
        remove(existing.id)
        return null
    }

    /**
     * 切换断点启用状态
     */
    fun toggleEnabled(id: Int): Boolean {
        var found = false
        _breakpoints.update { list ->
            list.map { bp ->
                if (bp.id == id) {
                    found = true
                    bp.configuration().copy(enabled = !bp.enabled)
                } else {
                    bp
                }
            }
        }
        return found
    }

    fun configure(id: Int, condition: String?, ignoreCount: Int) {
        require(ignoreCount >= 0 && (condition == null || isValidDebugExpression(condition)))
        _breakpoints.update { list ->
            list.map { bp ->
                if (bp.id == id && (bp.condition != condition || bp.ignoreCount != ignoreCount)) {
                    bp.configuration().copy(condition = condition, ignoreCount = ignoreCount)
                } else bp
            }
        }
    }

    internal fun updateRuntime(expected: Breakpoint, verified: Boolean, hitCount: Int) {
        _breakpoints.update { list ->
            list.map { bp ->
                if (bp.id == expected.id && bp.configuration() == expected) {
                    bp.copy(verified = verified, hitCount = hitCount)
                } else bp
            }
        }
    }

    /**
     * 获取指定文件的所有断点
     */
    fun getForFile(file: String): List<Breakpoint> = _breakpoints.value.filter { it.file == file }

    /**
     * 获取指定位置的断点
     */
    fun getAt(file: String, line: Int): Breakpoint? = _breakpoints.value.find { it.file == file && it.line == line }

    /**
     * 检查指定位置是否有断点
     */
    fun hasBreakpoint(file: String, line: Int): Boolean = _breakpoints.value.any { it.file == file && it.line == line }

    /**
     * 更新断点的验证状态和地址
     */
    fun updateVerified(id: Int, address: Long, verified: Boolean) {
        _breakpoints.update { list ->
            list.map { bp ->
                if (bp.id == id) {
                    bp.copy(address = address, verified = verified)
                } else {
                    bp
                }
            }
        }
    }

    /**
     * 更新断点命中次数
     */
    fun incrementHitCount(id: Int) {
        _breakpoints.update { list ->
            list.map { bp ->
                if (bp.id == id) {
                    bp.copy(hitCount = bp.hitCount + 1)
                } else {
                    bp
                }
            }
        }
    }

    /**
     * 清除所有断点的验证状态
     * 在调试会话结束时调用
     */
    fun clearVerification() {
        _breakpoints.update { list ->
            list.map { bp ->
                bp.configuration()
            }
        }
    }

    /**
     * 清除所有断点
     */
    fun clear() {
        _breakpoints.value = emptyList()
        nextId.set(1)
    }

    /**
     * 获取所有启用的断点
     */
    fun getEnabled(): List<Breakpoint> = _breakpoints.value.filter { it.enabled }
}

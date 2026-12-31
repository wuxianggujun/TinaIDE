package com.wuxianggujun.tinaide.terminal.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.wuxianggujun.tinaide.core.terminal.ExtraKeysLayout
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 快捷键序列定义
 */
object QuickKeys {
    fun sequence(key: String): String = when (key) {
        "ESC" -> ESC
        "TAB" -> TAB
        "HOME" -> HOME
        "END" -> END
        "PGUP" -> PAGE_UP
        "PGDN" -> PAGE_DOWN
        "ENTER" -> ENTER
        "DEL" -> DELETE
        "INS" -> INSERT
        else -> key
    }

    const val ESC = "\u001b"
    const val TAB = "\t"
    const val ENTER = "\r"

    // 方向键
    const val ARROW_UP = "\u001b[A"
    const val ARROW_DOWN = "\u001b[B"
    const val ARROW_RIGHT = "\u001b[C"
    const val ARROW_LEFT = "\u001b[D"

    // 功能键
    const val HOME = "\u001b[H"
    const val END = "\u001b[F"
    const val PAGE_UP = "\u001b[5~"
    const val PAGE_DOWN = "\u001b[6~"
    const val DELETE = "\u001b[3~"
    const val INSERT = "\u001b[2~"

    // 常用符号
    const val PIPE = "|"
    const val SLASH = "/"
    const val BACKSLASH = "\\"
    const val DASH = "-"
    const val UNDERSCORE = "_"
    const val TILDE = "~"
    const val BACKTICK = "`"
    const val AMPERSAND = "&"
    const val SEMICOLON = ";"
    const val COLON = ":"
    const val DOLLAR = "$"
    const val AT = "@"
    const val HASH = "#"
    const val ASTERISK = "*"
    const val QUESTION = "?"
    const val EXCLAMATION = "!"
    const val PERCENT = "%"
    const val CARET = "^"
    const val EQUALS = "="
    const val PLUS = "+"
    const val LESS_THAN = "<"
    const val GREATER_THAN = ">"
    const val OPEN_BRACKET = "["
    const val CLOSE_BRACKET = "]"
    const val OPEN_BRACE = "{"
    const val CLOSE_BRACE = "}"
    const val OPEN_PAREN = "("
    const val CLOSE_PAREN = ")"
    const val SINGLE_QUOTE = "'"
    const val DOUBLE_QUOTE = "\""
}

/**
 * 左侧各行独立滚动，右侧保留方向键。
 */
@Composable
fun TerminalExtraKeys(
    ctrlEnabled: Boolean,
    altEnabled: Boolean,
    onCtrlToggle: () -> Unit,
    onAltToggle: () -> Unit,
    onKey: (String) -> Unit,
    modifier: Modifier = Modifier,
    layout: String = "",
) {
    Surface(
        modifier = modifier,
        color = Color(0xFF2D2D2D),
        tonalElevation = 4.dp
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier.weight(1f)
            ) {
                val rows = remember(layout) { ExtraKeysLayout.parse(layout) ?: ExtraKeysLayout.defaults }
                rows.forEach { keys ->
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState())
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        keys.forEach { key ->
                            when (key) {
                                "CTRL" -> ToggleKey(key, ctrlEnabled, onCtrlToggle)
                                "ALT" -> ToggleKey(key, altEnabled, onAltToggle)
                                else -> ExtraKey(key) { onKey(QuickKeys.sequence(key)) }
                            }
                        }
                    }
                }
            }

            // 右侧：方向键十字布局（固定位置）
            ArrowKeyPad(onKey = onKey)
        }
    }
}

/**
 * 方向键十字布局
 *     ↑
 *   ← ↓ →
 */
@Composable
private fun ArrowKeyPad(onKey: (String) -> Unit) {
    Box(
        modifier = Modifier
            .width(100.dp)
            .padding(end = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // 上箭头
            ArrowKey(Icons.Filled.KeyboardArrowUp) { onKey(QuickKeys.ARROW_UP) }

            // 左、下、右箭头
            Row(
                horizontalArrangement = Arrangement.spacedBy(0.dp)
            ) {
                ArrowKey(Icons.AutoMirrored.Filled.KeyboardArrowLeft) { onKey(QuickKeys.ARROW_LEFT) }
                ArrowKey(Icons.Filled.KeyboardArrowDown) { onKey(QuickKeys.ARROW_DOWN) }
                ArrowKey(Icons.AutoMirrored.Filled.KeyboardArrowRight) { onKey(QuickKeys.ARROW_RIGHT) }
            }
        }
    }
}

@Composable
private fun ArrowKey(icon: ImageVector, onClick: () -> Unit) {
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(32.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(24.dp)
        )
    }
}

@Composable
private fun ExtraKey(label: String, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        modifier = Modifier
            .widthIn(min = 36.dp)
            .height(36.dp),
        shape = RoundedCornerShape(4.dp)
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            color = Color.White
        )
    }
}

@Composable
private fun ToggleKey(label: String, enabled: Boolean, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        modifier = Modifier
            .widthIn(min = 44.dp)
            .height(36.dp)
            .background(
                color = if (enabled) Color(0xFF4CAF50).copy(alpha = 0.3f) else Color.Transparent,
                shape = RoundedCornerShape(4.dp)
            ),
        shape = RoundedCornerShape(4.dp)
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            color = if (enabled) Color(0xFF4CAF50) else Color.White
        )
    }
}

@Composable
private fun KeyDivider() {
    Text(
        text = "│",
        color = Color.White.copy(alpha = 0.3f),
        fontSize = 14.sp,
        modifier = Modifier.padding(horizontal = 2.dp)
    )
}

package com.wuxianggujun.tinaide.core.terminal

/** Names are terminal key codes, independent of the display locale. */
object ExtraKeysLayout {
    const val DEFAULT = "ESC / - | ~ HOME END PGUP PGDN \\ ` $ @ # *\n" +
        "CTRL ALT TAB _ & ; : ? ! % ^ = + < > [ ] { } ( ) ' \""
    private val named = setOf("CTRL", "ALT", "ESC", "TAB", "HOME", "END", "PGUP", "PGDN", "ENTER", "DEL", "INS")
    private val whitespace = Regex("\\s+")
    val defaults = requireNotNull(parse(DEFAULT))

    fun parse(raw: String): List<List<String>>? {
        if (raw.isBlank()) return defaults
        val rows = raw.trim().lines().filter { it.isNotBlank() }
        if (rows.size !in 1..3) return null
        return rows.map { line ->
            val keys = line.trim().split(whitespace).map { if (it.length == 1) it else it.uppercase() }
            if (keys.size > 32 || keys.any { it !in named && (it.length != 1 || it[0] !in '!'..'~') }) return null
            keys
        }
    }
}

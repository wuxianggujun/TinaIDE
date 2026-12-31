package com.wuxianggujun.tinaide.core.util

object ShellCommandVariables {
    const val PROJECT_DIR = "{{PROJECT_DIR}}"
    const val OUTPUT_FILE = "{{OUTPUT_FILE}}"

    private val placeholders = listOf(PROJECT_DIR, OUTPUT_FILE).joinToString("|", transform = Regex::escape).toRegex()

    fun expand(command: String, projectDir: String, outputFile: String? = null): String =
        placeholders.replace(command) { match ->
            val value = if (match.value == PROJECT_DIR) projectDir else outputFile
            value?.let(NativeExecutableRunner::shellQuotePosix) ?: match.value
        }
}

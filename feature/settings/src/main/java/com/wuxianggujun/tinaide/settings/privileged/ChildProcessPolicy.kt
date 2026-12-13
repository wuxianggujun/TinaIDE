package com.wuxianggujun.tinaide.settings.privileged

import android.os.Build

internal enum class ChildProcessOperation { READ, RELAX, CLEAR_OVERRIDE }

/** The ADB instructions and the privileged implementation must target exactly the same setting. */
internal enum class ChildProcessPolicy(
    private val service: String,
    private val namespace: String,
    private val key: String,
    private val relaxedValue: String
) {
    COUNT_LIMIT("device_config", "activity_manager", "max_phantom_processes", Int.MAX_VALUE.toString()),
    MONITOR("settings", "global", "settings_enable_monitor_phantom_procs", "false");

    fun adbCommand(operation: ChildProcessOperation): String =
        "adb shell " + arguments(operation).joinToString(" ")

    fun execute(operation: ChildProcessOperation, run: (List<String>) -> String): String {
        fun invoke(action: ChildProcessOperation) = run(listOf("/system/bin/cmd") + arguments(action)).trim()
        fun read(): String = invoke(ChildProcessOperation.READ).also { value ->
            check(value == UNSET || when (this) {
                COUNT_LIMIT -> value.toIntOrNull()?.let { it >= 0 } == true
                MONITOR -> value == "true" || value == "false"
            }) { "Unexpected child-process setting response" }
        }

        val current = read()
        val expected = when (operation) {
            ChildProcessOperation.READ -> return current
            ChildProcessOperation.RELAX -> relaxedValue
            ChildProcessOperation.CLEAR_OVERRIDE -> UNSET
        }
        if (current == expected) return current
        val response = invoke(operation)
        return read().also {
            check(it == expected && !ERROR_RESPONSE.containsMatchIn(response)) { "Child-process setting not verified" }
        }
    }

    private fun arguments(operation: ChildProcessOperation): List<String> = when (operation) {
        ChildProcessOperation.READ -> listOf(service, "get", namespace, key)
        ChildProcessOperation.RELAX -> listOf(service, "put", namespace, key, relaxedValue)
        ChildProcessOperation.CLEAR_OVERRIDE -> listOf(service, "delete", namespace, key)
    }

    companion object {
        const val UNSET = "null" // Literal output from settings/device_config for an absent override.
        private val ERROR_RESPONSE = Regex("error|exception|denied|failed|failure", RegexOption.IGNORE_CASE)

        fun forSdk(sdk: Int): ChildProcessPolicy? = when {
            sdk >= Build.VERSION_CODES.S_V2 -> MONITOR
            sdk == Build.VERSION_CODES.S -> COUNT_LIMIT
            else -> null
        }
    }
}

package com.wuxianggujun.tinaide.core.proot

import android.content.Context
import com.wuxianggujun.tinaide.core.i18n.Strings
import com.wuxianggujun.tinaide.core.i18n.strOr
import com.wuxianggujun.tinaide.storage.ProjectPaths
import java.io.File
import java.util.UUID
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.deleteRecursively
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Report tool startup separately from compiling or debugging a real executable. */
enum class GuestProbe(val label: Int) {
    SHELL(Strings.proot_check_shell),
    APT(Strings.proot_check_apt),
    CLANG(Strings.proot_check_clang),
    CMAKE(Strings.proot_check_cmake),
    LLDB(Strings.proot_check_lldb),
    BUILD_RUN(Strings.proot_check_build_run),
    BREAKPOINT(Strings.proot_check_breakpoint),
    CMAKE_CONFIGURE(Strings.proot_check_cmake_configure),
    CMAKE_BUILD_RUN(Strings.proot_check_cmake_build_run),
}

@ConsistentCopyVisibility
data class GuestToolCheck internal constructor(
    val probe: GuestProbe,
    val command: String,
    val status: Status,
    val exitCode: Int? = null,
    val version: String? = null,
    private val failureStep: Int? = null,
) {
    enum class Status { PASSED, MISSING, TIMEOUT, FAILED, STDIO_FAILED, UNEXPECTED_OUTPUT, SKIPPED }

    val passed: Boolean get() = status == Status.PASSED

    fun description(context: Context): String {
        val detail = statusDescription(context)
        return failureStep?.let { Strings.proot_check_row.strOr(context, it.strOr(context), detail) } ?: detail
    }

    private fun statusDescription(context: Context): String = when (status) {
        Status.PASSED -> version ?: Strings.proot_check_passed.strOr(context)
        Status.MISSING -> Strings.proot_check_missing.strOr(context, command)
        Status.TIMEOUT -> Strings.proot_check_timeout.strOr(context)
        Status.FAILED -> Strings.proot_check_failed.strOr(context, exitCode ?: -1)
        Status.STDIO_FAILED -> Strings.debug_guest_lldb_stdio_failed.strOr(context)
        Status.UNEXPECTED_OUTPUT -> Strings.proot_check_unexpected.strOr(context)
        Status.SKIPPED -> Strings.proot_check_skipped.strOr(context)
    }
}

private const val MISSING = "__TINA_TOOL_MISSING__"
private const val SAMPLE_OUTPUT = "__TINA_GUEST_SAMPLE__"
private const val SAMPLE_SOURCE = """#include <stdio.h>
int main(int argc, char **argv) {
    puts("$SAMPLE_OUTPUT");
    return argc == 1 ? 0 : 1;
}
"""

/** Use the same rootfs for lookup, the probe and the subsequent interactive process. */
suspend fun PRootManager.probeGuestDebugger(): GuestToolCheck = withContext(Dispatchers.IO) {
    checkVersion(GuestProbe.LLDB, ToolchainPathResolver.findLldb(File(rootfsPath)), "lldb")
}

private suspend fun PRootManager.checkVersion(probe: GuestProbe, command: String, name: String): GuestToolCheck {
    // Pass the executable as an argv item. A broken loader can also exit 127.
    val script = "command -v \"\$1\" >/dev/null 2>&1 || { echo $MISSING; exit 127; }; exec \"\$@\""
    val result = execute(listOf("/bin/sh", "-c", script, "probe", command, "--version"), timeout = 10_000)
    val version = result.stdout.lineSequence().map { it.trim() }.firstOrNull {
        it.startsWith("$name ", ignoreCase = true) || it.startsWith("Ubuntu $name ", ignoreCase = true) ||
            it.startsWith("$name-", ignoreCase = true)
    }?.take(96)
    val check = result.checked(probe, command, version != null)
    return when {
        check.passed -> check.copy(version = version)
        !result.timedOut && result.exitCode == 127 && result.stdout.trim() == MISSING ->
            check.copy(status = GuestToolCheck.Status.MISSING)
        else -> check
    }
}

private fun PRootResult.checked(probe: GuestProbe, command: String, verified: Boolean): GuestToolCheck {
    val status = when {
        timedOut -> GuestToolCheck.Status.TIMEOUT
        probe == GuestProbe.BREAKPOINT && !verified && isGuestLldbStdioFailure(combinedOutput) -> GuestToolCheck.Status.STDIO_FAILED
        !isSuccess -> GuestToolCheck.Status.FAILED
        !verified -> GuestToolCheck.Status.UNEXPECTED_OUTPUT
        else -> GuestToolCheck.Status.PASSED
    }
    return GuestToolCheck(probe, command, status, exitCode)
}

/** Only identify LLDB launch diagnostics, never a mention of dup2 in the sample source. */
fun isGuestLldbStdioFailure(output: String): Boolean = output.lineSequence().any { line ->
    val message = line.trim().removePrefix("error:").trimStart()
    message == "dup2 failed: Invalid argument" || message == "dup2 failed: Function not implemented"
}

/** User-requested diagnostics only. Never install packages or execute user projects. */
suspend fun PRootManager.checkGuestToolchain(
    onProgress: (GuestToolCheck) -> Unit = {},
): List<GuestToolCheck> = withContext(Dispatchers.IO) {
    ensureSupportedRuntime()
    check(!PRootBootstrap.isInstalling() && isInstalled()) { Strings.proot_check_not_ready.strOr(context) }
    runGuestToolchainChecks(onProgress)
}

@OptIn(ExperimentalPathApi::class)
internal suspend fun PRootManager.runGuestToolchainChecks(onProgress: (GuestToolCheck) -> Unit): List<GuestToolCheck> {
    val checks = mutableListOf<GuestToolCheck>()
    fun record(check: GuestToolCheck): GuestToolCheck {
        checks += check
        onProgress(check)
        return check
    }

    val shell = execute(PRootManager.launchProbeCommand, timeout = 5_000)
    val startup = record(shell.checked(GuestProbe.SHELL, "/bin/sh", PRootManager.isSuccessfulLaunchProbe(shell.exitCode, shell.stdout)))
    if (!startup.passed) return checks

    record(checkVersion(GuestProbe.APT, "apt-get", "apt"))
    val clang = record(checkVersion(GuestProbe.CLANG, ToolchainPathResolver.findClang(File(rootfsPath)), "clang"))
    val cmake = record(checkVersion(GuestProbe.CMAKE, "cmake", "cmake"))
    val lldb = record(probeGuestDebugger())
    fun skip(probe: GuestProbe, tool: GuestToolCheck) = record(GuestToolCheck(probe, tool.command, GuestToolCheck.Status.SKIPPED))
    fun skipCmake() {
        skip(GuestProbe.CMAKE_CONFIGURE, cmake)
        skip(GuestProbe.CMAKE_BUILD_RUN, cmake)
    }
    if (!clang.passed) {
        skip(GuestProbe.BUILD_RUN, clang)
        skip(GuestProbe.BREAKPOINT, lldb)
        skipCmake()
        return checks
    }

    val directory = File(ProjectPaths.getWorkspaceRoot(context), ".tina-check-${UUID.randomUUID()}")
    check(directory.mkdirs()) { Strings.proot_check_workspace_failed.strOr(context) }
    suspend fun checkSample(probe: GuestProbe, build: PRootResult, command: String, executable: String): GuestToolCheck {
        if (!build.isSuccess) {
            return build.checked(probe, command, verified = false).copy(failureStep = Strings.menu_section_build)
        }
        val run = execute(listOf(executable), workDir = directory.absolutePath, timeout = 5_000)
        val check = run.checked(probe, executable, run.stdout.trim() == SAMPLE_OUTPUT)
        return if (check.passed) check else check.copy(failureStep = Strings.action_run)
    }
    try {
        val build = execute(
            listOf(clang.command, "-g", "-O0", "-x", "c", "-", "-o", "sample"),
            workDir = directory.absolutePath, timeout = 15_000, stdin = SAMPLE_SOURCE,
        )
        val sample = record(checkSample(GuestProbe.BUILD_RUN, build, clang.command, "./sample"))
        if (sample.passed && lldb.passed) record(checkBreakpoint(lldb.command, directory)) else skip(GuestProbe.BREAKPOINT, lldb)

        // A working cmake --version does not verify a generator, linker or build tool.
        // Keep the direct Clang/LLDB checks independent of CMake and its build tree.
        if (!cmake.passed) {
            skipCmake()
            return checks
        }
        File(directory, "sample.c").writeText(SAMPLE_SOURCE)
        File(directory, "CMakeLists.txt").writeText(
            "cmake_minimum_required(VERSION 3.16)\nproject(tina_check C)\nadd_executable(tina_check sample.c)\n",
        )
        val configure = execute(
            listOf(cmake.command, "-S", ".", "-B", "cmake-out", "-DCMAKE_C_COMPILER=${clang.command}", "-DCMAKE_BUILD_TYPE=Debug"),
            workDir = directory.absolutePath, timeout = 15_000,
        )
        record(configure.checked(GuestProbe.CMAKE_CONFIGURE, cmake.command, verified = true))
        if (configure.isSuccess) {
            val compiled = execute(
                listOf(cmake.command, "--build", "cmake-out", "--parallel", "1"),
                workDir = directory.absolutePath, timeout = 15_000,
            )
            record(checkSample(GuestProbe.CMAKE_BUILD_RUN, compiled, cmake.command, "./cmake-out/tina_check"))
        } else {
            skip(GuestProbe.CMAKE_BUILD_RUN, cmake)
        }
        return checks
    } finally {
        // Includes the generated build tree. Do not follow symlinks from the guest.
        directory.toPath().deleteRecursively()
    }
}

private suspend fun PRootManager.checkBreakpoint(lldb: String, directory: File): GuestToolCheck {
    val result = execute(
        listOf(
            lldb, "--batch", "--no-lldbinit", "--no-use-colors", "--file", "./sample",
            "-o", "settings set target.disable-aslr false", "-o", "breakpoint set --name main",
            "-o", "run", "-o", "frame variable -T -D 2 -- argc", "-o", "continue",
        ),
        workDir = directory.absolutePath, timeout = 15_000,
    )
    val failure = guestBreakpointFailure(result.stdout)
    val check = result.checked(GuestProbe.BREAKPOINT, lldb, verified = failure == null)
    return if (failure == GuestProbe.BREAKPOINT.label || check.status == GuestToolCheck.Status.STDIO_FAILED) {
        check
    } else check.copy(failureStep = failure)
}

private val normalExit = Regex("""^Process \d+ exited with status = 0(?:\s|$)""")
private val breakpointStop = Regex("""\bstop reason = breakpoint \d+\b""")

/** The command echo and the stack frame's argument summary cannot satisfy the variable check. */
internal fun guestBreakpointFailure(output: String): Int? {
    val lines = output.lineSequence().map { it.trim() }.iterator()
    if (!lines.asSequence().any { breakpointStop.containsMatchIn(it) }) return GuestProbe.BREAKPOINT.label
    if (!lines.asSequence().any { it == "(int) argc = 1" }) return Strings.debug_tab_variables_label
    if (!lines.asSequence().any { it == SAMPLE_OUTPUT }) return Strings.action_run
    if (!lines.asSequence().any { normalExit.containsMatchIn(it) }) return Strings.action_run
    return null
}

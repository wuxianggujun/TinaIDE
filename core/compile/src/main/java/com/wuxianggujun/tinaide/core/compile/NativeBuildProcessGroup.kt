package com.wuxianggujun.tinaide.core.compile

import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import java.io.File
import timber.log.Timber

/** Owns a separate POSIX session so cancelling a build also stops its compiler/linker children. */
internal class NativeBuildProcessGroup(command: List<String>, stateDir: File) {
    private val pidFile = File(stateDir, "process-group.pid")

    val command: List<String> = listOf(
        "/system/bin/sh", "-c",
        // Android 9 has no setsid -w. With job control off, the background child is
        // not a group leader, so setsid can exec directly and wait preserves its status.
        // Preserve stdin before the shell redirects asynchronous commands to /dev/null.
        "set +m; exec 3<&0; " +
            "trap 'child=\${child:-\$!}; if [ -n \"\$child\" ]; then " +
            "/system/bin/toybox kill -9 -- \"-\$child\" \"\$child\" 2>/dev/null; fi; exit 143' HUP INT TERM; " +
            "/system/bin/toybox setsid \"\$@\" <&3 3<&- & child=\$!; exec 3<&-; " +
            "wait \"\$child\"; status=\$?; " +
            "trap - HUP INT TERM; exit \"\$status\"",
        "tina-build-session", "/system/bin/sh", "-c",
        // Arguments remain separate argv entries, including paths with shell metacharacters.
        "printf '%s' \"\$\$\" > \"\$1\" || exit 1; shift; exec \"\$@\"",
        "tina-build-group", pidFile.absolutePath,
    ) + command

    fun terminate() {
        val groupId = try {
            pidFile.takeIf { it.isFile }?.readText(Charsets.UTF_8)?.trim()?.toIntOrNull()
        } catch (error: Exception) {
            Timber.tag("NativeBuildProcessGroup").w(error, "Cannot read build process group")
            null
        } ?: return
        if (groupId <= 1 || groupId == android.os.Process.myPid()) return
        try {
            Os.kill(-groupId, OsConstants.SIGKILL)
        } catch (error: ErrnoException) {
            if (error.errno != OsConstants.ESRCH) {
                Timber.tag("NativeBuildProcessGroup").w(error, "Cannot terminate build process group %d", groupId)
            }
        }
    }
}

package com.wuxianggujun.tinaide.core.compile.cmake

import com.wuxianggujun.tinaide.core.packages.VcpkgRuntime
import java.io.File
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** vcpkg versioning needs Git objects even when the catalog was obtained as a source archive. */
internal object VcpkgGitBootstrap {
    private val mutex = Mutex()
    suspend fun prepare(runtime: VcpkgRuntime, baseline: String?, execute: suspend (List<String>) -> Unit) = mutex.withLock {
        // Ordinary manifests use the extracted ports tree directly, including on a cold start.
        if (baseline == null) return@withLock
        require(baseline.matches(Regex("[0-9a-f]{40}")))
        val revision = runtime.root.name
        require(revision.matches(Regex("[0-9a-f]{40}")))
        val git = File(runtime.environment.getValue("PATH"), "git").absolutePath
        suspend fun run(vararg arguments: String) = execute(listOf("/system/bin/sh", git, "-C", runtime.root.absolutePath) + arguments)
        val ready = File(runtime.root, ".git/tina-ready")
        if (!ready.isFile) {
            run("init", "--initial-branch=master")
            run("config", "remote.origin.url", "https://github.com/microsoft/vcpkg.git")
            run("config", "remote.origin.promisor", "true")
            run("config", "remote.origin.partialclonefilter", "blob:none")
            run("fetch", "--filter=blob:none", "--depth=1", "origin", revision)
            // Files already come from the verified source snapshot; populate only Git's HEAD/index.
            run("reset", "--mixed", "FETCH_HEAD")
            ready.writeText(revision, Charsets.UTF_8)
        }
        val marker = File(runtime.root, ".git/tina-baseline-$baseline")
        if (baseline != revision && !marker.isFile) {
            run("fetch", "--filter=blob:none", "--depth=1", "origin", baseline)
            marker.writeText(baseline, Charsets.UTF_8)
        }
    }
}

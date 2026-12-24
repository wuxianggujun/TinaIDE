package com.wuxianggujun.tinaide.core.packages

import com.wuxianggujun.tinaide.core.network.registry.GitHubRegistryProxySettings
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

/** Native tools inherit a per-install mirror selection, without modifying the user's Git config. */
internal object VcpkgToolScripts {
    const val MIRROR_ENV = "TINA_GITHUB_MIRROR"
    const val CMAKE_LAUNCHER_FILE = "libtina_vcpkg_cmake_launcher.so"
    const val RUNTIME_DIR_ENV = "TINA_VCPKG_RUNTIME_DIR"
    const val NATIVE_LIB_DIR_ENV = "TINA_VCPKG_NATIVE_LIB_DIR"
    private const val DOWNLOAD_SCRIPT = "download-mirror.sh"
    private const val WRAPPER_SCRIPTS_DIR = "wrappers.d"
    private val TOOLCHAIN_LAUNCHER_TOOLS = listOf("cmake", "ninja")

    fun write(directory: File, runtime: File, tools: List<String>, cmakeLauncher: File? = null) {
        val wrappers = File(directory, "wrappers")
        check(wrappers.isDirectory || wrappers.mkdirs())
        writeExecutable(File(wrappers, DOWNLOAD_SCRIPT), downloadScript(runtime))
        val launcher = cmakeLauncher?.takeIf { it.isFile }
        if (launcher == null) {
            tools.forEach { name -> writeExecutable(File(wrappers, name), wrapper(runtime, name)) }
            updateToolLaunchers(wrappers, listOf("cmake", "ninja"), null)
            return
        }
        // vcpkg also runs its runtime helpers from its own process (zip/unzip for binary
        // caching, git for port fetches, ...), where a preload stripped by the process-group
        // wrapper cannot make app-private scripts executable. Those wrappers therefore go
        // through the packaged launcher as well; it restores tina-exec and hands the script
        // to /system/bin/sh. The scripts stay outside the launcher symlinks.
        val scripts = File(directory, WRAPPER_SCRIPTS_DIR)
        check(scripts.isDirectory || scripts.mkdirs())
        tools.forEach { name -> writeExecutable(File(scripts, name), wrapper(runtime, name)) }
        updateToolLaunchers(wrappers, TOOLCHAIN_LAUNCHER_TOOLS + tools, launcher)
    }

    fun environment(runtime: File, settings: GitHubRegistryProxySettings): Map<String, String> {
        val mirror = settings.customMirrorPrefix ?: return emptyMap()
        val command = "/system/bin/sh ${shellQuote(File(runtime, "wrappers/$DOWNLOAD_SCRIPT").absolutePath)} {url} {dst}"
        // vcpkg uses backticks to escape provider separators, independently of shell quoting.
        val escaped = command.replace("`", "``").replace(",", "`,").replace(";", "`;")
        return mapOf(MIRROR_ENV to mirror, "X_VCPKG_ASSET_SOURCES" to "x-script,$escaped")
    }

    internal fun wrapper(runtime: File, name: String): String = buildString {
        appendLine("#!/system/bin/sh")
        appendLine("export LD_LIBRARY_PATH=${shellQuote(File(runtime, "lib").absolutePath + ":/system/lib64")}")
        appendLine("export GIT_EXEC_PATH=${shellQuote(File(runtime, "libexec/git-core").absolutePath)}")
        val ca = shellQuote(File(runtime, "etc/tls/cert.pem").absolutePath)
        appendLine("export GIT_SSL_CAINFO=$ca")
        appendLine("export CURL_CA_BUNDLE=$ca")
        appendLine("export SSL_CERT_FILE=$ca")
        val executable = "/system/bin/linker64 ${shellQuote(File(runtime, "bin/$name").absolutePath)}"
        if (name == "git") {
            // Termux helper packages may carry a build-time /data/data/com.termux system config path.
            // It is not readable from TinaIDE, and vcpkg does not rely on that device-wide config.
            appendLine("export GIT_CONFIG_NOSYSTEM=1")
            // Locate the subcommand without changing the original argument list.
            appendLine("git_command=")
            appendLine("git_skip_value=0")
            appendLine("for git_argument do")
            appendLine("  if [ \"\$git_skip_value\" -eq 1 ]; then git_skip_value=0; continue; fi")
            appendLine("  case \"\$git_argument\" in")
            appendLine("    -C|-c|--git-dir|--work-tree|--namespace|--super-prefix|--config-env) git_skip_value=1 ;;")
            appendLine("    -*) ;;")
            appendLine("    *) git_command=\"\$git_argument\"; break ;;")
            appendLine("  esac")
            appendLine("done")
            appendLine("case \"\$git_command\" in")
            appendLine("  fetch|clone|ls-remote)")
            appendLine("    if [ -n \"\${$MIRROR_ENV:-}\" ]; then")
            appendLine("      $executable -c \"url.\${$MIRROR_ENV}https://github.com/.insteadOf=https://github.com/\" \"\$@\" && exit 0")
            appendLine("    fi ;;")
            appendLine("esac")
        }
        appendLine("exec $executable \"\$@\"")
    }

    internal fun downloadScript(runtime: File): String = """
        |#!/system/bin/sh
        |[ -n "${'$'}{$MIRROR_ENV:-}" ] || exit 1
        |case "${'$'}1" in
        |  https://github.com/*|https://api.github.com/*|https://raw.githubusercontent.com/*|https://codeload.github.com/*|https://objects.githubusercontent.com/*|https://release-assets.githubusercontent.com/*) ;;
        |  *) exit 1 ;;
        |esac
        |exec ${shellQuote(File(runtime, "wrappers/curl").absolutePath)} \
        |  --fail --location --no-progress-meter --proto '=https' --proto-redir '=https' \
        |  --connect-timeout 15 --max-time 300 --output "${'$'}2" -- "${'$'}{$MIRROR_ENV}${'$'}1"
        |
    """.trimMargin()

    private fun writeExecutable(file: File, contents: String) {
        if (file.isFile && file.readText(Charsets.UTF_8) == contents) return
        val next = File.createTempFile(".wrapper-", ".tmp", file.parentFile)
        try {
            next.writeText(contents, Charsets.UTF_8)
            check(next.setExecutable(true, true))
            VcpkgCatalogStore.atomicReplace(next, file)
        } finally {
            next.delete()
        }
    }

    private fun updateToolLaunchers(wrappers: File, names: List<String>, launcher: File?) {
        val target = launcher?.toPath()?.toAbsolutePath()?.normalize()
        names.forEach { name ->
            val link = File(wrappers, name).toPath()
            if (target != null) {
                val currentTarget = if (Files.isSymbolicLink(link)) {
                    runCatching { Files.readSymbolicLink(link) }.getOrNull()
                } else null
                if (currentTarget == target) return@forEach
                if (Files.exists(link, LinkOption.NOFOLLOW_LINKS)) Files.delete(link)
                Files.createSymbolicLink(link, target)
            } else if (Files.isSymbolicLink(link)) {
                Files.deleteIfExists(link)
            }
        }
    }

    private fun shellQuote(value: String) = "'" + value.replace("'", "'\\''") + "'"
}

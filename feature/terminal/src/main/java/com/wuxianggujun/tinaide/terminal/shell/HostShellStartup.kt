package com.wuxianggujun.tinaide.terminal.shell

import java.io.File

/** Only constant bootstrap code goes on disk. Each interactive shell receives its own command. */
internal fun ShellResolution.withHostStartup(cache: File, command: String): ShellResolution {
    require(backend == TerminalBackend.HOST)
    val dir = File(cache, "terminal-init")
    check(dir.mkdirs() || dir.isDirectory)
    val run = "eval \"unset TINA_TERMINAL_STARTUP; \$TINA_TERMINAL_STARTUP\"\n"
    val environment = env + "TINA_TERMINAL_STARTUP=$command"
    return when (resolvedShellName) {
        "bash" -> {
            // Login bash ignores --rcfile. Read its normal profile chain before the user command.
            val script = installRc(dir, "bashrc", """
                if [ -r /etc/profile ]; then . /etc/profile; fi
                if [ -r ~/.bash_profile ]; then . ~/.bash_profile
                elif [ -r ~/.bash_login ]; then . ~/.bash_login
                elif [ -r ~/.profile ]; then . ~/.profile; fi
            """.trimIndent() + "\n" + run)
            copy(argv = arrayOf(shellPath, "--rcfile", script.path, "-i"), env = environment)
        }
        "zsh" -> {
            // Keep the login shell, including its original HOME-based startup files.
            for (file in listOf(".zshenv", ".zprofile", ".zshrc", ".zlogin")) {
                val source = "if [[ -r \"\$HOME/$file\" ]]; then source \"\$HOME/$file\"; fi\n"
                installRc(dir, file, if (file == ".zlogin") "export ZDOTDIR=\"\$HOME\"\n" + source + run else source)
            }
            copy(env = (environment.filterNot { it.startsWith("ZDOTDIR=") } + "ZDOTDIR=$dir").toTypedArray())
        }
        else -> {
            // Android /system/bin/sh (mksh) reads ENV only for interactive shells.
            val script = installRc(dir, "shrc", "unset ENV\n" + run)
            copy(env = environment + "ENV=$script")
        }
    }
}

private fun installRc(dir: File, name: String, contents: String): File {
    val target = File(dir, name)
    if (target.isFile && target.readText() == contents) return target
    val temporary = File.createTempFile("init", null, dir)
    try {
        temporary.writeText(contents)
        check(temporary.renameTo(target))
    } finally {
        temporary.delete()
    }
    return target
}

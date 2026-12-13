package com.wuxianggujun.tinaide.plugin.lsp

/** Shared by toolchain verification, package installers and language server processes. */
internal object LspGuestEnvironment {
    val variables: Map<String, String> = mapOf(
        "HOME" to "/root",
        "PATH" to "/root/.local/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
    )
}

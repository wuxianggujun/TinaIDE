package com.wuxianggujun.tinaide.core.proot

import com.google.common.truth.Truth.assertThat
import com.wuxianggujun.tinaide.core.compile.CompilerType
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ToolchainPathResolverTest {
    @get:Rule val temporaryFolder = TemporaryFolder()

    @Test
    fun existingResolversDetectToolsInstalledAndReplacedInTheSameRootfs() {
        val root = temporaryFolder.newFolder()
        val compiler = ToolchainPathResolver { root.absolutePath }
        val languageServer = ToolchainPathResolver { root.absolutePath }
        assertThat(compiler.getCCompiler(CompilerType.CLANG)).isEqualTo("/usr/bin/clang")
        assertThat(languageServer.getClangd()).isEqualTo("/usr/bin/clangd")

        val clang18 = createTool(root, "clang-18")
        val clangd18 = createTool(root, "clangd-18")
        assertThat(compiler.getCCompiler(CompilerType.CLANG)).isEqualTo("/usr/bin/clang-18")
        assertThat(languageServer.getClangd()).isEqualTo("/usr/bin/clangd-18")

        createTool(root, "clang-20")
        createTool(root, "clang++-20")
        createTool(root, "clangd-20")
        assertThat(clang18.delete()).isTrue()
        assertThat(clangd18.delete()).isTrue()
        assertThat(compiler.getCCompiler(CompilerType.CLANG)).isEqualTo("/usr/bin/clang-20")
        assertThat(compiler.getCppCompiler(CompilerType.CLANG)).isEqualTo("/usr/bin/clang++-20")
        assertThat(languageServer.getClangd()).isEqualTo("/usr/bin/clangd-20")
    }

    @Test
    fun resolverFollowsTheActiveRootfsInBothDirections() {
        val first = temporaryFolder.newFolder()
        val second = temporaryFolder.newFolder()
        createTool(first, "lldb-18")
        createTool(second, "lldb-20")
        var active = first
        val resolver = ToolchainPathResolver { active.absolutePath }
        assertThat(resolver.getLldb()).isEqualTo("/usr/bin/lldb-18")
        active = second
        assertThat(resolver.getLldb()).isEqualTo("/usr/bin/lldb-20")
        active = first
        assertThat(resolver.getLldb()).isEqualTo("/usr/bin/lldb-18")
    }

    private fun createTool(root: File, name: String): File = File(root, "usr/bin/$name").apply {
        parentFile?.mkdirs()
        writeText("fixture")
    }
}

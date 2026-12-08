package com.wuxianggujun.tinaide.core.git

import android.content.Context
import com.google.common.truth.Truth.assertThat
import io.mockk.every
import io.mockk.mockk
import java.io.File
import kotlinx.coroutines.runBlocking
import org.eclipse.jgit.api.Git
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GitServiceStatusTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private fun service(): GitService {
        val context = mockk<Context>()
        every { context.applicationContext } returns context
        return GitService(context)
    }

    @Test
    fun `missing repository is a successful non repository status`() = runBlocking {
        val project = temporaryFolder.newFolder("plain-project")

        assertThat(service().getStatus(project.absolutePath))
            .isEqualTo(GitResult.Success(GitStatus.NOT_A_REPOSITORY))
    }

    @Test
    fun `corrupt index must return an error instead of a non repository status`() = runBlocking {
        val project = temporaryFolder.newFolder("corrupt-index")
        Git.init().setDirectory(project).call().use { git ->
            git.repository.indexFile.writeText("corrupt index\n")
        }

        val result = service().getStatus(project.absolutePath)

        assertThat(result).isInstanceOf(GitResult.Error::class.java)
        assertThat((result as GitResult.Error).message).isNotEmpty()
    }

    @Test
    fun `separated git directory supports status and staging in project work tree`() = runBlocking {
        val metadataOwner = temporaryFolder.newFolder("metadata-owner")
        Git.init().setDirectory(metadataOwner).call().close()
        val project = temporaryFolder.newFolder("project")
        val gitDirectory = File(metadataOwner, ".git").canonicalPath.replace('\\', '/')
        File(project, ".git").writeText("gitdir: $gitDirectory\n")
        File(project, "hello.py").writeText("print('hello')\n")
        val gitService = service()

        val initialStatus = gitService.getStatus(project.absolutePath) as GitResult.Success
        assertThat(initialStatus.data.isRepository).isTrue()
        assertThat(initialStatus.data.untracked).containsExactly("hello.py")
        assertThat(gitService.stageFile(project.absolutePath, "hello.py")).isEqualTo(GitResult.Success(Unit))
        val stagedStatus = gitService.getStatus(project.absolutePath) as GitResult.Success
        assertThat(stagedStatus.data.staged).containsExactly(GitFileStatus("hello.py", FileStatus.ADDED))
        assertThat(File(metadataOwner, "hello.py").exists()).isFalse()
    }
}

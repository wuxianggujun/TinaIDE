package com.wuxianggujun.tinaide.core.git

import com.google.common.truth.Truth.assertThat
import java.io.File
import org.eclipse.jgit.api.Git
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GitRepositoryOpenerTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun `opens a normal repository with populated git metadata and project work tree`() {
        val workTree = temporaryFolder.newFolder("project")
        Git.init().setDirectory(workTree).call().use { git ->
            workTree.resolve("README.md").writeText("tracked project file")
            git.add().addFilepattern("README.md").call()
            git.commit().setMessage("initial").setAuthor("Tina", "tina@example.com").call()
        }

        GitRepositoryOpener.open(workTree.absolutePath).use { repository ->
            assertThat(repository).isNotNull()
            assertThat(repository!!.directory.canonicalFile).isEqualTo(File(workTree, ".git").canonicalFile)
            assertThat(repository.workTree.canonicalFile).isEqualTo(workTree.canonicalFile)
            assertThat(repository.resolve("HEAD:README.md")).isNotNull()
        }
    }

    @Test
    fun `does not treat an empty git directory as a repository`() {
        val workTree = temporaryFolder.newFolder("empty-project")
        File(workTree, ".git").mkdir()

        assertThat(GitRepositoryOpener.open(workTree.absolutePath)).isNull()
    }

    @Test
    fun `opens a project whose git entry is a gitdir file`() {
        val repositoryWorkTree = temporaryFolder.newFolder("repository")
        Git.init().setDirectory(repositoryWorkTree).call().use { git ->
            repositoryWorkTree.resolve("README.md").writeText("shared repository metadata")
            git.add().addFilepattern("README.md").call()
            git.commit().setMessage("initial").setAuthor("Tina", "tina@example.com").call()
        }
        val linkedWorkTree = temporaryFolder.newFolder("linked-project")
        val gitDirectory = File(repositoryWorkTree, ".git").canonicalPath.replace('\\', '/')
        File(linkedWorkTree, ".git").writeText("gitdir: $gitDirectory\n")

        GitRepositoryOpener.open(linkedWorkTree.absolutePath).use { repository ->
            assertThat(repository).isNotNull()
            assertThat(repository!!.workTree.canonicalFile).isEqualTo(linkedWorkTree.canonicalFile)
            assertThat(repository.resolve("HEAD:README.md")).isNotNull()
        }
    }

    @Test
    fun `does not discover a parent repository when project root has no git entry`() {
        val parent = temporaryFolder.newFolder("parent")
        Git.init().setDirectory(parent).call().close()
        val nestedProject = File(parent, "nested").apply { mkdirs() }

        assertThat(GitRepositoryOpener.open(nestedProject.absolutePath)).isNull()
    }

    @Test
    fun `invalid nested metadata must not open the parent repository`() {
        val parent = temporaryFolder.newFolder("parent-repository")
        Git.init().setDirectory(parent).call().close()
        val nestedProject = File(parent, "nested").apply { mkdirs() }
        File(nestedProject, ".git").mkdir()

        assertThat(GitRepositoryOpener.open(nestedProject.absolutePath)).isNull()
    }

    @Test
    fun `copied repository should read stage and commit in selected project despite stale core worktree`() {
        val source = temporaryFolder.newFolder("source")
        Git.init().setDirectory(source).call().use { git ->
            File(source, "README.md").writeText("original\n")
            git.add().addFilepattern("README.md").call()
            git.commit().setMessage("initial").setAuthor("Tina", "tina@example.com").call()
            git.repository.config.apply {
                setString("core", null, "worktree", source.absolutePath)
                save()
            }
        }
        val project = File(temporaryFolder.root, "copied project")
        check(source.copyRecursively(project))
        File(project, "README.md").writeText("edited in copy\n")
        File(project, "new.txt").writeText("new in copy\n")

        Git(requireNotNull(GitRepositoryOpener.open(project.absolutePath))).use { git ->
            assertThat(git.repository.workTree.canonicalFile).isEqualTo(project.canonicalFile)
            assertThat(git.status().call().modified).containsExactly("README.md")
            assertThat(git.status().call().untracked).containsExactly("new.txt")
            git.add().addFilepattern(".").call()
            assertThat(git.status().call().added).containsExactly("new.txt")
            git.commit().setMessage("commit copy").setAuthor("Tina", "tina@example.com").call()
            val blob = requireNotNull(git.repository.resolve("HEAD:README.md"))
            assertThat(git.repository.open(blob).bytes.toString(Charsets.UTF_8)).isEqualTo("edited in copy\n")
        }
        Git.open(source).use { git ->
            assertThat(git.log().call().first().shortMessage).isEqualTo("initial")
            assertThat(git.status().call().isClean).isTrue()
        }
    }
}

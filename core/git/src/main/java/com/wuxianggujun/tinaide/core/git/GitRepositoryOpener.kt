package com.wuxianggujun.tinaide.core.git

import java.io.File
import org.eclipse.jgit.errors.RepositoryNotFoundException
import org.eclipse.jgit.lib.Repository
import org.eclipse.jgit.storage.file.FileRepositoryBuilder

/** Opens a repository whose work tree is the supplied project root. */
internal object GitRepositoryOpener {
    fun open(projectPath: String): Repository? {
        val workTree = File(projectPath).canonicalFile
        if (!workTree.isDirectory || !File(workTree, ".git").exists()) return null

        return try {
            FileRepositoryBuilder()
                .setWorkTree(workTree)
                .setMustExist(true)
                .build()
        } catch (_: RepositoryNotFoundException) {
            null
        }
    }
}

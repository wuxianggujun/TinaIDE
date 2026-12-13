package com.wuxianggujun.tinaide.ai.di

import android.content.Context
import com.wuxianggujun.tinaide.ai.data.files.FileFolders
import com.wuxianggujun.tinaide.ai.data.files.FilesManager
import com.wuxianggujun.tinaide.ai.data.files.SkillManager
import com.wuxianggujun.tinaide.ai.data.repository.ConversationRepository
import com.wuxianggujun.tinaide.ai.data.repository.FavoriteRepository
import com.wuxianggujun.tinaide.ai.data.repository.FilesRepository
import com.wuxianggujun.tinaide.ai.data.repository.GenMediaRepository
import com.wuxianggujun.tinaide.ai.data.repository.MemoryRepository
import com.wuxianggujun.tinaide.ai.data.repository.WorkspaceRepository
import me.rerere.workspace.ProotShellRunner
import me.rerere.workspace.RootfsInstaller
import me.rerere.workspace.WorkspaceBindMount
import me.rerere.workspace.WorkspaceManager
import org.koin.dsl.module
import java.io.File

val repositoryModule = module {
    single {
        ConversationRepository(get(), get(), get(), get(), get(), get())
    }

    single {
        MemoryRepository(get())
    }

    single {
        GenMediaRepository(get())
    }

    single {
        FilesRepository(get())
    }

    single {
        FavoriteRepository(get())
    }

    single {
        val context: Context = get()
        WorkspaceManager(
            baseDir = File(context.filesDir, "workspaces"),
            shellRunner = ProotShellRunner(
                nativeLibraryDir = File(context.applicationInfo.nativeLibraryDir),
                extraBindMounts = listOf(
                    WorkspaceBindMount(
                        source = File(context.filesDir, FileFolders.SKILLS).apply { mkdirs() },
                        target = "/skills",
                    ),
                    WorkspaceBindMount(
                        source = File(context.filesDir, FileFolders.TOOL_OUTPUTS).apply { mkdirs() },
                        target = "/tool_outputs",
                    ),
                    WorkspaceBindMount(
                        source = File(context.filesDir, FileFolders.UPLOAD).apply { mkdirs() },
                        target = "/upload",
                    ),
                ),
            )
        )
    }

    single {
        RootfsInstaller(get())
    }

    single {
        WorkspaceRepository(get(), get(), get(), get())
    }

    single {
        FilesManager(get(), get(), get())
    }

    single {
        SkillManager(get(), get())
    }
}

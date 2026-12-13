package com.wuxianggujun.tinaide.ai.di

import com.wuxianggujun.tinaide.ai.ui.pages.assistant.AssistantVM
import com.wuxianggujun.tinaide.ai.ui.pages.assistant.detail.AssistantDetailVM
import com.wuxianggujun.tinaide.ai.ui.pages.backup.BackupVM
import com.wuxianggujun.tinaide.ai.ui.pages.chat.ChatDrawerVM
import com.wuxianggujun.tinaide.ai.ui.pages.chat.ChatVM
import com.wuxianggujun.tinaide.ai.ui.pages.debug.DebugVM
import com.wuxianggujun.tinaide.ai.ui.pages.favorite.FavoriteVM
import com.wuxianggujun.tinaide.ai.ui.pages.search.SearchVM
import com.wuxianggujun.tinaide.ai.ui.pages.history.HistoryVM
import com.wuxianggujun.tinaide.ai.ui.pages.stats.StatsVM
import com.wuxianggujun.tinaide.ai.ui.pages.imggen.ImgGenVM
import com.wuxianggujun.tinaide.ai.ui.pages.extensions.PromptVM
import com.wuxianggujun.tinaide.ai.ui.pages.extensions.QuickMessagesVM
import com.wuxianggujun.tinaide.ai.ui.pages.extensions.skills.SkillDetailVM
import com.wuxianggujun.tinaide.ai.ui.pages.extensions.skills.SkillsVM
import com.wuxianggujun.tinaide.ai.ui.pages.extensions.workspace.WorkspaceDetailVM
import com.wuxianggujun.tinaide.ai.ui.pages.extensions.workspace.WorkspaceVM
import com.wuxianggujun.tinaide.ai.ui.pages.setting.SettingVM
import com.wuxianggujun.tinaide.ai.ui.pages.share.handler.ShareHandlerVM
import com.wuxianggujun.tinaide.ai.ui.pages.translator.TranslatorVM
import org.koin.core.module.dsl.viewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

val viewModelModule = module {
    viewModel<ChatVM> { params ->
        ChatVM(
            id = params.get(),
            context = get(),
            settingsStore = get(),
            conversationRepo = get(),
            chatService = get(),
            filesManager = get(),
            favoriteRepository = get(),
        )
    }
    viewModelOf(::ChatDrawerVM)
    viewModelOf(::SettingVM)
    viewModelOf(::DebugVM)
    viewModelOf(::HistoryVM)
    viewModelOf(::AssistantVM)
    viewModel<AssistantDetailVM> {
        AssistantDetailVM(
            id = it.get(),
            settingsStore = get(),
            memoryRepository = get(),
            filesManager = get(),
            skillManager = get(),
            workspaceRepository = get(),
        )
    }
    viewModelOf(::TranslatorVM)
    viewModel<ShareHandlerVM> {
        ShareHandlerVM(
            text = it.get(),
            settingsStore = get(),
        )
    }
    viewModelOf(::BackupVM)
    viewModelOf(::ImgGenVM)
    viewModelOf(::PromptVM)
    viewModelOf(::QuickMessagesVM)
    viewModelOf(::SkillsVM)
    viewModelOf(::SkillDetailVM)
    viewModelOf(::WorkspaceVM)
    viewModel<WorkspaceDetailVM> {
        WorkspaceDetailVM(
            id = it.get(),
            repository = get(),
        )
    }
    viewModelOf(::FavoriteVM)
    viewModelOf(::SearchVM)
    viewModelOf(::StatsVM)
}

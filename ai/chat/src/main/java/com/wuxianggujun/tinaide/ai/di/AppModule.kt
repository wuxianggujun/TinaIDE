package com.wuxianggujun.tinaide.ai.di

import kotlinx.serialization.json.Json
import me.rerere.highlight.Highlighter
import com.wuxianggujun.tinaide.ai.AppScope
import com.wuxianggujun.tinaide.ai.data.ai.tools.LocalTools
import com.wuxianggujun.tinaide.ai.data.event.AppEventBus
import com.wuxianggujun.tinaide.ai.service.ChatService
import com.wuxianggujun.tinaide.ai.utils.EmojiData
import com.wuxianggujun.tinaide.ai.utils.EmojiUtils
import com.wuxianggujun.tinaide.ai.utils.JsonInstant
import com.wuxianggujun.tinaide.ai.utils.SoundEffectPlayer
import me.rerere.tts.provider.TTSManager
import org.koin.dsl.module

val appModule = module {
    single<Json> { JsonInstant }

    single {
        Highlighter(get())
    }

    single {
        AppEventBus()
    }

    single {
        LocalTools(get(), get())
    }

    single {
        AppScope()
    }

    single<EmojiData> {
        EmojiUtils.loadEmoji(get())
    }

    single {
        TTSManager(get())
    }

    single {
        SoundEffectPlayer(get())
    }

    single {
        ChatService(
            context = get(),
            appScope = get(),
            settingsStore = get(),
            conversationRepo = get(),
            memoryRepository = get(),
            generationHandler = get(),
            templateTransformer = get(),
            providerManager = get(),
            localTools = get(),
            mcpManager = get(),
            filesManager = get(),
            skillManager = get(),
            workspaceRepository = get()
        )
    }
}

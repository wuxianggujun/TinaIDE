package com.wuxianggujun.tinaide.ai.data.datastore

import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.ProviderSetting

fun Model.isProviderAvailable(providers: List<ProviderSetting>): Boolean =
    findProvider(providers)?.isAvailableForChat() == true

internal fun Settings.needsChatProviderConfiguration(selectedModel: Model?): Boolean =
    (selectedModel != null && !selectedModel.isProviderAvailable(providers)) || providers.none { provider ->
        provider.enabled && provider.models.any { model ->
            model.type == ModelType.CHAT && model.isProviderAvailable(providers)
        }
    }

fun ProviderSetting.isAvailableForChat(): Boolean {
    if (!enabled) return false

    return when (this) {
        is ProviderSetting.OpenAI -> apiKey.isNotBlank()
        is ProviderSetting.Claude -> apiKey.isNotBlank()
        is ProviderSetting.Google -> {
            if (vertexAI && useServiceAccount) {
                projectId.isNotBlank() &&
                    serviceAccountEmail.isNotBlank() &&
                    privateKey.isNotBlank()
            } else {
                apiKey.isNotBlank()
            }
        }
    }
}

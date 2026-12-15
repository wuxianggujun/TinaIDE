package com.wuxianggujun.tinaide.ai.data.datastore

import me.rerere.ai.provider.BalanceOption
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.provider.ProviderSetting
import kotlin.uuid.Uuid

// Match the historical built-in IDs, never a user-created provider's name or URL alone.
internal val RETIRED_RIKKAHUB_PROVIDER_ID = Uuid.parse("a8d2d463-e8c0-41f2-b89e-f5eb8e716cce")
internal val RETIRED_AUTO_MODEL_ID = Uuid.parse("b7055fb4-39f9-4042-a88a-0d80ed76cf08")
private val retiredAutoModel = Model(
    id = RETIRED_AUTO_MODEL_ID,
    modelId = "auto",
    displayName = "Auto",
    abilities = listOf(ModelAbility.TOOL, ModelAbility.REASONING),
)

private fun ProviderSetting.isUnusedRetiredDefault(): Boolean =
    this is ProviderSetting.OpenAI &&
        id == RETIRED_RIKKAHUB_PROVIDER_ID &&
        name == "RikkaHub" &&
        baseUrl == "https://api.rikka-ai.com/v1" &&
        apiKey.isBlank() &&
        chatCompletionsPath == "/chat/completions" &&
        !useResponseApi && includeHistoryReasoning &&
        balanceOption == BalanceOption() &&
        (models.isEmpty() || models == listOf(retiredAutoModel))

/** Applies to saved settings and imported backups; configured channels remain user-owned. */
internal fun Settings.withoutRetiredDefaultProvider(): Settings {
    val retainedProviders = providers.mapNotNull { provider ->
        when {
            provider.isUnusedRetiredDefault() -> null
            provider.id == RETIRED_RIKKAHUB_PROVIDER_ID -> provider.copyProvider(builtIn = false)
            else -> provider
        }
    }
    if (retainedProviders.any { provider -> provider.models.any { it.id == RETIRED_AUTO_MODEL_ID } }) {
        return copy(providers = retainedProviders)
    }

    fun Uuid.withoutRetiredModel() = if (this == RETIRED_AUTO_MODEL_ID) UNSELECTED_MODEL_ID else this
    fun Uuid?.withoutRetiredOptionalModel() = takeUnless { it == RETIRED_AUTO_MODEL_ID }

    return copy(
        providers = retainedProviders,
        chatModelId = chatModelId.withoutRetiredModel(),
        fastModelId = fastModelId.withoutRetiredModel(),
        titleModelId = titleModelId.withoutRetiredOptionalModel(),
        translateModeId = translateModeId.withoutRetiredModel(),
        compressModelId = compressModelId.withoutRetiredModel(),
        suggestionModelId = suggestionModelId.withoutRetiredOptionalModel(),
        imageGenerationModelId = imageGenerationModelId.withoutRetiredModel(),
        ocrModelId = ocrModelId.withoutRetiredModel(),
        favoriteModels = favoriteModels.filterNot { it == RETIRED_AUTO_MODEL_ID },
        assistants = assistants.map { assistant ->
            if (assistant.chatModelId == RETIRED_AUTO_MODEL_ID) assistant.copy(chatModelId = null) else assistant
        },
    )
}

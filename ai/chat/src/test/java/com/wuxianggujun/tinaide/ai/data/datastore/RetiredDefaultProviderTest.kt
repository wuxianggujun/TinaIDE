package com.wuxianggujun.tinaide.ai.data.datastore

import kotlinx.serialization.encodeToString
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.ProviderSetting
import com.wuxianggujun.tinaide.ai.data.model.Assistant
import com.wuxianggujun.tinaide.ai.data.model.Avatar
import com.wuxianggujun.tinaide.ai.data.datastore.DisplaySetting
import kotlinx.serialization.decodeFromString
import com.wuxianggujun.tinaide.ai.utils.JsonInstant
import org.junit.Assert.*
import org.junit.Test
import kotlin.uuid.Uuid

class RetiredDefaultProviderTest {
    @Test
    fun legacyAvatarSerialNamesAndRemovedDisplayFlagRemainReadable() {
        for (avatar in listOf(Avatar.Dummy, Avatar.Emoji("🌱"), Avatar.Image("content://avatar"))) {
            val encoded = JsonInstant.encodeToString<Avatar>(avatar)
            assertEquals(avatar, JsonInstant.decodeFromString<Avatar>(encoded))
        }

        val legacyDisplay = JsonInstant.decodeFromString<DisplaySetting>(
            """{"useAppIconStyleLoadingIndicator":true}"""
        )
        assertEquals(DisplaySetting(), legacyDisplay)
    }

    private fun legacyProvider() = ProviderSetting.OpenAI(
        id = RETIRED_RIKKAHUB_PROVIDER_ID,
        name = "RikkaHub",
        baseUrl = "https://api.rikka-ai.com/v1",
        builtIn = true,
        models = listOf(Model(
            id = RETIRED_AUTO_MODEL_ID,
            modelId = "auto",
            displayName = "Auto",
            abilities = listOf(ModelAbility.TOOL, ModelAbility.REASONING),
        )),
    )

    @Test
    fun freshSettingsHaveNoRikkaHubProviderOrAutoSelection() {
        val settings = Settings()
        assertFalse(settings.providers.any { it.id == RETIRED_RIKKAHUB_PROVIDER_ID })
        assertNull(settings.findModelById(settings.chatModelId))
        assertEquals(UNSELECTED_MODEL_ID, settings.chatModelId)
        assertTrue(settings.needsChatProviderConfiguration(null))
    }

    @Test
    fun upgradeRemovesUnusedDefaultAndClearsAllRetiredSelections() {
        val original = Settings(
            providers = listOf(legacyProvider()),
            assistants = listOf(Assistant(chatModelId = RETIRED_AUTO_MODEL_ID)),
            chatModelId = RETIRED_AUTO_MODEL_ID,
            fastModelId = RETIRED_AUTO_MODEL_ID,
            titleModelId = RETIRED_AUTO_MODEL_ID,
            translateModeId = RETIRED_AUTO_MODEL_ID,
            compressModelId = RETIRED_AUTO_MODEL_ID,
            suggestionModelId = RETIRED_AUTO_MODEL_ID,
            imageGenerationModelId = RETIRED_AUTO_MODEL_ID,
            ocrModelId = RETIRED_AUTO_MODEL_ID,
            favoriteModels = listOf(RETIRED_AUTO_MODEL_ID),
        )
        // The persisted format excludes transient builtIn metadata.
        val restored = JsonInstant.decodeFromString<Settings>(JsonInstant.encodeToString(original))
        val result = restored.withoutRetiredDefaultProvider()
        assertTrue(result.providers.isEmpty())
        assertEquals(listOf(UNSELECTED_MODEL_ID, UNSELECTED_MODEL_ID, UNSELECTED_MODEL_ID,
            UNSELECTED_MODEL_ID, UNSELECTED_MODEL_ID, UNSELECTED_MODEL_ID),
            listOf(result.chatModelId, result.fastModelId, result.translateModeId,
                result.compressModelId, result.imageGenerationModelId, result.ocrModelId))
        assertNull(result.titleModelId)
        assertNull(result.suggestionModelId)
        assertNull(result.assistants.single().chatModelId)
        assertTrue(result.favoriteModels.isEmpty())
        assertEquals(result, result.withoutRetiredDefaultProvider())
    }

    @Test
    fun configuredLegacyChannelAndItsModelReferencesArePreserved() {
        val provider = legacyProvider().copy(apiKey = "test-credential")
        val settings = Settings(providers = listOf(provider), chatModelId = RETIRED_AUTO_MODEL_ID)
        val result = settings.withoutRetiredDefaultProvider()
        assertEquals(provider.copy(builtIn = false), result.providers.single())
        assertEquals(RETIRED_AUTO_MODEL_ID, result.chatModelId)
        assertTrue(result.findModelById(result.chatModelId)!!.isProviderAvailable(result.providers))
    }

    @Test
    fun customChannelsAndEditedLegacyChannelsAreNotDeleted() {
        val legacy = legacyProvider()
        for (provider in listOf(
            legacy.copy(baseUrl = "https://example.test/v1"),
            legacy.copy(name = "My channel"),
            legacy.copy(models = listOf(Model(modelId = "custom"))),
            legacy.copy(id = Uuid.random()),
        )) {
            val result = Settings(providers = listOf(provider)).withoutRetiredDefaultProvider()
            assertEquals(1, result.providers.size)
            assertEquals(provider.id, result.providers.single().id)
            assertEquals(provider.models, result.providers.single().models)
        }
    }

    @Test
    fun setupOffersModelSelectionOnlyWhenUsableChatModelsExist() {
        val model = Model(modelId = "chat", displayName = "Chat")
        val provider = ProviderSetting.OpenAI(apiKey = "test-credential", models = listOf(model))
        assertFalse(Settings(providers = listOf(provider)).needsChatProviderConfiguration(null))
        assertFalse(Settings(providers = listOf(provider)).needsChatProviderConfiguration(model))
        for (unavailable in listOf(
            provider.copy(enabled = false),
            provider.copy(apiKey = ""),
            provider.copy(models = emptyList()),
            provider.copy(models = listOf(model.copy(type = ModelType.EMBEDDING))),
        )) {
            assertTrue(Settings(providers = listOf(unavailable)).needsChatProviderConfiguration(null))
        }
        assertTrue(Settings(providers = listOf(provider.copy(apiKey = "")))
            .needsChatProviderConfiguration(model))
    }
}

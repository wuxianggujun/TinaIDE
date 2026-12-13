package com.wuxianggujun.tinaide.ai.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// Avatar type tags are persisted in settings and backups. Keep the pre-migration names.
@Serializable
sealed class Avatar {
    @Serializable
    @SerialName("me.rerere.rikkahub.data.model.Avatar.Dummy")
    data object Dummy : Avatar()

    @Serializable
    @SerialName("me.rerere.rikkahub.data.model.Avatar.Emoji")
    data class Emoji(val content: String) : Avatar()

    @Serializable
    @SerialName("me.rerere.rikkahub.data.model.Avatar.Image")
    data class Image(val url: String) : Avatar()
}

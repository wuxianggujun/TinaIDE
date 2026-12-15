package com.wuxianggujun.tinaide.ai.data.event

sealed class AppEvent {
    data class Speak(val text: String) : AppEvent()
}

package com.wuxianggujun.tinaide.ai.ui.context

import androidx.compose.runtime.compositionLocalOf
import com.wuxianggujun.tinaide.ai.ui.hooks.CustomAsrState

val LocalASRState = compositionLocalOf<CustomAsrState> { error("Not provided yet") }

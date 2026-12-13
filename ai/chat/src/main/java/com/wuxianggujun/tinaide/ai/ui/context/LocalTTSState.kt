package com.wuxianggujun.tinaide.ai.ui.context

import androidx.compose.runtime.compositionLocalOf
import com.wuxianggujun.tinaide.ai.ui.hooks.CustomTtsState

val LocalTTSState = compositionLocalOf<CustomTtsState> { error("Not provided yet") }

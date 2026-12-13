package com.wuxianggujun.tinaide.ai.ui.context

import androidx.compose.runtime.staticCompositionLocalOf
import com.wuxianggujun.tinaide.ai.data.datastore.Settings

val LocalSettings = staticCompositionLocalOf<Settings> {
    error("No SettingsStore provided")
}

package com.wuxianggujun.tinaide.storage

import android.os.Build
import android.os.Environment
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowEnvironment

/** Robolectric 4.13 has no primary storage volume or shadow for this Android 11+ query. */
@Implements(Environment::class)
class DeniedAllFilesAccessEnvironment : ShadowEnvironment() {
    companion object {
        @JvmStatic
        @Implementation(minSdk = Build.VERSION_CODES.R)
        fun isExternalStorageManager(): Boolean = false
    }
}

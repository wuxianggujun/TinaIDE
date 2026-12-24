package com.wuxianggujun.tinaide.testing

import android.app.Application
import android.os.Bundle
import androidx.test.runner.AndroidJUnitRunner

/**
 * Allows native-runtime smoke tests to opt out of production Application initialization.
 *
 * Native process tests do not need Koin, plugins, WorkManager, crash reporting, or
 * other host startup work. Cold-starting that stack on a loaded device can exceed
 * Android's instrumentation startup deadline before the native test even begins.
 * Application creation still follows the manifest; only its onCreate callback is
 * skipped when the explicit instrumentation argument is enabled.
 */
class TinaAndroidJUnitRunner : AndroidJUnitRunner() {
    private var useLightweightApplication = false

    override fun onCreate(arguments: Bundle?) {
        useLightweightApplication = arguments
            ?.get(ARG_LIGHTWEIGHT_APPLICATION)
            ?.toString()
            ?.equals("true", ignoreCase = true) == true
        super.onCreate(arguments)
    }

    override fun callApplicationOnCreate(app: Application) {
        if (!useLightweightApplication) {
            super.callApplicationOnCreate(app)
        }
    }

    companion object {
        const val ARG_LIGHTWEIGHT_APPLICATION = "tina.lightweightApplication"
    }
}

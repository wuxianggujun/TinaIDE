package com.wuxianggujun.tinaide.core.proot

import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Only the isolated instrumentation app can probe its unpacked, unregistered Ubuntu Base fixture. */
suspend fun PRootManager.checkUbuntuFixture(onProgress: (GuestToolCheck) -> Unit): List<GuestToolCheck> =
    withContext(Dispatchers.IO) {
        check(context.packageName == "com.wuxianggujun.tinaide.nativedebugtest")
        val root = File(rootfsPath).canonicalFile
        check(root.parentFile == context.cacheDir.canonicalFile)
        check(root.name == "tina-ubuntu-base-amd64" || root.name == "tina-ubuntu-base-arm64")
        ensureSupportedRuntime()
        check(!PRootBootstrap.isInstalling() && !isInstalled())
        runGuestToolchainChecks(onProgress)
    }

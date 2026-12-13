package com.wuxianggujun.tinaide.core.ndk

import android.content.Context
import com.wuxianggujun.tinaide.core.i18n.Strings
import com.wuxianggujun.tinaide.core.i18n.strOr
import java.io.File

/** Only the bundled asset name and actual byte count belong in exported install logs. */
internal inline fun Context.prepareInstallArchive(
    asset: String,
    destination: File,
    hasChecksum: Boolean,
    noinline onLog: ((String) -> Unit)?,
    validate: () -> Unit,
) {
    val name = asset.substringAfterLast('/')
    onLog?.invoke(Strings.install_log_copy.strOr(this, name))
    val bytes = assets.open(asset).use { input -> destination.outputStream().use { input.copyTo(it) } }
    if (hasChecksum) onLog?.invoke(Strings.install_log_verify.strOr(this, name, bytes))
    validate()
    onLog?.invoke(Strings.install_log_extract.strOr(this, name, bytes))
}

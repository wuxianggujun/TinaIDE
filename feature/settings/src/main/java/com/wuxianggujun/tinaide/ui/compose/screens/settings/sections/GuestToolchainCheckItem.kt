package com.wuxianggujun.tinaide.ui.compose.screens.settings.sections

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.wuxianggujun.tinaide.core.i18n.Strings
import com.wuxianggujun.tinaide.core.i18n.strOr
import com.wuxianggujun.tinaide.core.proot.PRootManager
import com.wuxianggujun.tinaide.core.proot.RootfsProfile
import com.wuxianggujun.tinaide.core.proot.checkGuestToolchain
import com.wuxianggujun.tinaide.ui.compose.components.TinaAlertDialog
import com.wuxianggujun.tinaide.ui.compose.components.TinaDialogMessageCard
import com.wuxianggujun.tinaide.ui.compose.components.TinaDialogTitleText
import com.wuxianggujun.tinaide.ui.compose.components.TinaTextButton
import com.wuxianggujun.tinaide.ui.compose.screens.settings.components.SettingsClickableItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

@Composable
internal fun GuestToolchainCheckItem(profile: RootfsProfile?) {
    val context = LocalContext.current
    var visible by remember(profile?.id, profile?.rootfsPath) { mutableStateOf(false) }
    val title = stringResource(Strings.proot_check_title)
    SettingsClickableItem(
        title = title,
        subtitle = stringResource(Strings.proot_check_summary),
        value = stringResource(Strings.proot_check_action),
        onClick = { visible = true },
        showDivider = true,
    )
    if (!visible) return

    // Closing the dialog or changing profiles cancels the check and its current guest process.
    val running = stringResource(Strings.proot_check_running)
    val report by produceState(running to true, profile?.rootfsPath) {
        if (profile == null) {
            value = Strings.proot_check_not_ready.strOr(context) to false
            return@produceState
        }
        val rows = mutableListOf<String>()
        try {
            val manager = PRootManager(context.applicationContext, profile.rootfsPath)
            val checks = withTimeoutOrNull(55_000) {
                manager.checkGuestToolchain { check ->
                    rows += Strings.proot_check_row.strOr(context, check.probe.label.strOr(context), check.description(context))
                    value = (rows + running).joinToString("\n\n") to true
                }
            }
            if (checks == null) rows += Strings.proot_check_timeout.strOr(context)
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            rows += Strings.settings_linux_health_check_failed.strOr(context, error.message.orEmpty())
        }
        value = rows.joinToString("\n\n") to false
    }
    TinaAlertDialog(
        onDismissRequest = { visible = false },
        title = { TinaDialogTitleText(title) },
        text = {
            Box(Modifier.verticalScroll(rememberScrollState())) {
                TinaDialogMessageCard(message = report.first)
            }
        },
        confirmButton = {
            TinaTextButton(
                text = stringResource(if (report.second) Strings.btn_cancel else Strings.btn_ok),
                onClick = { visible = false },
            )
        },
    )
}

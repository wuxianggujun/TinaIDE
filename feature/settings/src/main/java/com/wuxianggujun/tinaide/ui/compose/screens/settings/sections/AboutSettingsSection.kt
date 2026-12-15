package com.wuxianggujun.tinaide.ui.compose.screens.settings.sections

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wuxianggujun.tinaide.core.common.AppVersionInfoReader
import com.wuxianggujun.tinaide.core.config.Prefs
import com.wuxianggujun.tinaide.core.crash.CrashLogUploadScheduler
import com.wuxianggujun.tinaide.core.crash.CrashUploadState
import com.wuxianggujun.tinaide.core.i18n.Strings
import com.wuxianggujun.tinaide.core.i18n.strOr
import com.wuxianggujun.tinaide.core.logging.LogExportProfile
import com.wuxianggujun.tinaide.core.logging.LogExportUtils
import com.wuxianggujun.tinaide.core.network.ApiResult
import com.wuxianggujun.tinaide.ui.compose.components.TinaConfirmDialog
import com.wuxianggujun.tinaide.ui.compose.screens.settings.components.SettingsCard
import com.wuxianggujun.tinaide.ui.compose.screens.settings.components.SettingsCategoryTitle
import com.wuxianggujun.tinaide.ui.compose.screens.settings.components.SettingsClickableItem
import com.wuxianggujun.tinaide.ui.compose.screens.settings.components.SettingsDisplayItem
import com.wuxianggujun.tinaide.ui.compose.screens.settings.components.SettingsSwitchItem
import java.io.File
import java.util.Locale
import kotlinx.coroutines.launch
import timber.log.Timber

private const val GITHUB_URL = "https://github.com/wuxianggujun/TinaIDE"
private const val QQ_GROUP_NUMBER = "557484133"
private const val QQ_GROUP_JOIN_URL = ""

@Composable
internal fun AboutSettingsSection(
    showPRootDiagnostics: Boolean = true,
    onNavigateToInstallLog: () -> Unit = {},
    onNavigateToPRootLog: () -> Unit = {},
    onNavigateToLicenses: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var showClearLogsDialog by remember { mutableStateOf(false) }
    var showUploadLogsDialog by remember { mutableStateOf(false) }
    var isExportingLogs by remember { mutableStateOf(false) }
    var isClearingLogs by remember { mutableStateOf(false) }
    var isUploadingLogs by remember { mutableStateOf(false) }
    var crashAutoUploadEnabled by remember { mutableStateOf(Prefs.crashAutoUploadEnabled) }
    var showFeedbackDialog by rememberSaveable { mutableStateOf(false) }
    var crashUploadSnapshot by remember {
        mutableStateOf(CrashUploadState.getLastUploadSnapshot(context.applicationContext))
    }

    // 开发者选项激活逻辑
    var clickCount by remember { mutableStateOf(0) }
    var lastClickTime by remember { mutableStateOf(0L) }
    val developerOptionsEnabled = remember { Prefs.developerOptionsEnabled }

    val errorGetVersionFailed = stringResource(Strings.error_get_version_failed)
    val versionInfo = remember(context, errorGetVersionFailed) {
        try {
            AppVersionInfoReader.read(context).displayText
        } catch (_: Exception) {
            errorGetVersionFailed
        }
    }

    val cannotOpenLinkError = stringResource(Strings.error_cannot_open_link)
    val qqGroupNotConfiguredError = stringResource(Strings.about_qq_group_not_configured)
    val qqGroupOpenUrls = remember {
        AboutSettingsSectionSupport.resolveQqGroupOpenUrls(
            groupNumber = QQ_GROUP_NUMBER,
            joinUrl = QQ_GROUP_JOIN_URL,
        )
    }

    val toastExportingLogs = stringResource(Strings.toast_exporting_logs)
    val toastLogsExportedTemplate = stringResource(Strings.toast_logs_exported)
    val toastExportLogsFailedTemplate = stringResource(Strings.toast_export_logs_failed)
    val toastClearingLogs = stringResource(Strings.toast_clearing_logs)
    val toastLogsCleared = stringResource(Strings.toast_logs_cleared)
    val toastClearLogsFailedTemplate = stringResource(Strings.toast_clear_logs_failed)
    val toastUploadingLogs = stringResource(Strings.toast_uploading_logs)
    val toastUploadLogsFailedTemplate = stringResource(Strings.toast_upload_logs_failed)
    val toastLogsUploadedTemplate = stringResource(Strings.toast_logs_uploaded)
    val toastUploadingLogArchive = stringResource(Strings.toast_uploading_log_archive)
    val toastUploadLogArchiveFailedTemplate = stringResource(Strings.toast_upload_log_archive_failed)
    val toastLogArchiveUploadedTemplate = stringResource(Strings.toast_log_archive_uploaded)
    val toastLogArchiveTooLargeTemplate = stringResource(Strings.toast_log_archive_too_large)
    val toastLogArchiveUnsupported = stringResource(Strings.toast_log_archive_unsupported)
    val toastLogArchiveEmpty = stringResource(Strings.toast_log_archive_empty)
    val crashUploadStatusSpec = remember(crashAutoUploadEnabled, crashUploadSnapshot) {
        AboutSettingsSectionSupport.resolveCrashUploadStatus(
            autoUploadEnabled = crashAutoUploadEnabled,
            snapshot = crashUploadSnapshot,
        )
    }

    val logArchivePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        if (!AboutSettingsSectionSupport.shouldStartLogsUpload(isUploadingLogs)) {
            return@rememberLauncherForActivityResult
        }
        isUploadingLogs = true
        Toast.makeText(context, toastUploadingLogArchive, Toast.LENGTH_SHORT).show()
        scope.launch {
            var archive: ImportedLogArchive? = null
            try {
                when (val imported = importLogArchive(context, uri)) {
                    is LogArchiveImport.Success -> archive = imported.archive
                    LogArchiveImport.UnsupportedFormat -> {
                        Toast.makeText(context, toastLogArchiveUnsupported, Toast.LENGTH_LONG).show()
                        return@launch
                    }
                    LogArchiveImport.Empty -> {
                        Toast.makeText(context, toastLogArchiveEmpty, Toast.LENGTH_SHORT).show()
                        return@launch
                    }
                    is LogArchiveImport.TooLarge -> {
                        val limitMegabytes = (imported.sizeBytes + 1024 * 1024 - 1) / (1024 * 1024)
                        Toast.makeText(
                            context,
                            String.format(
                                Locale.getDefault(),
                                toastLogArchiveTooLargeTemplate,
                                limitMegabytes
                            ),
                            Toast.LENGTH_LONG
                        ).show()
                        return@launch
                    }
                    is LogArchiveImport.Failed -> {
                        Toast.makeText(
                            context,
                            String.format(
                                Locale.getDefault(),
                                toastUploadLogArchiveFailedTemplate,
                                imported.message
                            ),
                            Toast.LENGTH_LONG
                        ).show()
                        return@launch
                    }
                }

                val selected = archive ?: return@launch
                val upload = submitLogBundleToAegisHub(
                    context = context,
                    file = selected.file,
                    displayName = selected.displayName,
                    message = context.getString(
                        Strings.log_archive_report_message,
                        selected.displayName,
                        selected.format.label,
                        selected.sizeBytes
                    ),
                )
                when (upload) {
                    is ApiResult.Success -> {
                        Toast.makeText(
                            context,
                            String.format(
                                Locale.getDefault(),
                                toastLogArchiveUploadedTemplate,
                                upload.data
                            ),
                            Toast.LENGTH_LONG
                        ).show()
                    }
                    is ApiResult.NetworkError -> {
                        Toast.makeText(
                            context,
                            String.format(
                                Locale.getDefault(),
                                toastUploadLogArchiveFailedTemplate,
                                upload.message
                            ),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    is ApiResult.Error -> {
                        Toast.makeText(
                            context,
                            String.format(
                                Locale.getDefault(),
                                toastUploadLogArchiveFailedTemplate,
                                upload.message
                            ),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                Timber.tag("AboutSettings").w(e, "Failed to upload selected log archive")
                Toast.makeText(
                    context,
                    String.format(
                        Locale.getDefault(),
                        toastUploadLogArchiveFailedTemplate,
                        Strings.toast_log_archive_import_failed.strOr(context)
                    ),
                    Toast.LENGTH_SHORT
                ).show()
            } finally {
                archive?.file?.let(::deleteTemporaryArchive)
                isUploadingLogs = false
            }
        }
    }

    Spacer(modifier = Modifier.height(8.dp))

    // 版本信息
    SettingsCategoryTitle(stringResource(Strings.settings_cat_about))

    SettingsCard {
        SettingsClickableItem(
            title = stringResource(Strings.settings_version_info),
            value = versionInfo,
            onClick = {
                val result = AboutSettingsSectionSupport.resolveDeveloperOptionsTap(
                    developerOptionsEnabled = developerOptionsEnabled,
                    currentState = AboutDeveloperOptionsTapState(
                        clickCount = clickCount,
                        lastClickTimeMillis = lastClickTime,
                    ),
                    currentTimeMillis = System.currentTimeMillis(),
                )
                clickCount = result.nextState.clickCount
                lastClickTime = result.nextState.lastClickTimeMillis
                if (result.enableDeveloperOptions) {
                    Prefs.setDeveloperOptionsEnabled(true)
                }
                result.toast?.let { toast ->
                    Toast.makeText(
                        context,
                        context.resolveAboutMessage(toast.message),
                        if (toast.duration == AboutToastDuration.Long) {
                            Toast.LENGTH_LONG
                        } else {
                            Toast.LENGTH_SHORT
                        }
                    ).show()
                }
            },
            showDivider = false
        )
    }

    // 社区
    SettingsCategoryTitle(stringResource(Strings.settings_cat_community))

    SettingsCard {
        SettingsClickableItem(
            title = stringResource(Strings.settings_github),
            subtitle = stringResource(Strings.settings_github_desc),
            onClick = {
                if (!context.openFirstAvailableExternalUrl(listOf(GITHUB_URL))) {
                    Toast.makeText(context, cannotOpenLinkError, Toast.LENGTH_SHORT).show()
                }
            },
            showDivider = true
        )

        SettingsClickableItem(
            title = stringResource(Strings.settings_qq_group),
            subtitle = stringResource(Strings.settings_qq_group_desc),
            onClick = {
                when {
                    qqGroupOpenUrls.isEmpty() -> {
                        Toast.makeText(context, qqGroupNotConfiguredError, Toast.LENGTH_SHORT).show()
                    }

                    !context.openFirstAvailableExternalUrl(qqGroupOpenUrls) -> {
                        Toast.makeText(context, cannotOpenLinkError, Toast.LENGTH_SHORT).show()
                    }
                }
            },
            showDivider = true
        )

        SettingsClickableItem(
            title = stringResource(Strings.settings_feedback),
            subtitle = stringResource(Strings.settings_feedback_desc),
            onClick = { showFeedbackDialog = true },
            showDivider = false
        )
    }

    // 诊断与调试
    SettingsCategoryTitle(stringResource(Strings.settings_cat_diagnostics))

    SettingsCard {
        SettingsClickableItem(
            title = stringResource(Strings.settings_export_logs),
            subtitle = stringResource(Strings.settings_export_logs_desc),
            onClick = {
                if (AboutSettingsSectionSupport.shouldStartLogExport(isExportingLogs)) {
                    isExportingLogs = true
                    Toast.makeText(context, toastExportingLogs, Toast.LENGTH_SHORT).show()

                    scope.launch {
                        try {
                            val logFile = LogExportUtils.exportLogs(context)
                            isExportingLogs = false

                            if (logFile != null) {
                                Toast.makeText(
                                    context,
                                    String.format(Locale.getDefault(), toastLogsExportedTemplate, logFile.name),
                                    Toast.LENGTH_LONG
                                ).show()

                                // 分享日志文件
                                LogExportUtils.shareLogs(context, logFile)
                            } else {
                                Toast.makeText(
                                    context,
                                    String.format(Locale.getDefault(), toastExportLogsFailedTemplate, Strings.about_error_unknown.strOr(context)),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                            isExportingLogs = false
                            throw cancelled
                        } catch (e: Exception) {
                            Timber.tag("AboutSettings").w(e, "Failed to export logs")
                            isExportingLogs = false
                            Toast.makeText(
                                context,
                                String.format(Locale.getDefault(), toastExportLogsFailedTemplate, e.message ?: Strings.about_error_unknown.strOr(context)),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
            },
            showDivider = true
        )

        SettingsClickableItem(
            title = stringResource(Strings.settings_upload_logs),
            subtitle = stringResource(Strings.settings_upload_logs_desc),
            onClick = {
                if (AboutSettingsSectionSupport.shouldShowUploadLogsDialog(isUploadingLogs)) {
                    showUploadLogsDialog = true
                }
            },
            showDivider = true
        )

        SettingsClickableItem(
            title = stringResource(Strings.settings_upload_log_archive),
            subtitle = stringResource(Strings.settings_upload_log_archive_desc),
            onClick = {
                if (AboutSettingsSectionSupport.shouldStartLogsUpload(isUploadingLogs)) {
                    runCatching { logArchivePicker.launch(LOG_ARCHIVE_MIME_TYPES) }
                        .onFailure { error ->
                            Toast.makeText(
                                context,
                                String.format(
                                    Locale.getDefault(),
                                    toastUploadLogArchiveFailedTemplate,
                                    error.message ?: Strings.about_error_unknown.strOr(context)
                                ),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                }
            },
            showDivider = true
        )

        SettingsClickableItem(
            title = stringResource(Strings.title_run_log),
            subtitle = stringResource(Strings.install_log_description),
            onClick = onNavigateToInstallLog,
            showDivider = true,
        )

        if (showPRootDiagnostics) {
            SettingsClickableItem(
                title = stringResource(Strings.settings_view_proot_logs),
                subtitle = stringResource(Strings.settings_view_proot_logs_desc),
                onClick = {
                    onNavigateToPRootLog()
                },
                showDivider = true
            )
        }

        SettingsSwitchItem(
            title = stringResource(Strings.settings_crash_auto_upload),
            subtitle = stringResource(Strings.settings_crash_auto_upload_desc),
            checked = crashAutoUploadEnabled,
            onCheckedChange = {
                crashAutoUploadEnabled = it
                Prefs.crashAutoUploadEnabled = it
                if (it) {
                    CrashLogUploadScheduler.scheduleIfNeeded(context.applicationContext)
                } else {
                    CrashLogUploadScheduler.cancel(context.applicationContext)
                }
                crashUploadSnapshot = CrashUploadState.getLastUploadSnapshot(context.applicationContext)
            },
            showDivider = true
        )

        SettingsDisplayItem(
            title = stringResource(Strings.settings_crash_upload_status),
            value = stringResource(crashUploadStatusSpec.messageRes),
            showDivider = true,
            valueMaxLines = 3,
        )

        SettingsClickableItem(
            title = stringResource(Strings.settings_clear_logs),
            subtitle = stringResource(Strings.settings_clear_logs_desc),
            onClick = {
                showClearLogsDialog = true
            },
            showDivider = false
        )
    }

    if (showFeedbackDialog) {
        FeedbackDialog(
            onDismiss = { showFeedbackDialog = false },
            onFinished = { message ->
                showFeedbackDialog = false
                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            }
        )
    }

    if (showUploadLogsDialog) {
        TinaConfirmDialog(
            title = stringResource(Strings.dialog_title_upload_logs),
            message = stringResource(Strings.dialog_message_upload_logs),
            onConfirm = {
                showUploadLogsDialog = false
                if (AboutSettingsSectionSupport.shouldStartLogsUpload(isUploadingLogs)) {
                    isUploadingLogs = true
                    Toast.makeText(context, toastUploadingLogs, Toast.LENGTH_SHORT).show()
                    scope.launch {
                        var zip: File? = null
                        try {
                            val bundle = LogExportUtils.exportLogs(
                                context = context,
                                profile = LogExportProfile.SERVER_UPLOAD,
                                maxInputBytes = LogExportUtils.UPLOAD_MAX_INPUT_BYTES
                            )
                            zip = bundle
                            if (bundle == null) {
                                Toast.makeText(
                                    context,
                                    String.format(
                                        Locale.getDefault(),
                                        toastUploadLogsFailedTemplate,
                                        Strings.about_export_logs_failed.strOr(context)
                                    ),
                                    Toast.LENGTH_SHORT
                                ).show()
                                return@launch
                            }

                            val upload = submitLogBundleToAegisHub(
                                context = context,
                                file = bundle,
                                message = context.getString(
                                    Strings.log_upload_report_message,
                                    bundle.name
                                ),
                            )

                            when (upload) {
                                is ApiResult.Success -> {
                                    Toast.makeText(
                                        context,
                                        String.format(
                                            Locale.getDefault(),
                                            toastLogsUploadedTemplate,
                                            upload.data
                                        ),
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                                is ApiResult.NetworkError -> {
                                    Toast.makeText(
                                        context,
                                        String.format(
                                            Locale.getDefault(),
                                            toastUploadLogsFailedTemplate,
                                            upload.message
                                        ),
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                                is ApiResult.Error -> {
                                    Toast.makeText(
                                        context,
                                        String.format(
                                            Locale.getDefault(),
                                            toastUploadLogsFailedTemplate,
                                            upload.message
                                        ),
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                            throw cancelled
                        } catch (e: Exception) {
                            Timber.tag("AboutSettings").w(e, "Failed to upload generated logs")
                            Toast.makeText(
                                context,
                                String.format(
                                    Locale.getDefault(),
                                    toastUploadLogsFailedTemplate,
                                    Strings.aegis_report_failed.strOr(context)
                                ),
                                Toast.LENGTH_SHORT
                            ).show()
                        } finally {
                            // The bundle was only needed for this upload; keeping it would
                            // leave a multi-MB zip in the export folder after every attempt.
                            zip?.let(::deleteTemporaryArchive)
                            isUploadingLogs = false
                        }
                    }
                }
            },
            onDismiss = { showUploadLogsDialog = false }
        )
    }

    // 清空日志确认对话框
    if (showClearLogsDialog) {
        TinaConfirmDialog(
            title = stringResource(Strings.dialog_title_clear_logs),
            message = stringResource(Strings.dialog_message_clear_logs),
            onConfirm = {
                showClearLogsDialog = false
                if (AboutSettingsSectionSupport.shouldStartLogsClear(isClearingLogs)) {
                    isClearingLogs = true
                    Toast.makeText(context, toastClearingLogs, Toast.LENGTH_SHORT).show()

                    scope.launch {
                        try {
                            val success = LogExportUtils.clearLogs(context)
                            isClearingLogs = false

                            if (success) {
                                Toast.makeText(
                                    context,
                                    toastLogsCleared,
                                    Toast.LENGTH_SHORT
                                ).show()
                            } else {
                                Toast.makeText(
                                    context,
                                    String.format(Locale.getDefault(), toastClearLogsFailedTemplate, Strings.about_clear_logs_failed.strOr(context)),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        } catch (e: Exception) {
                            isClearingLogs = false
                            Toast.makeText(
                                context,
                                String.format(Locale.getDefault(), toastClearLogsFailedTemplate, e.message ?: Strings.about_error_unknown.strOr(context)),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
            },
            onDismiss = { showClearLogsDialog = false }
        )
    }

    // 法律信息
    SettingsCategoryTitle(stringResource(Strings.settings_cat_legal))

    SettingsCard {
        SettingsClickableItem(
            title = stringResource(Strings.settings_open_source_licenses),
            subtitle = stringResource(Strings.settings_licenses_desc),
            onClick = {
                onNavigateToLicenses()
            },
            showDivider = false
        )
    }

    Spacer(modifier = Modifier.height(16.dp))
}

private fun android.content.Context.resolveAboutMessage(spec: AboutMessageSpec): String =
    if (spec.formatArgs.isEmpty()) {
        getString(spec.messageRes)
    } else {
        getString(spec.messageRes, *spec.formatArgs.toTypedArray())
    }

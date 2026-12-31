package com.wuxianggujun.tinaide.ui.compose.screens.main

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.wuxianggujun.tinaide.core.compile.LocalBuildCommandStore
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wuxianggujun.tinaide.core.apkbuilder.ApkTemplateType
import com.wuxianggujun.tinaide.core.compile.RunConfigurationManager
import com.wuxianggujun.tinaide.core.i18n.Strings
import com.wuxianggujun.tinaide.core.i18n.strOr
import com.wuxianggujun.tinaide.core.lsp.LocationItem
import com.wuxianggujun.tinaide.core.config.IConfigManager
import com.wuxianggujun.tinaide.core.packages.PackageManagerImpl
import com.wuxianggujun.tinaide.core.packages.api.PackageApiClient
import com.wuxianggujun.tinaide.core.packages.model.GUIPackage
import com.wuxianggujun.tinaide.core.packages.store.LocalInstallStateStore
import com.wuxianggujun.tinaide.core.proot.PRootEnvironment
import com.wuxianggujun.tinaide.editor.IEditorManager
import com.wuxianggujun.tinaide.editor.session.SaveReason
import com.wuxianggujun.tinaide.editor.session.SaveResult
import com.wuxianggujun.tinaide.extensions.toastError
import com.wuxianggujun.tinaide.extensions.toastInfo
import com.wuxianggujun.tinaide.extensions.toastSuccess
import com.wuxianggujun.tinaide.file.IFileDeletionOperations
import com.wuxianggujun.tinaide.file.IFileOperations
import com.wuxianggujun.tinaide.plugin.PluginManager
import com.wuxianggujun.tinaide.plugin.ResolvedPluginApkExport
import com.wuxianggujun.tinaide.project.ProjectApkExportType
import com.wuxianggujun.tinaide.settings.SettingsActivity
import com.wuxianggujun.tinaide.ui.GitViewModel
import com.wuxianggujun.tinaide.ui.MainActivityActionsViewModel
import com.wuxianggujun.tinaide.ui.MainActivityNavigationHelper
import com.wuxianggujun.tinaide.ui.apk.ApkExportRuntimeLibrariesResolver
import com.wuxianggujun.tinaide.ui.apk.ApkExportTemplateOption
import com.wuxianggujun.tinaide.ui.apk.TerminalApkExportResolver
import com.wuxianggujun.tinaide.ui.compose.components.ApkPackageDialog
import com.wuxianggujun.tinaide.ui.compose.components.CodeActionsMenu
import com.wuxianggujun.tinaide.ui.compose.components.CreateFolderDialog
import com.wuxianggujun.tinaide.ui.compose.components.DeleteConfirmDialog
import com.wuxianggujun.tinaide.ui.compose.components.FileTreeState
import com.wuxianggujun.tinaide.ui.compose.components.GoToLineDialog
import com.wuxianggujun.tinaide.ui.compose.components.LocationListDialog
import com.wuxianggujun.tinaide.ui.compose.components.LspRenameDialog
import com.wuxianggujun.tinaide.ui.compose.components.NewFileDialog
import com.wuxianggujun.tinaide.ui.compose.components.RenameDialog
import com.wuxianggujun.tinaide.ui.compose.components.RunConfigDialog
import com.wuxianggujun.tinaide.ui.compose.components.TinaAlertDialog
import com.wuxianggujun.tinaide.ui.compose.components.TinaDialogContentColumn
import com.wuxianggujun.tinaide.ui.compose.components.TinaDialogMessageCard
import com.wuxianggujun.tinaide.ui.compose.components.TinaDialogTitleText
import com.wuxianggujun.tinaide.ui.compose.components.TinaTextButton
import com.wuxianggujun.tinaide.ui.compose.components.TinaThreeActionDialog
import com.wuxianggujun.tinaide.ui.compose.components.UnsavedChangesOnExitDialog
import com.wuxianggujun.tinaide.ui.compose.components.WorkspaceEditPreviewDialog
import com.wuxianggujun.tinaide.ui.compose.state.DialogState
import com.wuxianggujun.tinaide.ui.compose.state.editor.EditorActionsState
import com.wuxianggujun.tinaide.ui.compose.state.editor.EditorContainerState
import com.wuxianggujun.tinaide.ui.compose.state.git.GitDialogState
import com.wuxianggujun.tinaide.ui.compose.state.git.GitUiState
import com.wuxianggujun.tinaide.ui.runtime.NativeLibraryDependencyHints
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
import timber.log.Timber
import com.wuxianggujun.tinaide.ui.compose.state.editor.ActiveEditorCommandResult

private const val BUILTIN_APK_TEMPLATE_NATIVE = "builtin:native_activity"
private const val BUILTIN_APK_TEMPLATE_SDL3 = "builtin:sdl3"
private const val APK_DIALOG_TAG = "MainActivityApkDialog"

@Stable
internal class MainActivityLocationDialogState {
    var showDialog by mutableStateOf(false)
        private set

    var title by mutableStateOf("")
        private set

    var locations by mutableStateOf<List<LocationItem>>(emptyList())
        private set

    var isLoading by mutableStateOf(false)
        private set

    fun showLoading() {
        title = ""
        locations = emptyList()
        isLoading = true
        showDialog = true
    }

    fun showResults(title: String, results: List<LocationItem>) {
        this.title = title
        locations = results
        isLoading = false
        showDialog = true
    }

    fun dismiss() {
        showDialog = false
        title = ""
        locations = emptyList()
        isLoading = false
    }
}

@Composable
internal fun rememberMainActivityLocationDialogState(): MainActivityLocationDialogState = remember { MainActivityLocationDialogState() }

@Composable
internal fun MainActivityDialogsHost(
    uiState: MainActivityDialogsUiState,
    dependencies: MainActivityDialogsDependencies,
    callbacks: MainActivityDialogsCallbacks,
) {
    val openConflictFile: (String) -> Unit = { path ->
        if (uiState.projectRoot != null) {
            val file = File(uiState.projectRoot, path)
            if (file.exists()) {
                dependencies.editorContainerState.openFile(file)
            }
        }
    }

    MainActivityEditorDialogs(
        state = uiState.editorActionsState,
        uiScope = dependencies.uiScope,
        editorContainerState = dependencies.editorContainerState,
        actionsViewModel = dependencies.actionsViewModel,
    )

    MainActivityLocationDialog(
        state = uiState.locationDialogState,
        editorContainerState = dependencies.editorContainerState,
    )

    MainActivityFileDialogs(
        dialogState = uiState.dialogState,
        fileTreeState = dependencies.fileTreeState,
        uiScope = dependencies.uiScope,
        editorContainerState = dependencies.editorContainerState,
    )

    MainActivityCloseProjectDialog(
        dialogState = uiState.dialogState,
        onCloseProject = callbacks.onCloseProject,
    )

    MainActivityRunConfigDialog(
        state = uiState.buildUiState,
        projectRoot = uiState.projectRoot,
        editorContainerState = dependencies.editorContainerState,
        onPersistRunConfigManager = callbacks.onPersistRunConfigManager,
    )

    MainActivityGitDialogs(
        gitUiState = uiState.gitUiState,
        gitViewModel = dependencies.gitViewModel,
        dialogState = uiState.gitDialogState,
        onOpenConflictFile = openConflictFile,
    )

    MainActivityApkPackageDialog(
        state = uiState.buildUiState,
        projectName = uiState.projectName,
        projectRoot = uiState.projectRoot,
        buildDir = uiState.buildDir,
    )

    MainActivityUnsavedExitDialog(
        showUnsavedExitDialog = uiState.showUnsavedExitDialog,
        onShowUnsavedExitDialogChange = callbacks.onShowUnsavedExitDialogChange,
        unsavedCount = dependencies.editorContainerState.getUnsavedCount(),
        editorManager = dependencies.editorManager,
        saveScope = dependencies.saveScope,
        onFinish = callbacks.onFinish,
    )
}

@Composable
internal fun MainActivityDialogsSection(
    editorActionsState: EditorActionsState,
    locationDialogState: MainActivityLocationDialogState,
    dialogState: DialogState,
    buildUiState: MainActivityBuildUiState,
    gitUiState: GitUiState,
    gitDialogState: GitDialogState,
    projectName: String,
    projectRoot: File?,
    buildDir: File?,
    showUnsavedExitDialog: Boolean,
    uiScope: CoroutineScope,
    editorContainerState: EditorContainerState,
    actionsViewModel: MainActivityActionsViewModel,
    fileTreeState: FileTreeState,
    gitViewModel: GitViewModel,
    editorManager: IEditorManager,
    saveScope: CoroutineScope,
    onCloseProject: (forgetSession: Boolean) -> Unit,
    onPersistRunConfigManager: suspend (RunConfigurationManager) -> Boolean,
    onShowUnsavedExitDialogChange: (Boolean) -> Unit,
    onFinish: () -> Unit,
) {
    val uiState = rememberMainActivityDialogsUiState(
        editorActionsState = editorActionsState,
        locationDialogState = locationDialogState,
        dialogState = dialogState,
        buildUiState = buildUiState,
        gitUiState = gitUiState,
        gitDialogState = gitDialogState,
        projectName = projectName,
        projectRoot = projectRoot,
        buildDir = buildDir,
        showUnsavedExitDialog = showUnsavedExitDialog,
    )
    val dependencies = rememberMainActivityDialogsDependencies(
        uiScope = uiScope,
        editorContainerState = editorContainerState,
        actionsViewModel = actionsViewModel,
        fileTreeState = fileTreeState,
        gitViewModel = gitViewModel,
        editorManager = editorManager,
        saveScope = saveScope,
    )
    val callbacks = rememberMainActivityDialogsCallbacks(
        onCloseProject = onCloseProject,
        onPersistRunConfigManager = onPersistRunConfigManager,
        onShowUnsavedExitDialogChange = onShowUnsavedExitDialogChange,
        onFinish = onFinish,
    )

    MainActivityDialogsHost(
        uiState = uiState,
        dependencies = dependencies,
        callbacks = callbacks,
    )
}

@Composable
internal fun MainActivityEditorDialogs(
    state: EditorActionsState,
    uiScope: CoroutineScope,
    editorContainerState: EditorContainerState,
    actionsViewModel: MainActivityActionsViewModel,
) {
    val context = LocalContext.current

    if (state.showCodeActionsMenu) {
        CodeActionsMenu(
            actions = state.codeActions,
            isLoading = state.codeActionsLoading,
            onActionClick = { action ->
                val tabId = state.codeActionsTabId ?: return@CodeActionsMenu
                state.codeActionsLoading = true
                state.showCodeActionsMenu = false
                uiScope.launch {
                    var workspaceEditCancelled = false
                    val success = runCatching {
                        editorContainerState.executeCodeAction(
                            tabId = tabId,
                            action = action,
                            onApplyEdit = { edit ->
                                actionsViewModel.applyWorkspaceEdit(
                                    editorContainerState = editorContainerState,
                                    edit = edit,
                                    confirmMultiFileEdit = { preview ->
                                        val confirmed = state.requestWorkspaceEditConfirmation(preview)
                                        if (!confirmed) workspaceEditCancelled = true
                                        confirmed
                                    },
                                )
                            },
                        )
                    }.getOrDefault(false)

                    state.codeActionsLoading = false

                    if (success) {
                        context.toastSuccess(Strings.code_action_executed.strOr(context))
                    } else if (workspaceEditCancelled) {
                        state.showCodeActionsMenu = true
                    } else {
                        context.toastError(Strings.code_action_failed.strOr(context))
                    }
                }
            },
            onDismiss = { state.dismissCodeActions() }
        )
    }

    state.workspaceEditPreview?.let { preview ->
        WorkspaceEditPreviewDialog(
            preview = preview,
            onConfirm = state::confirmWorkspaceEdit,
            onDismiss = state::dismissWorkspaceEditPreview,
        )
    }

    if (state.showLspRenameDialog) {
        LspRenameDialog(
            currentName = state.renameCurrentName,
            isLoading = state.renameIsLoading,
            error = state.renameError,
            onRename = { newName ->
                val tabId = state.renameTabId ?: return@LspRenameDialog
                state.renameIsLoading = true
                state.renameError = null

                uiScope.launch {
                    val result = runCatching {
                        editorContainerState.rename(
                            tabId = tabId,
                            line = state.renameLine,
                            column = state.renameColumn,
                            newName = newName,
                            onApplyEdit = { edit -> actionsViewModel.applyWorkspaceEdit(editorContainerState, edit) }
                        )
                    }.getOrNull()

                    if (result?.success == true) {
                        state.renameIsLoading = false
                        state.showLspRenameDialog = false
                        context.toastSuccess(
                            Strings.rename_success_with_files.strOr(context, result.changedFiles.size)
                        )
                    } else {
                        state.renameIsLoading = false
                        state.renameError = result?.error ?: Strings.rename_failed.strOr(context)
                    }
                }
            },
            onDismiss = { state.dismissRename() }
        )
    }
}

@Composable
internal fun MainActivityFileDialogs(
    dialogState: DialogState,
    fileTreeState: FileTreeState,
    uiScope: CoroutineScope,
    editorContainerState: EditorContainerState,
) {
    val context = LocalContext.current
    val fileOperations: IFileOperations = koinInject()
    val fileDeletionOperations: IFileDeletionOperations = koinInject()

    // 新建文件对话框
    if (dialogState.showNewFileDialog && dialogState.newFileTargetDir != null) {
        NewFileDialog(
            targetDir = dialogState.newFileTargetDir!!,
            onDismiss = { dialogState.closeNewFileDialog() },
            onConfirm = { result ->
                dialogState.closeNewFileDialog()

                // 显示成功消息
                val fileNames = result.files.joinToString(", ") { it.name }
                context.toastSuccess(Strings.files_created.strOr(context, fileNames))

                // 打开建议的文件
                result.openFile?.let { file ->
                    editorContainerState.openFile(file)
                    uiScope.launch { fileTreeState.reveal(file) }
                }
            }
        )
    }

    // 新建文件夹对话框
    if (dialogState.showCreateFolderDialog && dialogState.createFolderParentDir != null) {
        CreateFolderDialog(
            parentDir = dialogState.createFolderParentDir!!,
            onDismiss = { dialogState.closeCreateFolderDialog() }
        )
    }

    // 重命名对话框
    if (dialogState.showRenameDialog && dialogState.renameFile != null) {
        RenameDialog(
            file = dialogState.renameFile!!,
            onDismiss = { dialogState.closeRenameDialog() },
            onRename = fileOperations::renameFile
        )
    }

    // 删除确认对话框
    if (dialogState.showDeleteDialog && dialogState.deleteFile != null) {
        DeleteConfirmDialog(
            file = dialogState.deleteFile!!,
            onDismiss = { dialogState.closeDeleteDialog() },
            onDelete = fileDeletionOperations::deleteFile,
        )
    }

    // 跳转到行
    if (dialogState.showGotoLineDialog) {
        GoToLineDialog(
            onDismiss = { dialogState.closeGotoLineDialog() },
            onGoToLine = { lineNumber ->
                dialogState.closeGotoLineDialog()
                when (editorContainerState.requestGoToPositionInActiveEditableEditor(lineNumber - 1, 0)) {
                    ActiveEditorCommandResult.SUCCESS -> Unit
                    ActiveEditorCommandResult.NO_OPEN_FILE -> {
                        context.toastInfo(Strings.toast_no_open_file.strOr(context))
                    }

                    ActiveEditorCommandResult.UNSUPPORTED_EDITOR -> {
                        context.toastInfo(Strings.toast_file_not_support_format.strOr(context))
                    }
                }
            }
        )
    }

}

@Composable
internal fun MainActivityCloseProjectDialog(
    dialogState: DialogState,
    onCloseProject: (forgetSession: Boolean) -> Unit,
) {
    if (!dialogState.showCloseProjectDialog) return

    TinaThreeActionDialog(
        title = stringResource(Strings.dialog_close_project_title),
        message = stringResource(Strings.dialog_close_project_message),
        primaryText = stringResource(Strings.btn_close_project),
        secondaryText = stringResource(Strings.btn_close_and_forget),
        onPrimary = {
            dialogState.closeCloseProjectDialog()
            onCloseProject(false)
        },
        onSecondary = {
            dialogState.closeCloseProjectDialog()
            onCloseProject(true)
        },
        onDismiss = { dialogState.closeCloseProjectDialog() },
        secondaryIsDanger = true,
    )
}

@Composable
internal fun MainActivityRunConfigDialog(
    state: MainActivityBuildUiState,
    projectRoot: File?,
    editorContainerState: EditorContainerState,
    onPersistRunConfigManager: suspend (RunConfigurationManager) -> Boolean,
) {
    val context = LocalContext.current
    val runConfigSaveScope = rememberCoroutineScope()
    val currentConfig = state.editingConfig ?: return
    if (!state.showRunConfigDialog) return
    val commandStore = remember(context) { LocalBuildCommandStore(context) }
    var initialBuildCommand by remember(projectRoot, currentConfig.id) { mutableStateOf<String?>(null) }
    val canEditBuildCommand = projectRoot != null && state.currentBuildSystem != com.wuxianggujun.tinaide.core.compile.BuildSystem.PLUGIN
    LaunchedEffect(projectRoot, currentConfig.id, canEditBuildCommand) {
        if (!canEditBuildCommand || projectRoot == null) {
            initialBuildCommand = ""
            return@LaunchedEffect
        }
        try {
            initialBuildCommand = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                commandStore.read(projectRoot, currentConfig.id).orEmpty()
            }
        } catch (_: java.io.IOException) {
            context.toastError(Strings.compile_custom_command_read_failed.strOr(context))
            state.closeRunConfigDialog()
        }
    }
    val loadedBuildCommand = initialBuildCommand ?: return

    RunConfigDialog(
        config = currentConfig,
        buildSystem = state.currentBuildSystem,
        availableTargets = state.availableTargets,
        initialBuildCommand = loadedBuildCommand,
        showCustomBuildCommand = canEditBuildCommand,
        onSave = { newConfig, buildCommand ->
            runConfigSaveScope.launch {
                val isNew = state.runConfigManager.configurations.none { it.id == newConfig.id }
                val updated = if (isNew) {
                    state.runConfigManager.addConfig(newConfig)
                } else {
                    state.runConfigManager.updateConfig(newConfig)
                }
                if (
                    state.commitRunConfigManager(
                        updated = updated,
                        persist = { manager ->
                            onPersistRunConfigManager(manager) && try {
                                if (canEditBuildCommand && projectRoot != null && buildCommand != loadedBuildCommand) {
                                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                        commandStore.save(projectRoot, newConfig.id, buildCommand)
                                    }
                                }
                                true
                            } catch (_: java.io.IOException) {
                                false
                            }
                        },
                        onSelectedSingleFileCppStandardChanged =
                            editorContainerState::refreshOpenCxxEditorsForCompileConfigChange,
                    )
                ) {
                    state.closeRunConfigDialog()
                    context.toastSuccess(Strings.toast_run_config_saved.strOr(context))
                } else {
                    context.toastError(Strings.toast_run_config_save_failed.strOr(context))
                }
            }
        },
        onDismiss = state::closeRunConfigDialog
    )
}

@Composable
internal fun MainActivityLocationDialog(
    state: MainActivityLocationDialogState,
    editorContainerState: EditorContainerState,
) {
    if (!state.showDialog) return

    LocationListDialog(
        title = state.title,
        locations = state.locations,
        isLoading = state.isLoading,
        onLocationClick = { location ->
            state.dismiss()
            MainActivityNavigationHelper.navigateToLocation(location, editorContainerState)
        },
        onDismiss = state::dismiss
    )
}

@Composable
internal fun MainActivityApkPackageDialog(
    state: MainActivityBuildUiState,
    projectName: String,
    projectRoot: File?,
    buildDir: File?,
) {
    if (!state.showApkPackageDialog) return

    val context = LocalContext.current
    val configManager: IConfigManager = koinInject()
    val pluginLogManager = remember(context) {
        com.wuxianggujun.tinaide.plugin.PluginLogManager.getInstance(context.applicationContext)
    }
    val pluginManager = remember(context) { PluginManager.getInstance(context.applicationContext) }
    val packageManager = remember(context, configManager) {
        // packagesModule 以 factory 注册 PackageManager；此处按需构造，避免 Compose 层硬取 GlobalContext。
        val appContext = context.applicationContext
        PackageManagerImpl(
            context = appContext,
            apiClient = PackageApiClient.getInstance(appContext),
            installStateStore = LocalInstallStateStore(appContext),
            prootEnv = PRootEnvironment(appContext, configManager),
        )
    }
    var availablePackages by remember { mutableStateOf<List<GUIPackage>>(emptyList()) }
    var exportError by remember { mutableStateOf<String?>(null) }
    val enabledPlugins by pluginManager.enabledPluginsFlow.collectAsStateWithLifecycle()
    val exportPayload by produceState<MainActivityApkExportPayload?>(
        null,
        state.showApkPackageDialog,
        state.apkExportType,
        projectRoot?.absolutePath,
        buildDir?.absolutePath
    ) {
        exportError = null
        value = try { withContext(Dispatchers.IO) {
            when (state.apkExportType) {
                ProjectApkExportType.TERMINAL -> {
                    val resolution = TerminalApkExportResolver.resolve(
                        context = context.applicationContext,
                        projectRoot = projectRoot,
                        buildDir = buildDir
                    )
                    MainActivityApkExportPayload(
                        soFiles = resolution.packagedLibraries,
                        executableFile = resolution.executableFile,
                        missingLibraries = resolution.missingLibraries,
                        installedLibraryPackageIndex = resolveInstalledLibraryPackageIndex(
                            context = context.applicationContext,
                            missingLibraries = resolution.missingLibraries,
                        ),
                        assetDirectories = resolveProjectAssetDirectories(projectRoot),
                    )
                }

                ProjectApkExportType.SDL3,
                ProjectApkExportType.NATIVE_ACTIVITY,
                ProjectApkExportType.DISABLED,
                null -> {
                    val resolution = ApkExportRuntimeLibrariesResolver.resolve(
                        context = context.applicationContext,
                        projectRoot = projectRoot,
                        buildDir = buildDir
                    )
                    MainActivityApkExportPayload(
                        soFiles = resolution.packagedLibraries,
                        executableFile = null,
                        missingLibraries = resolution.missingLibraries,
                        installedLibraryPackageIndex = resolveInstalledLibraryPackageIndex(
                            context = context.applicationContext,
                            missingLibraries = resolution.missingLibraries,
                        ),
                        assetDirectories = resolveProjectAssetDirectories(projectRoot),
                    )
                }
            }
        } } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (error: Exception) {
            timber.log.Timber.e(error, "Failed to prepare APK export resources")
            exportError = error.message ?: context.getString(com.wuxianggujun.tinaide.core.i18n.R.string.run_config_assets_invalid)
            null
        }
    }
    val resolvedExportPayload = exportPayload
    if (resolvedExportPayload == null) {
        TinaAlertDialog(
            onDismissRequest = state::closeApkPackageDialog,
            title = { TinaDialogTitleText(stringResource(Strings.apk_builder_title)) },
            text = {
                TinaDialogContentColumn {
                    TinaDialogMessageCard(message = exportError ?: stringResource(Strings.loading))
                }
            },
            confirmButton = {
                TinaTextButton(
                    text = stringResource(Strings.action_close),
                    onClick = state::closeApkPackageDialog,
                )
            },
        )
        return
    }
    val outputDir = remember(
        state.showApkPackageDialog,
        projectRoot?.absolutePath,
        buildDir?.absolutePath
    ) {
        if (buildDir != null) {
            File(buildDir, "apk")
        } else {
            File(projectRoot ?: context.filesDir, "build/apk")
        }
    }
    val templateOptions = remember(
        state.showApkPackageDialog,
        state.apkExportType,
        enabledPlugins
    ) {
        when (state.apkExportType) {
            ProjectApkExportType.TERMINAL -> {
                pluginManager.listApkExportOptions(ProjectApkExportType.TERMINAL)
                    .mapNotNull(::toApkExportTemplateOption)
            }

            ProjectApkExportType.SDL3,
            ProjectApkExportType.NATIVE_ACTIVITY,
            ProjectApkExportType.DISABLED,
            null -> {
                listOf(
                    ApkExportTemplateOption(
                        id = BUILTIN_APK_TEMPLATE_NATIVE,
                        label = Strings.apk_builder_template_native.strOr(context),
                        templateType = ApkTemplateType.NATIVE_ACTIVITY
                    ),
                    ApkExportTemplateOption(
                        id = BUILTIN_APK_TEMPLATE_SDL3,
                        label = Strings.apk_builder_template_sdl3.strOr(context),
                        templateType = ApkTemplateType.SDL3
                    )
                )
            }
        }
    }
    val initialTemplateOptionId = when (state.apkExportType) {
        ProjectApkExportType.SDL3 -> BUILTIN_APK_TEMPLATE_SDL3
        ProjectApkExportType.TERMINAL -> templateOptions.firstOrNull()?.id
        ProjectApkExportType.NATIVE_ACTIVITY,
        ProjectApkExportType.DISABLED,
        null -> BUILTIN_APK_TEMPLATE_NATIVE
    }

    LaunchedEffect(state.showApkPackageDialog) {
        if (!state.showApkPackageDialog) return@LaunchedEffect
        packageManager.getAllAvailablePackages()
            .onSuccess { availablePackages = it }
            .onFailure { availablePackages = emptyList() }
    }

    LaunchedEffect(
        state.showApkPackageDialog,
        state.apkExportType,
        templateOptions,
        enabledPlugins
    ) {
        if (!state.showApkPackageDialog) return@LaunchedEffect
        Timber.tag(APK_DIALOG_TAG).i(
            "Showing APK package dialog pluginManager=%s apkExportType=%s templateOptions=%s enabledPlugins=%s",
            pluginManager.instanceId,
            state.apkExportType,
            templateOptions.joinToString(",") { it.id },
            enabledPlugins.joinToString(",") { it.manifest.id }
        )
        pluginLogManager.info(
            com.wuxianggujun.tinaide.plugin.PluginHostLogSources.MainUi,
            "Showing APK package dialog manager=${pluginManager.instanceId} apkExportType=${state.apkExportType} templateOptions=${templateOptions.joinToString(",") { it.id }} enabledPlugins=${enabledPlugins.joinToString(",") { it.manifest.id }}"
        )
    }

    ApkPackageDialog(
        soFiles = resolvedExportPayload.soFiles,
        executableFile = resolvedExportPayload.executableFile,
        projectName = projectName,
        outputDir = outputDir,
        templateOptions = templateOptions,
        initialTemplateOptionId = initialTemplateOptionId,
        missingLibraries = resolvedExportPayload.missingLibraries,
        availablePackages = availablePackages,
        installedLibraryPackageIndex = resolvedExportPayload.installedLibraryPackageIndex,
        projectAssetDirectories = resolvedExportPayload.assetDirectories,
        onOpenPackageManager = { searchQuery ->
            state.closeApkPackageDialog()
            SettingsActivity.startPackages(context, searchQuery)
        },
        onDismiss = state::closeApkPackageDialog
    )
}

private data class MainActivityApkExportPayload(
    val soFiles: List<File>,
    val executableFile: File?,
    val missingLibraries: List<String>,
    val installedLibraryPackageIndex: Map<String, String>,
    val assetDirectories: List<File> = emptyList(),
)

/**
 * 导出 APK 时要把哪些项目资源目录打进 `assets/`。
 *
 * 使用当前 SDL 配置的资源目录；未配置时仅导出 assets/，不会隐式打包整个项目。
 */
private suspend fun resolveProjectAssetDirectories(projectRoot: File?): List<File> {
    val root = projectRoot ?: return emptyList()
    val config = RunConfigurationManager.load(root.absolutePath).selectedConfig
    return com.wuxianggujun.tinaide.core.compile.resolveExportAssetDirectories(
        root,
        config.runtimeAssetDirectory.takeIf { config.outputMode == com.wuxianggujun.tinaide.core.compile.OutputMode.SDL }.orEmpty(),
        com.wuxianggujun.tinaide.core.compile.BuildVariables.BuildContext(root, root.name),
    )
}

private fun resolveInstalledLibraryPackageIndex(
    context: android.content.Context,
    missingLibraries: List<String>,
): Map<String, String> = if (missingLibraries.isEmpty()) {
    emptyMap()
} else {
    NativeLibraryDependencyHints.buildInstalledLibraryPackageIndex(context)
}

private fun toApkExportTemplateOption(
    export: ResolvedPluginApkExport
): ApkExportTemplateOption? {
    val templateType = when (export.templateType) {
        "native_activity" -> ApkTemplateType.NATIVE_ACTIVITY
        "sdl3" -> ApkTemplateType.SDL3
        "terminal" -> ApkTemplateType.TERMINAL
        else -> return null
    }
    return ApkExportTemplateOption(
        id = export.optionId,
        label = export.displayName,
        templateType = templateType,
        templateFile = export.templateFile
    )
}

@Composable
internal fun MainActivityUnsavedExitDialog(
    showUnsavedExitDialog: Boolean,
    onShowUnsavedExitDialogChange: (Boolean) -> Unit,
    unsavedCount: Int,
    editorManager: IEditorManager,
    saveScope: CoroutineScope,
    onFinish: () -> Unit,
) {
    val context = LocalContext.current
    if (!showUnsavedExitDialog) return

    UnsavedChangesOnExitDialog(
        unsavedCount = unsavedCount,
        onSaveAllAndExit = {
            onShowUnsavedExitDialogChange(false)
            saveScope.launch {
                val results = editorManager.saveAll(SaveReason.MANUAL)
                val failures = results.filterIsInstance<SaveResult.Failure>()
                if (failures.isEmpty()) {
                    if (results.isNotEmpty()) {
                        context.toastSuccess(Strings.toast_files_saved.strOr(context, results.size))
                    }
                    onFinish()
                } else {
                    context.toastError(Strings.toast_some_files_save_failed.strOr(context))
                }
            }
        },
        onDiscardAndExit = {
            onShowUnsavedExitDialogChange(false)
            onFinish()
        },
        onDismiss = { onShowUnsavedExitDialogChange(false) }
    )
}

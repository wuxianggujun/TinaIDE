package com.wuxianggujun.tinaide.ai.ui.pages.chat

// Modified by TinaIDE: embedded chat suppresses RikkaHub's app-level drawer and background.

import android.net.Uri
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import com.dokar.sonner.ToastType
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import me.rerere.ai.ui.UIMessagePart
import me.rerere.common.android.appTempFolder
import com.wuxianggujun.tinaide.ai.R
import com.wuxianggujun.tinaide.ai.Screen
import com.wuxianggujun.tinaide.ai.data.datastore.Settings
import com.wuxianggujun.tinaide.ai.data.datastore.findModelById
import com.wuxianggujun.tinaide.ai.data.datastore.findProvider
import com.wuxianggujun.tinaide.ai.data.datastore.getAssistantById
import com.wuxianggujun.tinaide.ai.data.datastore.getCurrentAssistant
import com.wuxianggujun.tinaide.ai.data.datastore.isProviderAvailable
import com.wuxianggujun.tinaide.ai.data.datastore.needsChatProviderConfiguration
import com.wuxianggujun.tinaide.ai.data.files.FilesManager
import com.wuxianggujun.tinaide.ai.data.model.Assistant
import com.wuxianggujun.tinaide.ai.data.model.Conversation
import com.wuxianggujun.tinaide.ai.data.repository.WorkspaceRepository
import com.wuxianggujun.tinaide.ai.service.ChatError
import com.wuxianggujun.tinaide.ai.ui.components.ai.ChatInput
import com.wuxianggujun.tinaide.ai.ui.components.ai.FilesPicker
import com.wuxianggujun.tinaide.ai.ui.components.ai.completion.WorkspaceCompletionProvider
import com.wuxianggujun.tinaide.ai.ui.components.ai.useCropLauncher
import com.wuxianggujun.tinaide.ai.ui.components.ui.permission.PermissionCamera
import com.wuxianggujun.tinaide.ai.ui.components.ui.permission.PermissionManager
import com.wuxianggujun.tinaide.ai.ui.components.ui.permission.rememberPermissionState
import com.wuxianggujun.tinaide.ai.ui.context.LocalNavController
import com.wuxianggujun.tinaide.ai.ui.context.LocalEmbeddedHost
import com.wuxianggujun.tinaide.ai.ui.context.LocalToaster
import com.wuxianggujun.tinaide.ai.ui.context.Navigator
import com.wuxianggujun.tinaide.ai.ui.hooks.ChatInputState
import com.wuxianggujun.tinaide.ai.ui.hooks.EditStateContent
import com.wuxianggujun.tinaide.ai.ui.hooks.useEditState
import com.wuxianggujun.tinaide.ai.utils.base64Decode
import com.wuxianggujun.tinaide.ai.utils.isAllowedFileType
import com.wuxianggujun.tinaide.ai.utils.navigateToChatPage
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import org.koin.core.parameter.parametersOf
import java.io.File
import kotlin.uuid.Uuid

@Composable
fun ChatPage(id: Uuid, text: String?, files: List<Uri>, nodeId: Uuid? = null) {
    val vm: ChatVM = koinViewModel(
        parameters = {
            parametersOf(id.toString())
        }
    )
    val filesManager: FilesManager = koinInject()
    val navController = LocalNavController.current

    val setting by vm.settings.collectAsStateWithLifecycle()
    val conversation by vm.conversation.collectAsStateWithLifecycle()
    val loadingJob by vm.conversationJob.collectAsStateWithLifecycle()
    val processingStatus by vm.processingStatus.collectAsStateWithLifecycle()
    val enableWebSearch by vm.enableWebSearch.collectAsStateWithLifecycle()
    val errors by vm.errors.collectAsStateWithLifecycle()

    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val softwareKeyboardController = LocalSoftwareKeyboardController.current

    // Hide keyboard when drawer is open
    LaunchedEffect(drawerState.isOpen) {
        if (drawerState.isOpen) {
            softwareKeyboardController?.hide()
        }
    }

    val inputState = vm.inputState
    val embeddedHost = LocalEmbeddedHost.current
    val inputAssistant = setting.getAssistantById(conversation.assistantId)
        ?: setting.getCurrentAssistant()
    val inputModel = setting.findModelById(inputAssistant.chatModelId ?: setting.chatModelId)
    val inputProviderAvailable = !embeddedHost || inputModel?.isProviderAvailable(setting.providers) == true
    val chatInputEnabled = !embeddedHost || (inputModel != null && inputProviderAvailable)
    var externalInputConsumed by remember(id, files, text) { mutableStateOf(false) }

    // 初始化输入状态（处理传入的 files 和 text 参数）
    LaunchedEffect(files, text, chatInputEnabled) {
        if (!chatInputEnabled || externalInputConsumed) return@LaunchedEffect
        if (files.isNotEmpty()) {
            val localFiles = filesManager.createChatFilesByContents(files)
            val contentTypes = files.mapNotNull { file ->
                filesManager.getFileMimeType(file)
            }
            val parts = buildList {
                localFiles.forEachIndexed { index, file ->
                    val type = contentTypes.getOrNull(index)
                    if (type?.startsWith("image/") == true) {
                        add(UIMessagePart.Image(url = file.toString()))
                    } else if (type?.startsWith("video/") == true) {
                        add(UIMessagePart.Video(url = file.toString()))
                    } else if (type?.startsWith("audio/") == true) {
                        add(UIMessagePart.Audio(url = file.toString()))
                    }
                }
            }
            inputState.messageContent = parts
        }
        text?.base64Decode()?.let { decodedText ->
            if (decodedText.isNotEmpty()) {
                inputState.setMessageText(decodedText)
            }
        }
        externalInputConsumed = true
    }

    val chatListState = rememberLazyListState()
    LaunchedEffect(nodeId, conversation.messageNodes.size) {
        if (!vm.chatListInitialized && conversation.messageNodes.isNotEmpty()) {
            if (nodeId != null) {
                val index = conversation.messageNodes.indexOfFirst { it.id == nodeId }
                if (index >= 0) {
                    chatListState.scrollToItem(index)
                }
            } else {
                chatListState.requestScrollToItem(conversation.currentMessages.size + 5)
            }
            vm.chatListInitialized = true
        }
    }

    ChatNavigationLayout(
        drawerState = drawerState,
        showNavigationDrawer = !embeddedHost,
        drawerContent = {
            ChatDrawerContent(
                navController = navController,
                current = conversation,
                vm = vm,
                settings = setting
            )
        }
    ) { isBigScreen ->
        ChatPageContent(
            inputState = inputState,
            loadingJob = loadingJob,
            processingStatus = processingStatus,
            setting = setting,
            conversation = conversation,
            drawerState = drawerState,
            navController = navController,
            vm = vm,
            chatListState = chatListState,
            enableWebSearch = enableWebSearch,
            bigScreen = isBigScreen,
            errors = errors,
            onDismissError = { vm.dismissError(it) },
            onClearAllErrors = { vm.clearAllErrors() },
        )
    }
}

@Composable
private fun ChatPageContent(
    inputState: ChatInputState,
    loadingJob: Job?,
    processingStatus: String? = null,
    setting: Settings,
    bigScreen: Boolean,
    conversation: Conversation,
    drawerState: DrawerState,
    navController: Navigator,
    vm: ChatVM,
    chatListState: LazyListState,
    enableWebSearch: Boolean,
    errors: List<ChatError>,
    onDismissError: (Uuid) -> Unit,
    onClearAllErrors: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val toaster = LocalToaster.current
    val workspaceRepository: WorkspaceRepository = koinInject()
    var previewMode by rememberSaveable { mutableStateOf(false) }
    val hazeState = rememberHazeState()
    val assistant = setting.getAssistantById(conversation.assistantId)
        ?: setting.getCurrentAssistant()
    val chatModel = setting.findModelById(assistant.chatModelId ?: setting.chatModelId)
    val embeddedHost = LocalEmbeddedHost.current
    val chatProviderAvailable = !embeddedHost || chatModel?.isProviderAvailable(setting.providers) == true
    val chatModelSelected = chatModel != null
    val chatInputEnabled = !embeddedHost || (chatModelSelected && chatProviderAvailable)
    val providerNotConfiguredMessage = stringResource(R.string.chat_provider_not_configured)
    val modelNotSelectedMessage = stringResource(R.string.chat_model_not_selected)
    val needsProviderConfiguration = setting.needsChatProviderConfiguration(chatModel)
    val inputUnavailableMessage = when {
        embeddedHost && !chatInputEnabled && needsProviderConfiguration -> providerNotConfiguredMessage
        embeddedHost && !chatInputEnabled -> modelNotSelectedMessage
        else -> null
    }
    var showFilesSheet by remember { mutableStateOf(false) }

    LaunchedEffect(chatInputEnabled) {
        if (!chatInputEnabled) {
            showFilesSheet = false
        }
    }

    fun showInputUnavailable() {
        inputUnavailableMessage?.let {
            toaster.show(message = it, type = ToastType.Error)
        }
    }

    val completionProviders = remember(assistant.workspaceId, conversation.workspaceCwd, workspaceRepository) {
        assistant.workspaceId?.let { workspaceId ->
            listOf(
                WorkspaceCompletionProvider(
                    workspaceId = workspaceId.toString(),
                    repository = workspaceRepository,
                    currentCwd = conversation.workspaceCwd,
                )
            )
        }.orEmpty()
    }

    TTSAutoPlay(vm = vm, setting = setting, conversation = conversation)

    Surface(
        color = MaterialTheme.colorScheme.background,
        modifier = Modifier.fillMaxSize()
    ) {
        if (!embeddedHost) {
            AssistantBackground(setting = setting, modifier = Modifier.hazeSource(hazeState))
        }
        ChatPageLayout(
            setupRequired = embeddedHost && !chatInputEnabled && loadingJob == null,
            hasMessages = conversation.messageNodes.isNotEmpty(),
            setupContent = { compact ->
                ChatProviderSetup(
                    needsProviderConfiguration = needsProviderConfiguration,
                    providers = setting.providers.filter { provider ->
                        provider.enabled && provider.models.any { model -> model.isProviderAvailable(setting.providers) }
                    },
                    onConfigureProvider = { navController.navigate(Screen.SettingProvider) },
                    onSelectModel = { vm.setChatModel(assistant = assistant, model = it) },
                    compact = compact,
                )
            },
            topBar = {
                TopBar(
                    settings = setting,
                    conversation = conversation,
                    bigScreen = bigScreen,
                    drawerState = drawerState,
                    previewMode = previewMode,
                    showNavigationIcon = !embeddedHost && !bigScreen,
                    onNewChat = {
                        navigateToChatPage(navController)
                    },
                    onClickMenu = {
                        previewMode = !previewMode
                    },
                    showEmbeddedNavigation = embeddedHost,
                    onOpenHistory = {
                        navController.navigate(Screen.History)
                    },
                    onOpenSettings = {
                        navController.navigate(Screen.Setting)
                    },
                    onUpdateTitle = {
                        vm.updateTitle(it)
                    }
                )
            },
            inputBar = {
                ChatInput(
                    state = inputState,
                    loading = loadingJob != null,
                    settings = setting,
                    assistant = assistant,
                    chatModel = chatModel,
                    providerAvailable = chatInputEnabled,
                    hazeState = hazeState,
                    completionProviders = completionProviders,
                    onCancelClick = {
                        vm.stopGeneration()
                    },
                    enableSearch = enableWebSearch,
                    onToggleSearch = {
                        vm.updateSettings(setting.copy(enableWebSearch = !enableWebSearch))
                    },
                    onSendClick = {
                        if (!chatModelSelected) {
                            toaster.show(
                                message = modelNotSelectedMessage,
                                type = ToastType.Error,
                            )
                            return@ChatInput
                        }
                        if (!chatProviderAvailable) {
                            toaster.show(
                                message = providerNotConfiguredMessage,
                                type = ToastType.Error,
                            )
                            return@ChatInput
                        }
                        if (inputState.isEditing()) {
                            vm.handleMessageEdit(
                                parts = inputState.getContents(),
                                messageId = inputState.editingMessage!!,
                            )
                        } else {
                            vm.handleMessageSend(inputState.getContents())
                            scope.launch {
                                chatListState.requestScrollToItem(conversation.currentMessages.size + 5)
                            }
                        }
                        inputState.clearInput()
                    },
                    onLongSendClick = {
                        if (!chatModelSelected) {
                            toaster.show(
                                message = modelNotSelectedMessage,
                                type = ToastType.Error,
                            )
                            return@ChatInput
                        }
                        if (!chatProviderAvailable) {
                            toaster.show(
                                message = providerNotConfiguredMessage,
                                type = ToastType.Error,
                            )
                            return@ChatInput
                        }
                        if (inputState.isEditing()) {
                            vm.handleMessageEdit(
                                parts = inputState.getContents(),
                                messageId = inputState.editingMessage!!,
                            )
                        } else {
                            vm.handleMessageSend(content = inputState.getContents(), answer = false)
                            scope.launch {
                                chatListState.requestScrollToItem(conversation.currentMessages.size + 5)
                            }
                        }
                        inputState.clearInput()
                    },
                    onUpdateChatModel = {
                        vm.setChatModel(assistant = assistant, model = it)
                    },
                    onUpdateAssistant = {
                        vm.updateSettings(
                            setting.copy(
                                assistants = setting.assistants.map { assistant ->
                                    if (assistant.id == it.id) {
                                        it
                                    } else {
                                        assistant
                                    }
                                }
                            )
                        )
                    },
                    onUpdateSearchService = { index ->
                        vm.updateSettings(
                            setting.copy(
                                searchServiceSelected = index
                            )
                        )
                    },
                    onMoreClick = {
                        if (chatInputEnabled) {
                            showFilesSheet = true
                        } else {
                            showInputUnavailable()
                        }
                    },
                )
            },
            messages = { innerPadding ->
                ChatList(
                    innerPadding = innerPadding,
                    conversation = conversation,
                    state = chatListState,
                    loading = loadingJob != null,
                    processingStatus = processingStatus,
                    previewMode = previewMode,
                    settings = setting,
                    hazeState = hazeState,
                    errors = errors,
                    onDismissError = onDismissError,
                    onClearAllErrors = onClearAllErrors,
                    onRegenerate = {
                        if (!chatInputEnabled) {
                            showInputUnavailable()
                        } else {
                            vm.regenerateAtMessage(it)
                        }
                    },
                    onEdit = {
                        if (!chatInputEnabled) {
                            showInputUnavailable()
                        } else {
                            inputState.editingMessage = it.id
                            inputState.setContents(it.parts)
                        }
                    },
                    onForkMessage = {
                        scope.launch {
                            val fork = vm.forkMessage(message = it)
                            navigateToChatPage(navController, chatId = fork.id)
                        }
                    },
                    onDelete = {
                        if (loadingJob != null) {
                            vm.showDeleteBlockedWhileGeneratingError()
                        } else {
                            vm.deleteMessage(it)
                        }
                    },
                    onUpdateMessage = { newNode ->
                        vm.updateConversation(
                            conversation.copy(
                                messageNodes = conversation.messageNodes.map { node ->
                                    if (node.id == newNode.id) {
                                        newNode
                                    } else {
                                        node
                                    }
                                }
                            ))
                        vm.saveConversationAsync()
                    },
                    onClickSuggestion = { suggestion ->
                        if (!chatInputEnabled) {
                            showInputUnavailable()
                        } else {
                            inputState.editingMessage = null
                            inputState.setMessageText(suggestion)
                        }
                    },
                    onTranslate = { message, locale ->
                        if (!chatInputEnabled) {
                            showInputUnavailable()
                        } else {
                            vm.translateMessage(message, locale)
                        }
                    },
                    onClearTranslation = { message ->
                        vm.clearTranslationField(message.id)
                    },
                    onJumpToMessage = { index ->
                        previewMode = false
                        scope.launch {
                            chatListState.animateScrollToItem(index)
                        }
                    },
                    onToolApproval = { toolCallId, approved, reason ->
                        if (!chatInputEnabled) {
                            showInputUnavailable()
                        } else {
                            vm.handleToolApproval(toolCallId, approved, reason)
                        }
                    },
                    onToolAnswer = { toolCallId, answer ->
                        if (!chatInputEnabled) {
                            showInputUnavailable()
                        } else {
                            vm.handleToolAnswer(toolCallId, answer)
                        }
                    },
                    onToggleFavorite = { node ->
                        vm.toggleMessageFavorite(node)
                    },
                    onConversationSystemPromptChange = { newPrompt ->
                        vm.updateConversation(conversation.copy(customSystemPrompt = newPrompt))
                        vm.saveConversationAsync()
                    },
                )
            },
        )

        if (showFilesSheet && chatInputEnabled) {
            ChatFilesPickerSheet(
                inputState = inputState,
                setting = setting,
                conversation = conversation,
                assistant = assistant,
                vm = vm,
                providerAvailable = chatInputEnabled,
                onDismiss = { showFilesSheet = false },
            )
        }
    }
}

@Composable
private fun ChatFilesPickerSheet(
    inputState: ChatInputState,
    setting: Settings,
    conversation: Conversation,
    assistant: Assistant,
    vm: ChatVM,
    providerAvailable: Boolean,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val toaster = LocalToaster.current
    val filesManager: FilesManager = koinInject()
    var showInjectionSheet by remember { mutableStateOf(false) }
    var showCompressDialog by remember { mutableStateOf(false) }

    fun dismissAll() {
        showInjectionSheet = false
        showCompressDialog = false
        onDismiss()
    }

    val cameraPermission = rememberPermissionState(PermissionCamera)
    PermissionManager(permissionState = cameraPermission)

    var cameraOutputUri by remember { mutableStateOf<Uri?>(null) }
    var cameraOutputFile by remember { mutableStateOf<File?>(null) }
    val (_, launchCameraCrop) = useCropLauncher(
        onCroppedImageReady = { croppedUri ->
            if (providerAvailable) {
                inputState.addImages(filesManager.createChatFilesByContents(listOf(croppedUri)))
            }
            dismissAll()
        },
        onCleanup = {
            cameraOutputFile?.delete()
            cameraOutputFile = null
            cameraOutputUri = null
        }
    )
    val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { captureSuccessful ->
        if (!providerAvailable) {
            cameraOutputFile?.delete()
            cameraOutputFile = null
            cameraOutputUri = null
            dismissAll()
        } else if (captureSuccessful && cameraOutputUri != null) {
            if (setting.displaySetting.skipCropImage) {
                inputState.addImages(filesManager.createChatFilesByContents(listOf(cameraOutputUri!!)))
                cameraOutputFile?.delete()
                cameraOutputFile = null
                cameraOutputUri = null
                dismissAll()
            } else {
                launchCameraCrop(cameraOutputUri!!)
            }
        } else {
            cameraOutputFile?.delete()
            cameraOutputFile = null
            cameraOutputUri = null
        }
    }
    val onLaunchCamera: () -> Unit = {
        if (!providerAvailable) {
            dismissAll()
        } else if (cameraPermission.allRequiredPermissionsGranted) {
            cameraOutputFile = context.cacheDir.resolve("camera_${Uuid.random()}.jpg")
            cameraOutputUri = FileProvider.getUriForFile(
                context, "${context.packageName}.fileprovider", cameraOutputFile!!
            )
            cameraLauncher.launch(cameraOutputUri!!)
        } else {
            cameraPermission.requestPermissions()
        }
    }

    var preCropTempFile by remember { mutableStateOf<File?>(null) }
    val (_, launchImageCrop) = useCropLauncher(
        onCroppedImageReady = { croppedUri ->
            if (providerAvailable) {
                inputState.addImages(filesManager.createChatFilesByContents(listOf(croppedUri)))
            }
            dismissAll()
        },
        onCleanup = {
            preCropTempFile?.delete()
            preCropTempFile = null
        }
    )
    val imagePickerLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { selectedUris ->
            if (!providerAvailable) {
                dismissAll()
            } else if (selectedUris.isNotEmpty()) {
                Log.d("ImagePickButton", "Selected URIs: $selectedUris")
                if (setting.displaySetting.skipCropImage) {
                    inputState.addImages(filesManager.createChatFilesByContents(selectedUris))
                    dismissAll()
                } else if (selectedUris.size == 1) {
                    val tempFile = File(context.appTempFolder, "pick_temp_${System.currentTimeMillis()}.jpg")
                    runCatching {
                        context.contentResolver.openInputStream(selectedUris.first())?.use { input ->
                            tempFile.outputStream().use { output -> input.copyTo(output) }
                        }
                        preCropTempFile = tempFile
                        launchImageCrop(tempFile.toUri())
                    }.onFailure {
                        Log.e("ImagePickButton", "Failed to copy image to temp, falling back", it)
                        launchImageCrop(selectedUris.first())
                    }
                } else {
                    inputState.addImages(filesManager.createChatFilesByContents(selectedUris))
                    dismissAll()
                }
            } else {
                Log.d("ImagePickButton", "No images selected")
            }
        }

    val videoPickerLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { selectedUris ->
            if (!providerAvailable) {
                dismissAll()
            } else if (selectedUris.isNotEmpty()) {
                inputState.addVideos(filesManager.createChatFilesByContents(selectedUris))
                dismissAll()
            }
        }

    val audioPickerLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { selectedUris ->
            if (!providerAvailable) {
                dismissAll()
            } else if (selectedUris.isNotEmpty()) {
                inputState.addAudios(filesManager.createChatFilesByContents(selectedUris))
                dismissAll()
            }
        }

    val filePickerLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (!providerAvailable) {
                dismissAll()
            } else if (uris.isNotEmpty()) {
                val documents = uris.mapNotNull { uri ->
                    val fileName = filesManager.getFileNameFromUri(uri) ?: "file"
                    val mime = filesManager.getFileMimeType(uri) ?: "text/plain"
                    if (isAllowedFileType(fileName, mime)) {
                        val localUri = filesManager.createChatFilesByContents(listOf(uri)).firstOrNull()
                            ?: run {
                                toaster.show(
                                    context.getString(R.string.chat_input_file_read_failed, fileName),
                                    type = ToastType.Error
                                )
                                return@mapNotNull null
                            }
                        UIMessagePart.Document(url = localUri.toString(), fileName = fileName, mime = mime)
                    } else {
                        toaster.show(
                            context.getString(R.string.chat_input_unsupported_file_type, fileName),
                            type = ToastType.Error
                        )
                        null
                    }
                }
                if (documents.isNotEmpty()) {
                    inputState.addFiles(documents)
                    dismissAll()
                }
            }
        }

    val filesSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        sheetState = filesSheetState,
        onDismissRequest = { dismissAll() },
    ) {
        FilesPicker(
            conversation = conversation,
            state = inputState,
            assistant = assistant,
            mcpManager = vm.mcpManager,
            onCompressContext = { additionalPrompt, targetTokens, keepRecentMessages ->
                vm.handleCompressContext(additionalPrompt, targetTokens, keepRecentMessages)
            },
            onUpdateAssistant = {
                vm.updateSettings(
                    setting.copy(
                        assistants = setting.assistants.map { assistant ->
                            if (assistant.id == it.id) {
                                it
                            } else {
                                assistant
                            }
                        }
                    )
                )
            },
            onUpdateConversation = {
                vm.updateConversation(it)
                vm.saveConversationAsync()
            },
            showInjectionSheet = showInjectionSheet,
            onShowInjectionSheetChange = { showInjectionSheet = it },
            showCompressDialog = showCompressDialog,
            onShowCompressDialogChange = { showCompressDialog = it },
            onDismiss = { dismissAll() },
            onTakePic = onLaunchCamera,
            onPickImage = {
                if (providerAvailable) imagePickerLauncher.launch("image/*") else dismissAll()
            },
            onPickVideo = {
                if (providerAvailable) videoPickerLauncher.launch("video/*") else dismissAll()
            },
            onPickAudio = {
                if (providerAvailable) audioPickerLauncher.launch("audio/*") else dismissAll()
            },
            onPickFile = {
                if (providerAvailable) filePickerLauncher.launch(arrayOf("*/*")) else dismissAll()
            },
        )
    }
}

@Composable
private fun TopBar(
    settings: Settings,
    conversation: Conversation,
    drawerState: DrawerState,
    bigScreen: Boolean,
    previewMode: Boolean,
    showNavigationIcon: Boolean,
    showEmbeddedNavigation: Boolean,
    onClickMenu: () -> Unit,
    onNewChat: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenSettings: () -> Unit,
    onUpdateTitle: (String) -> Unit
) {
    val toaster = LocalToaster.current
    val titleState = useEditState<String> {
        onUpdateTitle(it)
    }
    val assistant = settings.getAssistantById(conversation.assistantId) ?: settings.getCurrentAssistant()
    val model = settings.findModelById(assistant.chatModelId ?: settings.chatModelId)
    val provider = model?.findProvider(providers = settings.providers, checkOverwrite = false)
    val editTitleWarning = stringResource(R.string.chat_page_edit_title_warning)

    ChatTopBar(
        title = conversation.title,
        subtitle = if (model != null && provider != null) {
            if (showEmbeddedNavigation) {
                model.displayName
            } else {
                "${assistant.name.ifBlank { stringResource(R.string.assistant_page_default_assistant) }} / ${model.displayName} (${provider.name})"
            }
        } else {
            null
        },
        drawerState = drawerState,
        bigScreen = bigScreen,
        previewMode = previewMode,
        showNavigationIcon = showNavigationIcon,
        embedded = showEmbeddedNavigation,
        onEditTitle = {
            if (conversation.messageNodes.isNotEmpty()) {
                titleState.open(conversation.title)
            } else {
                toaster.show(editTitleWarning, type = ToastType.Warning)
            }
        },
        onTogglePreview = onClickMenu,
        onNewChat = onNewChat,
        onOpenHistory = onOpenHistory,
        onOpenSettings = onOpenSettings,
    )
    titleState.EditStateContent { title, onUpdate ->
        AlertDialog(
            onDismissRequest = {
                titleState.dismiss()
            },
            title = {
                Text(stringResource(R.string.chat_page_edit_title))
            },
            text = {
                OutlinedTextField(
                    value = title,
                    onValueChange = onUpdate,
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        titleState.confirm()
                    }
                ) {
                    Text(stringResource(R.string.chat_page_save))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        titleState.dismiss()
                    }
                ) {
                    Text(stringResource(R.string.chat_page_cancel))
                }
            }
        )
    }
}

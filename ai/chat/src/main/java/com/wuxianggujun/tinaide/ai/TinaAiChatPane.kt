package com.wuxianggujun.tinaide.ai

import android.app.Application
import android.os.Build
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import coil3.ImageLoader
import coil3.annotation.ExperimentalCoilApi
import coil3.compose.setSingletonImageLoaderFactory
import coil3.gif.AnimatedImageDecoder
import coil3.gif.GifDecoder
import coil3.network.cachecontrol.CacheControlCacheStrategy
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import coil3.svg.SvgDecoder
import com.dokar.sonner.Toaster
import com.dokar.sonner.rememberToasterState
import me.rerere.highlight.Highlighter
import me.rerere.highlight.LocalHighlighter
import com.wuxianggujun.tinaide.ai.data.datastore.SettingsStore
import com.wuxianggujun.tinaide.ai.data.db.DatabaseMigrationTracker
import com.wuxianggujun.tinaide.ai.data.db.MigrationState
import com.wuxianggujun.tinaide.ai.data.event.AppEvent
import com.wuxianggujun.tinaide.ai.data.event.AppEventBus
import com.wuxianggujun.tinaide.ai.ui.components.ui.TTSController
import com.wuxianggujun.tinaide.ai.ui.context.LocalASRState
import com.wuxianggujun.tinaide.ai.ui.context.LocalEmbeddedHost
import com.wuxianggujun.tinaide.ai.ui.context.LocalNavController
import com.wuxianggujun.tinaide.ai.ui.context.LocalSettings
import com.wuxianggujun.tinaide.ai.ui.context.LocalSharedTransitionScope
import com.wuxianggujun.tinaide.ai.ui.context.LocalTTSState
import com.wuxianggujun.tinaide.ai.ui.context.LocalToaster
import com.wuxianggujun.tinaide.ai.ui.context.Navigator
import com.wuxianggujun.tinaide.ai.ui.hooks.readBooleanPreference
import com.wuxianggujun.tinaide.ai.ui.hooks.readStringPreference
import com.wuxianggujun.tinaide.ai.ui.hooks.rememberCustomAsrState
import com.wuxianggujun.tinaide.ai.ui.hooks.rememberCustomTtsState
import com.wuxianggujun.tinaide.ai.ui.pages.assistant.AssistantPage
import com.wuxianggujun.tinaide.ai.ui.pages.assistant.detail.AssistantBasicPage
import com.wuxianggujun.tinaide.ai.ui.pages.assistant.detail.AssistantDetailPage
import com.wuxianggujun.tinaide.ai.ui.pages.assistant.detail.AssistantExtensionsPage
import com.wuxianggujun.tinaide.ai.ui.pages.assistant.detail.AssistantLocalToolPage
import com.wuxianggujun.tinaide.ai.ui.pages.assistant.detail.AssistantMcpPage
import com.wuxianggujun.tinaide.ai.ui.pages.assistant.detail.AssistantMemoryPage
import com.wuxianggujun.tinaide.ai.ui.pages.assistant.detail.AssistantPromptPage
import com.wuxianggujun.tinaide.ai.ui.pages.assistant.detail.AssistantRequestPage
import com.wuxianggujun.tinaide.ai.ui.pages.backup.BackupPage
import com.wuxianggujun.tinaide.ai.ui.pages.chat.ChatPage
import com.wuxianggujun.tinaide.ai.ui.pages.debug.DebugPage
import com.wuxianggujun.tinaide.ai.ui.pages.extensions.ExtensionsPage
import com.wuxianggujun.tinaide.ai.ui.pages.extensions.PromptPage
import com.wuxianggujun.tinaide.ai.ui.pages.extensions.QuickMessagesPage
import com.wuxianggujun.tinaide.ai.ui.pages.extensions.skills.SkillDetailPage
import com.wuxianggujun.tinaide.ai.ui.pages.extensions.skills.SkillsPage
import com.wuxianggujun.tinaide.ai.ui.pages.extensions.workspace.WorkspaceDetailPage
import com.wuxianggujun.tinaide.ai.ui.pages.extensions.workspace.WorkspacePage
import com.wuxianggujun.tinaide.ai.ui.pages.extensions.workspace.WorkspaceTerminalPage
import com.wuxianggujun.tinaide.ai.ui.pages.favorite.FavoritePage
import com.wuxianggujun.tinaide.ai.ui.pages.history.HistoryPage
import com.wuxianggujun.tinaide.ai.ui.pages.imggen.ImageGenPage
import com.wuxianggujun.tinaide.ai.ui.pages.diagnostics.LogPage
import com.wuxianggujun.tinaide.ai.ui.pages.search.SearchPage
import com.wuxianggujun.tinaide.ai.ui.pages.setting.SettingFilesPage
import com.wuxianggujun.tinaide.ai.ui.pages.setting.SettingMcpPage
import com.wuxianggujun.tinaide.ai.ui.pages.setting.SettingModelPage
import com.wuxianggujun.tinaide.ai.ui.pages.setting.SettingPage
import com.wuxianggujun.tinaide.ai.ui.pages.setting.SettingPreferencesGeneralPage
import com.wuxianggujun.tinaide.ai.ui.pages.setting.SettingPreferencesNotificationPage
import com.wuxianggujun.tinaide.ai.ui.pages.setting.SettingPreferencesPage
import com.wuxianggujun.tinaide.ai.ui.pages.setting.SettingPreferencesUIPage
import com.wuxianggujun.tinaide.ai.ui.pages.setting.SettingProviderDetailPage
import com.wuxianggujun.tinaide.ai.ui.pages.setting.SettingProviderPage
import com.wuxianggujun.tinaide.ai.ui.pages.setting.SettingSearchDetailPage
import com.wuxianggujun.tinaide.ai.ui.pages.setting.SettingSearchPage
import com.wuxianggujun.tinaide.ai.ui.pages.setting.SettingSpeechPage
import com.wuxianggujun.tinaide.ai.ui.pages.share.handler.ShareHandlerPage
import com.wuxianggujun.tinaide.ai.ui.pages.stats.StatsPage
import com.wuxianggujun.tinaide.ai.ui.pages.translator.TranslatorPage
import com.wuxianggujun.tinaide.ai.ui.pages.webview.WebViewPage
import com.wuxianggujun.tinaide.ai.ui.theme.LocalDarkMode
import com.wuxianggujun.tinaide.ai.ui.theme.TinaAiTheme
import okhttp3.OkHttpClient
import org.koin.compose.koinInject
import kotlin.uuid.Uuid

private const val EMBEDDED_PANE_TAG = "AiPane"

private enum class AiWarmupState {
    Loading,
    Ready,
    Error,
}

@Composable
fun TinaAiChatPane(modifier: Modifier = Modifier) {
    TinaAiPane(modifier) { rememberStartChatScreen() }
}

@Composable
fun TinaAiSettingsPane(
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    TinaAiPane(modifier, onNavigateBack) { Screen.Setting }
}

@OptIn(ExperimentalCoilApi::class)
@Composable
private fun TinaAiPane(
    modifier: Modifier,
    onNavigateBack: (() -> Unit)? = null,
    startScreen: @Composable () -> Screen,
) {
    val context = LocalContext.current
    val application = context.applicationContext as Application
    var retrySignal by remember(application) { mutableStateOf(0) }
    when (rememberAiWarmupState(application, retrySignal)) {
        AiWarmupState.Loading -> {
            AiLoadingPane(modifier)
            return
        }

        AiWarmupState.Error -> {
            AiErrorPane(
                modifier = modifier,
                onRetry = { retrySignal++ }
            )
            return
        }

        AiWarmupState.Ready -> Unit
    }

    val hostColorScheme = MaterialTheme.colorScheme
    val hostTypography = MaterialTheme.typography
    val hostShapes = MaterialTheme.shapes
    val hostDarkMode = hostColorScheme.background.luminance() < 0.5f

    TinaAiTheme(
        colorScheme = hostColorScheme,
        darkMode = hostDarkMode,
        typography = hostTypography,
        shapes = hostShapes,
        syncSystemBars = false,
    ) {
        val okHttpClient = koinInject<OkHttpClient>()
        AiImageLoader(okHttpClient)
        AiNavigation(
            startScreen = startScreen(),
            highlighter = koinInject(),
            settingsStore = koinInject(),
            modifier = modifier,
            handleSystemBack = onNavigateBack != null,
            onRootBack = onNavigateBack ?: {},
        )
    }
}

@Composable
private fun rememberAiWarmupState(
    application: Application,
    retrySignal: Int,
): AiWarmupState {
    var state by remember(application) {
        mutableStateOf(
            if (AiWarmup.isWarmedUp) {
                AiWarmupState.Ready
            } else {
                AiWarmupState.Loading
            }
        )
    }

    LaunchedEffect(application, retrySignal) {
        if (AiWarmup.isWarmedUp) {
            state = AiWarmupState.Ready
            return@LaunchedEffect
        }
        state = AiWarmupState.Loading
        val result = runCatching {
            AiWarmup.warmup(application)
        }
        result.onFailure { error ->
            Log.w(EMBEDDED_PANE_TAG, "AI warmup failed", error)
        }
        state = if (result.isSuccess && AiWarmup.isWarmedUp) {
            AiWarmupState.Ready
        } else {
            AiWarmupState.Error
        }
    }
    return state
}

@Composable
private fun AiLoadingPane(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.Center
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(28.dp),
            strokeWidth = 2.dp,
            color = MaterialTheme.colorScheme.primary
        )
    }
}

@Composable
private fun AiErrorPane(
    modifier: Modifier = Modifier,
    onRetry: () -> Unit,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(R.string.tina_ai_init_failed),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground
            )
            Button(onClick = onRetry) {
                Text(text = stringResource(R.string.tina_ai_retry))
            }
        }
    }
}

@Composable
private fun rememberStartChatScreen(): Screen.Chat {
    val context = LocalContext.current
    return remember {
        Screen.Chat(
            id = if (context.readBooleanPreference("create_new_conversation_on_start", true)) {
                Uuid.random().toString()
            } else {
                context.readStringPreference(
                    "lastConversationId",
                    Uuid.random().toString()
                ) ?: Uuid.random().toString()
            }
        )
    }
}

@OptIn(ExperimentalCoilApi::class)
@Composable
internal fun AiImageLoader(okHttpClient: OkHttpClient) {
    setSingletonImageLoaderFactory { context ->
        ImageLoader.Builder(context)
            .crossfade(true)
            .components {
                add(
                    OkHttpNetworkFetcherFactory(
                        callFactory = { okHttpClient },
                        cacheStrategy = { CacheControlCacheStrategy() },
                    )
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    add(AnimatedImageDecoder.Factory())
                } else {
                    add(GifDecoder.Factory())
                }
                add(SvgDecoder.Factory(scaleToDensity = true))
            }
            .build()
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun AiNavigation(
    startScreen: Screen,
    highlighter: Highlighter,
    settingsStore: SettingsStore,
    modifier: Modifier = Modifier,
    handleSystemBack: Boolean = false,
    onRootBack: () -> Unit = {},
) {
    val toastState = rememberToasterState()
    val settings by settingsStore.settingsFlow.collectAsStateWithLifecycle()
    if (settings.init) {
        AiLoadingPane(modifier)
        return
    }
    val tts = rememberCustomTtsState()
    val asr = rememberCustomAsrState()
    val eventBus = koinInject<AppEventBus>()
    LaunchedEffect(tts) {
        eventBus.events.collect { event ->
            when (event) {
                is AppEvent.Speak -> tts.speak(event.text)
            }
        }
    }
    val migrationState by DatabaseMigrationTracker.state.collectAsStateWithLifecycle()

    val backStack = rememberNavBackStack(startScreen)
    if (handleSystemBack) {
        BackHandler {
            if (backStack.size > 1) {
                backStack.removeLastOrNull()
            } else {
                onRootBack()
            }
        }
    }

    SharedTransitionLayout(modifier = modifier) {
        CompositionLocalProvider(
            LocalEmbeddedHost provides true,
            LocalNavController provides Navigator(backStack, onRootBack),
            LocalSharedTransitionScope provides this,
            LocalSettings provides settings,
            LocalHighlighter provides highlighter,
            LocalToaster provides toastState,
            LocalTTSState provides tts,
            LocalASRState provides asr,
        ) {
            Toaster(
                state = toastState,
                darkTheme = LocalDarkMode.current,
                richColors = true,
                alignment = Alignment.TopCenter,
                showCloseButton = true,
            )
            TTSController()
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .semantics { testTagsAsResourceId = true }
                    .background(MaterialTheme.colorScheme.background)
            ) {
                NavDisplay(
                    backStack = backStack,
                    entryDecorators = listOf(
                        rememberSaveableStateHolderNavEntryDecorator(),
                        rememberViewModelStoreNavEntryDecorator(),
                    ),
                    modifier = Modifier.fillMaxSize(),
                    onBack = {
                        if (backStack.size > 1) {
                            backStack.removeLastOrNull()
                        } else {
                            onRootBack()
                        }
                    },
                    transitionSpec = {
                        if (backStack.size == 1) {
                            fadeIn() togetherWith fadeOut()
                        } else {
                            slideInHorizontally { it } togetherWith
                                slideOutHorizontally { -it / 2 } + scaleOut(targetScale = 0.7f) + fadeOut()
                        }
                    },
                    popTransitionSpec = {
                        slideInHorizontally { -it / 2 } + scaleIn(initialScale = 0.7f) + fadeIn() togetherWith
                            slideOutHorizontally { it }
                    },
                    predictivePopTransitionSpec = {
                        slideInHorizontally { -it / 2 } + scaleIn(initialScale = 0.7f) + fadeIn() togetherWith
                            slideOutHorizontally { it }
                    },
                    entryProvider = entryProvider {
                        entry<Screen.Chat>(
                            metadata = NavDisplay.transitionSpec { fadeIn() togetherWith fadeOut() }
                                + NavDisplay.popTransitionSpec { fadeIn() togetherWith fadeOut() }
                        ) { key ->
                            ChatPage(
                                id = Uuid.parse(key.id),
                                text = key.text,
                                files = key.files.map { it.toUri() },
                                nodeId = key.nodeId?.let { Uuid.parse(it) }
                            )
                        }

                        entry<Screen.ShareHandler> { key ->
                            ShareHandlerPage(
                                text = key.text,
                                image = key.streamUri
                            )
                        }

                        entry<Screen.History> {
                            HistoryPage()
                        }

                        entry<Screen.Favorite> {
                            FavoritePage()
                        }

                        entry<Screen.Assistant> {
                            AssistantPage()
                        }

                        entry<Screen.AssistantDetail> { key ->
                            AssistantDetailPage(key.id)
                        }

                        entry<Screen.AssistantBasic> { key ->
                            AssistantBasicPage(key.id)
                        }

                        entry<Screen.AssistantPrompt> { key ->
                            AssistantPromptPage(key.id)
                        }

                        entry<Screen.AssistantMemory> { key ->
                            AssistantMemoryPage(key.id)
                        }

                        entry<Screen.AssistantRequest> { key ->
                            AssistantRequestPage(key.id)
                        }

                        entry<Screen.AssistantMcp> { key ->
                            AssistantMcpPage(key.id)
                        }

                        entry<Screen.AssistantLocalTool> { key ->
                            AssistantLocalToolPage(key.id)
                        }

                        entry<Screen.AssistantInjections> { key ->
                            AssistantExtensionsPage(key.id)
                        }

                        entry<Screen.Translator> {
                            TranslatorPage()
                        }

                        entry<Screen.Setting> {
                            SettingPage()
                        }

                        entry<Screen.Backup> {
                            BackupPage()
                        }

                        entry<Screen.ImageGen> {
                            ImageGenPage()
                        }

                        entry<Screen.WebView> { key ->
                            WebViewPage(key.url, key.content)
                        }

                        entry<Screen.SettingPreferences> {
                            SettingPreferencesPage()
                        }

                        entry<Screen.SettingPreferencesNotification> {
                            SettingPreferencesNotificationPage()
                        }

                        entry<Screen.SettingPreferencesGeneral> {
                            SettingPreferencesGeneralPage()
                        }

                        entry<Screen.SettingPreferencesUI> {
                            SettingPreferencesUIPage()
                        }

                        entry<Screen.SettingProvider> {
                            SettingProviderPage()
                        }

                        entry<Screen.SettingProviderDetail> { key ->
                            val id = Uuid.parse(key.providerId)
                            SettingProviderDetailPage(id = id)
                        }

                        entry<Screen.SettingModels> {
                            SettingModelPage()
                        }

                        entry<Screen.SettingSearch> {
                            SettingSearchPage()
                        }

                        entry<Screen.SettingSearchDetail> { key ->
                            val id = Uuid.parse(key.serviceId)
                            SettingSearchDetailPage(id)
                        }

                        entry<Screen.SettingSpeech> {
                            SettingSpeechPage()
                        }

                        entry<Screen.SettingMcp> {
                            SettingMcpPage()
                        }

                        entry<Screen.SettingFiles> {
                            SettingFilesPage()
                        }

                        entry<Screen.Debug> {
                            DebugPage()
                        }

                        entry<Screen.Log> {
                            LogPage()
                        }

                        entry<Screen.Extensions> {
                            ExtensionsPage()
                        }

                        entry<Screen.QuickMessages> {
                            QuickMessagesPage()
                        }

                        entry<Screen.Prompts> {
                            PromptPage()
                        }

                        entry<Screen.Skills> {
                            SkillsPage()
                        }

                        entry<Screen.Workspaces> {
                            WorkspacePage()
                        }

                        entry<Screen.WorkspaceDetail> { key ->
                            WorkspaceDetailPage(key.id)
                        }

                        entry<Screen.WorkspaceTerminal> { key ->
                            WorkspaceTerminalPage(key.id)
                        }

                        entry<Screen.SkillDetail> { key ->
                            SkillDetailPage(skillName = key.skillName)
                        }

                        entry<Screen.MessageSearch> {
                            SearchPage()
                        }

                        entry<Screen.Stats> {
                            StatsPage()
                        }
                    }
                )
                AnimatedVisibility(
                    visible = migrationState is MigrationState.Migrating,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier.fillMaxSize()
                ) {
                    val state = migrationState as? MigrationState.Migrating
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.95f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            CircularProgressIndicator()
                            Text(
                                text = stringResource(R.string.db_migrating),
                                style = MaterialTheme.typography.bodyLarge
                            )
                            if (state != null) {
                                Text(
                                    text = "v${state.from} -> v${state.to}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

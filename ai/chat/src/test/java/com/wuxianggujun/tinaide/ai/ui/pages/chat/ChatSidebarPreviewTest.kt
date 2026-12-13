package com.wuxianggujun.tinaide.ai.ui.pages.chat

import android.app.Application
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.room.Room
import com.dokar.sonner.rememberToasterState
import dev.chrisbanes.haze.rememberHazeState
import java.io.File
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import me.rerere.asr.ASRState
import com.wuxianggujun.tinaide.ai.AppScope
import com.wuxianggujun.tinaide.ai.Screen
import com.wuxianggujun.tinaide.ai.data.datastore.Settings
import com.wuxianggujun.tinaide.ai.data.datastore.getCurrentAssistant
import com.wuxianggujun.tinaide.ai.data.db.AppDatabase
import com.wuxianggujun.tinaide.ai.data.files.FilesManager
import com.wuxianggujun.tinaide.ai.data.model.Conversation
import com.wuxianggujun.tinaide.ai.data.repository.FilesRepository
import com.wuxianggujun.tinaide.ai.ui.components.ai.ChatInput
import com.wuxianggujun.tinaide.ai.ui.context.LocalASRState
import com.wuxianggujun.tinaide.ai.ui.context.LocalEmbeddedHost
import com.wuxianggujun.tinaide.ai.ui.context.LocalNavController
import com.wuxianggujun.tinaide.ai.ui.context.LocalSettings
import com.wuxianggujun.tinaide.ai.ui.context.LocalToaster
import com.wuxianggujun.tinaide.ai.ui.context.Navigator
import com.wuxianggujun.tinaide.ai.ui.hooks.ChatInputState
import com.wuxianggujun.tinaide.ai.ui.hooks.CustomAsrState
import com.wuxianggujun.tinaide.ai.ui.theme.TinaAiTheme
import com.wuxianggujun.tinaide.ai.utils.SoundEffectPlayer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Renders production chat components with empty test data; no model requests or device access. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "zh-rCN-w800dp-h900dp", manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatSidebarPreviewTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var database: AppDatabase
    private lateinit var appScope: AppScope
    private lateinit var sounds: SoundEffectPlayer

    @Before
    fun createLocalDependencies() {
        val context = RuntimeEnvironment.getApplication()
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        appScope = AppScope()
        sounds = SoundEffectPlayer(context)
        val filesManager = FilesManager(context, FilesRepository(database.managedFileDao()), appScope)
        startKoin { modules(module {
            single { sounds }
            single { filesManager }
        }) }
    }

    @After
    fun releaseLocalDependencies() {
        stopKoin()
        sounds.release()
        appScope.cancel()
        database.close()
    }

    @Test
    fun renderSidebarBeforeProviderConfiguration() {
        lateinit var hostView: View
        var configured = 0
        compose.setContent {
            hostView = LocalView.current
            val settings = remember { Settings(providers = emptyList()) }
            val assistant = settings.getCurrentAssistant()
            val conversation = remember { Conversation.ofId(kotlin.uuid.Uuid.random(), assistant.id) }
            val hazeState = rememberHazeState()
            val asr = remember { object : CustomAsrState {
                override val state: StateFlow<ASRState> = MutableStateFlow(ASRState())
                override fun start(onTranscriptChange: (String) -> Unit) = Unit
                override fun stop() = Unit
                override fun cleanup() = Unit
            } }
            TinaAiTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFF03DAC6),
                    background = Color(0xFF121212),
                    surface = Color(0xFF121212),
                ),
                darkMode = true,
                syncSystemBars = false,
            ) {
                CompositionLocalProvider(
                    LocalEmbeddedHost provides true,
                    LocalSettings provides settings,
                    LocalASRState provides asr,
                    LocalToaster provides rememberToasterState(),
                    LocalNavController provides remember { Navigator(mutableListOf(Screen.Chat(conversation.id.toString()))) },
                ) {
                    Surface(color = MaterialTheme.colorScheme.background) {
                        ChatPageLayout(
                            modifier = Modifier.size(300.dp, 600.dp).testTag("sidebar-preview"),
                            setupRequired = true,
                            hasMessages = false,
                            setupContent = { compact ->
                                ChatProviderSetup(
                                    needsProviderConfiguration = true,
                                    providers = emptyList(),
                                    onConfigureProvider = { configured++ },
                                    onSelectModel = {},
                                    compact = compact,
                                )
                            },
                            topBar = {
                                ChatTopBar(
                                    title = "",
                                    subtitle = null,
                                    drawerState = rememberDrawerState(DrawerValue.Closed),
                                    bigScreen = false,
                                    previewMode = false,
                                    showNavigationIcon = false,
                                    embedded = true,
                                    onEditTitle = {},
                                    onTogglePreview = {},
                                    onNewChat = {},
                                    onOpenHistory = {},
                                    onOpenSettings = {},
                                )
                            },
                            inputBar = {
                                ChatInput(
                                    state = remember { ChatInputState() },
                                    loading = false,
                                    settings = settings,
                                    assistant = assistant,
                                    chatModel = null,
                                    providerAvailable = false,
                                    hazeState = hazeState,
                                    enableSearch = false,
                                    onToggleSearch = {},
                                    onUpdateChatModel = {},
                                    onUpdateAssistant = {},
                                    onUpdateSearchService = {},
                                    onMoreClick = {},
                                    onCancelClick = {},
                                    onSendClick = {},
                                    onLongSendClick = {},
                                )
                            },
                            messages = { padding ->
                                ChatList(
                                    innerPadding = padding,
                                    conversation = conversation,
                                    state = rememberLazyListState(),
                                    loading = false,
                                    previewMode = false,
                                    settings = settings,
                                    hazeState = hazeState,
                                )
                            },
                        )
                    }
                }
            }
        }
        compose.onNodeWithTag("chat_input").assertDoesNotExist()
        compose.onNodeWithText("配置 AI 助手").assertIsDisplayed()
        compose.onNodeWithTag("chat_setup_action").assertIsDisplayed().performClick()
        assertEquals(1, configured)
        val viewport = compose.onNodeWithTag("chat_setup_viewport").fetchSemanticsNode().boundsInRoot
        val setup = compose.onNodeWithTag("chat_provider_setup").fetchSemanticsNode().boundsInRoot
        assertEquals(viewport.center.x, setup.center.x, 1f)
        assertEquals(viewport.center.y, setup.center.y, 1f)
        val output = File("build/reports/embedded-ui/chat-sidebar-unconfigured-zh.png")
        val bounds = compose.onNodeWithTag("sidebar-preview").fetchSemanticsNode().boundsInRoot
        compose.runOnIdle {
            saveChatComponentScreenshot(hostView, bounds, output)
        }
    }

    @Test
    fun shortLandscapePaneKeepsConfigurationActionVisible() {
        compose.setContent {
            MaterialTheme {
                ChatPageLayout(
                    modifier = Modifier.size(300.dp, 220.dp),
                    setupRequired = true,
                    hasMessages = false,
                    topBar = { Box(Modifier.fillMaxWidth().height(56.dp)) },
                    inputBar = { Text("input", Modifier.testTag("input")) },
                    messages = { Text("messages") },
                    setupContent = { compact ->
                        ChatProviderSetup(true, emptyList(), {}, {}, compact)
                    },
                )
            }
        }
        compose.onNodeWithTag("input").assertDoesNotExist()
        compose.onNodeWithTag("chat_setup_action").assertIsDisplayed()
        val viewport = compose.onNodeWithTag("chat_setup_viewport").fetchSemanticsNode().boundsInRoot
        val action = compose.onNodeWithTag("chat_setup_action").fetchSemanticsNode().boundsInRoot
        assertTrue(action.top >= viewport.top)
        assertTrue(action.bottom <= viewport.bottom)
    }

    @Test
    fun existingMessagesStayVisibleAndSetupTransitionsBackToInputWithoutLosingDraft() {
        val needsSetup = mutableStateOf(true)
        val input = ChatInputState().apply { setMessageText("unsent draft") }
        compose.setContent {
            MaterialTheme {
                ChatPageLayout(
                    modifier = Modifier.size(300.dp, 600.dp),
                    setupRequired = needsSetup.value,
                    hasMessages = true,
                    topBar = {},
                    inputBar = { Text(input.textContent.text.toString(), Modifier.testTag("draft")) },
                    messages = { Text("Existing conversation", Modifier.testTag("messages")) },
                    setupContent = { compact ->
                        ChatProviderSetup(true, emptyList(), {}, {}, compact)
                    },
                )
            }
        }
        compose.onNodeWithTag("messages").assertIsDisplayed()
        compose.onNodeWithTag("chat_setup_action").assertIsDisplayed()
        val viewport = compose.onNodeWithTag("chat_setup_viewport").fetchSemanticsNode().boundsInRoot
        val setup = compose.onNodeWithTag("chat_provider_setup").fetchSemanticsNode().boundsInRoot
        assertEquals(viewport.center.x, setup.center.x, 1f)
        assertEquals(viewport.center.y, setup.center.y, 1f)
        compose.onNodeWithTag("draft").assertDoesNotExist()
        compose.runOnIdle { needsSetup.value = false }
        compose.onNodeWithTag("chat_provider_setup").assertDoesNotExist()
        compose.onNodeWithText("unsent draft").assertIsDisplayed()
        compose.onNodeWithTag("messages").assertIsDisplayed()
    }
}

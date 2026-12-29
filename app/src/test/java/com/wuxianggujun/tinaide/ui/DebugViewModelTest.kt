package com.wuxianggujun.tinaide.ui

import android.app.Application
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.google.common.truth.Truth.assertThat
import com.wuxianggujun.tinaide.core.config.IConfigManager
import com.wuxianggujun.tinaide.core.debug.BreakpointStore
import com.wuxianggujun.tinaide.core.debug.DebugEvent
import com.wuxianggujun.tinaide.core.debug.DebugRefreshStatus
import com.wuxianggujun.tinaide.core.debug.DebugSessionService
import com.wuxianggujun.tinaide.core.debug.DebugState
import com.wuxianggujun.tinaide.core.debug.PauseReason
import com.wuxianggujun.tinaide.core.debug.RuntimeBreakpoints
import com.wuxianggujun.tinaide.core.debug.StackFrame
import com.wuxianggujun.tinaide.core.debug.Variable
import com.wuxianggujun.tinaide.core.debug.WatchExpression
import com.wuxianggujun.tinaide.core.i18n.AppStrings
import com.wuxianggujun.tinaide.file.IProjectContext
import com.wuxianggujun.tinaide.file.Project
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], manifest = Config.NONE)
@OptIn(ExperimentalCoroutinesApi::class)
class DebugViewModelTest {
    private val scheduler = TestCoroutineScheduler()
    private val mainDispatcher = StandardTestDispatcher(scheduler)
    private lateinit var application: Application
    private lateinit var store: ViewModelStore
    private lateinit var service: DebugSessionService
    private lateinit var state: MutableStateFlow<DebugState>
    private lateinit var events: MutableSharedFlow<DebugEvent>

    @Before
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
        application = RuntimeEnvironment.getApplication()
        AppStrings.initialize(application)
        store = ViewModelStore()
        state = MutableStateFlow(DebugState.Idle)
        events = MutableSharedFlow(extraBufferCapacity = 16)
        service = mockk(relaxed = true)
        every { service.state } returns state
        var selectionId = 0L
        every { service.requestVariables(any(), any()) } answers { ++selectionId }
        every { service.events } returns events
        every { service.refreshStatus } returns MutableStateFlow(DebugRefreshStatus.IDLE)
        every { service.pauseRequestTimedOut } returns MutableStateFlow(false)
        every { service.breakpointSyncPending } returns MutableStateFlow(false)
        every { service.variables } returns MutableStateFlow(emptyList<Variable>())
        every { service.topFrame } returns MutableStateFlow(true)
        every { service.runtimeBreakpoints } returns MutableStateFlow(RuntimeBreakpoints())
        every { service.callStack } returns MutableStateFlow(emptyList<StackFrame>())
        every { service.inputSession } returns MutableStateFlow<String?>(null)
        every { service.watches } returns MutableStateFlow(emptyList<WatchExpression>())
    }

    @After
    fun tearDown() {
        store.clear()
        scheduler.advanceUntilIdle()
        Dispatchers.resetMain()
    }

    @Test
    fun equivalentPauseRefreshKeepsCurrentPauseAndShowsEvaluationResult() {
        val viewModel = createViewModel()
        val paused = startPaused("session", stopId = 7)
        val response = CompletableDeferred<Result<String>>()
        coEvery { service.evaluate("answer", any()) } coAnswers { response.await() }

        assertThat(viewModel.isCurrentPause(paused)).isTrue()
        assertThat(viewModel.evaluate("  answer  ")).isTrue()
        assertThat(viewModel.evaluating.value).isTrue()
        scheduler.runCurrent()

        val refreshed = paused.copy(stopDetail = "refreshed")
        state.value = refreshed
        scheduler.runCurrent()
        assertThat(viewModel.isCurrentPause(paused)).isTrue()
        assertThat(viewModel.isCurrentPause(refreshed)).isTrue()

        response.complete(Result.success("(int) 42"))
        scheduler.runCurrent()

        assertThat(viewModel.evaluating.value).isFalse()
        assertThat(viewModel.consoleText()).contains("> answer")
        assertThat(viewModel.consoleText()).contains("→ (int) 42")
        coVerify(exactly = 1) { service.evaluate("answer", any()) }
    }

    @Test
    fun sourceNavigationRequiresTheConfirmedFrameEvenOnTheSameThread() {
        val viewModel = createViewModel()
        val top = startPaused("frames", stopId = 7)
        val caller = top.copy(frameId = 1)

        assertThat(viewModel.isCurrentPause(caller)).isFalse()
        state.value = caller
        assertThat(viewModel.isCurrentPause(caller)).isTrue()
        assertThat(viewModel.isCurrentPause(top)).isFalse()
    }

    @Test
    fun navigationWaitsForFrameConfirmationAndSurvivesASelectionRetry() = runTest(mainDispatcher) {
        val status = MutableStateFlow(DebugRefreshStatus.REFRESHING)
        every { service.refreshStatus } returns status
        val viewModel = createViewModel()
        val top = startPaused("retry", stopId = 7)
        val caller = top.copy(frameId = 1)
        val navigation = async { viewModel.selectFrameForNavigation(caller) }
        runCurrent()
        verify(exactly = 1) { service.requestVariables(1, caller) }
        assertThat(navigation.isCompleted).isFalse()

        status.value = DebugRefreshStatus.FAILED
        state.value = top.copy(stopDetail = "refreshed")
        runCurrent()
        assertThat(navigation.isCompleted).isFalse()

        viewModel.retryPausedRefresh()
        status.value = DebugRefreshStatus.REFRESHING
        state.value = caller.copy(frameSelectionId = 1)
        assertThat(navigation.await()).isTrue()
        verify(exactly = 1) { service.retryPausedRefresh() }
        verify(exactly = 1) { service.requestVariables(1, caller) }
    }

    @Test
    fun navigationAbandonsAnotherThreadAndRejectsStaleClicks() = runTest(mainDispatcher) {
        val viewModel = createViewModel()
        val caller = startPaused("threads", stopId = 8).copy(frameId = 1)
        val navigation = async { viewModel.selectFrameForNavigation(caller) }
        runCurrent()
        state.value = caller.copy(threadId = 2)
        assertThat(navigation.await()).isFalse()
        assertThat(viewModel.selectFrameForNavigation(caller)).isFalse()
        verify(exactly = 1) { service.requestVariables(1, caller) }
    }

    @Test
    fun returningToTheTopFrameWaitsForTheLastClickEvenWhenTheFrameNumberMatches() = runTest(mainDispatcher) {
        val viewModel = createViewModel()
        val top = startPaused("rapid", stopId = 9)
        val pending = async { viewModel.selectFrameForNavigation(top.copy(frameId = 1)) }
        runCurrent()
        pending.cancel()
        val back = async { viewModel.selectFrameForNavigation(top) }
        runCurrent()
        assertThat(pending.isCancelled).isTrue()
        assertThat(back.isCompleted).isFalse()
        state.value = top.copy(frameId = 1, frameSelectionId = 1)
        runCurrent()
        assertThat(back.isCompleted).isFalse()
        state.value = top.copy(frameSelectionId = 2)
        assertThat(back.await()).isTrue()
    }

    @Test
    fun newerConfirmationForSameFrameCannotCompleteAnOlderNavigation() = runTest(mainDispatcher) {
        val viewModel = createViewModel()
        val caller = startPaused("superseded", stopId = 9).copy(frameId = 1)
        val navigation = async { viewModel.selectFrameForNavigation(caller) }
        runCurrent()
        state.value = caller.copy(frameSelectionId = 2)
        assertThat(navigation.await()).isFalse()
    }

    @Test
    fun resumingAbandonsPendingFrameNavigation() = runTest(mainDispatcher) {
        val viewModel = createViewModel()
        val caller = startPaused("resume", stopId = 10).copy(frameId = 1)
        val navigation = async { viewModel.selectFrameForNavigation(caller) }
        runCurrent()
        state.value = DebugState.Running(caller.sessionId)
        assertThat(navigation.await()).isFalse()
        state.value = caller.copy(stopId = 11)
        assertThat(viewModel.isCurrentPause(caller)).isFalse()
    }

    @Test
    fun arrayPageFailureAllowsRetryAndLateResultDoesNotReachAnotherFrame() {
        val viewModel = createViewModel()
        val pause = startPaused("page", stopId = 4)
        val array = Variable("items", "", "int[50]")
        val results = mutableListOf<Boolean>()
        coEvery { service.readArrayPage(array, 24, pause) } returns false
        viewModel.requestArrayPage(array, 24, pause) { results += it }
        scheduler.runCurrent()
        assertThat(results).containsExactly(false)
        val delayed = CompletableDeferred<Boolean>()
        coEvery { service.readArrayPage(array, 24, pause) } coAnswers { delayed.await() }
        viewModel.requestArrayPage(array, 24, pause) { results += it }
        scheduler.runCurrent()
        state.value = pause.copy(frameId = 1)
        delayed.complete(true)
        scheduler.runCurrent()
        assertThat(results).containsExactly(false)
        coVerify(exactly = 2) { service.readArrayPage(array, 24, pause) }
    }

    @Test
    fun responseFromEndedSessionNeverReachesNewConsole() {
        val viewModel = createViewModel()
        startPaused("first", stopId = 1)
        val response = CompletableDeferred<Result<String>>()
        coEvery { service.evaluate("answer", any()) } coAnswers { response.await() }
        assertThat(viewModel.evaluate("answer")).isTrue()
        scheduler.runCurrent()

        state.value = DebugState.Starting("second", "/main", "main")
        events.tryEmit(DebugEvent.SessionStarting("second"))
        scheduler.runCurrent()
        state.value = DebugState.Paused(sessionId = "second", reason = PauseReason.ENTRY, stopId = 2)
        events.tryEmit(DebugEvent.Error("late failure", "first"))
        events.tryEmit(DebugEvent.Error("current failure", "second"))
        scheduler.runCurrent()

        response.complete(Result.success("(int) 42"))
        scheduler.runCurrent()

        assertThat(viewModel.evaluating.value).isFalse()
        assertThat(viewModel.consoleText()).doesNotContain("> answer")
        assertThat(viewModel.consoleText()).doesNotContain("→ (int) 42")
        assertThat(viewModel.consoleText()).doesNotContain("late failure")
        assertThat(viewModel.consoleText()).contains("current failure")
    }

    @Test
    fun responseFromResumedStopIsDropped() {
        val viewModel = createViewModel()
        val paused = startPaused("session", stopId = 3)
        val response = CompletableDeferred<Result<String>>()
        coEvery { service.evaluate("x", any()) } coAnswers { response.await() }
        assertThat(viewModel.evaluate("x")).isTrue()
        scheduler.runCurrent()

        state.value = DebugState.Running("session", canPause = true)
        scheduler.runCurrent()
        state.value = paused.copy(stopId = 4)
        scheduler.runCurrent()
        response.complete(Result.success("(int) 1"))
        scheduler.runCurrent()

        assertThat(viewModel.isCurrentPause(paused)).isFalse()
        assertThat(viewModel.evaluating.value).isFalse()
        assertThat(viewModel.consoleText()).doesNotContain("> x")
        assertThat(viewModel.consoleText()).doesNotContain("→ (int) 1")
    }

    @Test
    fun changingFrameDropsOldReplyAndUnblocksNewEvaluation() {
        val viewModel = createViewModel()
        val first = startPaused("session", stopId = 2)
        val old = CompletableDeferred<Result<String>>()
        val next = CompletableDeferred<Result<String>>()
        val second = first.copy(frameId = 1)
        coEvery { service.evaluate("x", first) } coAnswers { old.await() }
        coEvery { service.evaluate("x", second) } coAnswers { next.await() }
        var stale: Result<String>? = null
        assertThat(viewModel.evaluate("x", first) { stale = it }).isTrue()
        scheduler.runCurrent()
        state.value = second
        scheduler.runCurrent()
        assertThat(viewModel.evaluate("x", first)).isFalse()
        var current: Result<String>? = null
        assertThat(viewModel.evaluate("x", second) { current = it }).isTrue()
        scheduler.runCurrent()
        old.complete(Result.success("obsolete"))
        scheduler.runCurrent()
        assertThat(viewModel.evaluating.value).isTrue()
        next.complete(Result.success("current"))
        scheduler.runCurrent()
        assertThat(viewModel.consoleText()).doesNotContain("obsolete")
        assertThat(viewModel.consoleText()).contains("→ current")
        assertThat(stale).isNull()
        assertThat(current?.getOrNull()).isEqualTo("current")
        assertThat(viewModel.evaluating.value).isFalse()
    }

    @Test
    fun returningToTheSameFrameDoesNotReviveAnAbandonedRequest() {
        val viewModel = createViewModel()
        val frame = startPaused("session", stopId = 2)
        val response = CompletableDeferred<Result<String>>()
        coEvery { service.evaluate("p", any()) } coAnswers { response.await() }
        var delivered = false
        assertThat(viewModel.evaluate("p", frame) { delivered = true }).isTrue()
        scheduler.runCurrent()
        state.value = frame.copy(frameId = 1)
        scheduler.runCurrent()
        state.value = frame.copy()
        scheduler.runCurrent()
        response.complete(Result.success("obsolete pointer"))
        scheduler.runCurrent()

        assertThat(delivered).isFalse()
        assertThat(viewModel.consoleText()).doesNotContain("obsolete pointer")
        assertThat(viewModel.evaluating.value).isFalse()
    }

    @Test
    fun rejectsInvalidBusyAndNonPausedRequests() {
        val viewModel = createViewModel()
        assertThat(viewModel.evaluate("answer")).isFalse()

        startPaused("session", stopId = 5)
        assertThat(viewModel.evaluate("  ")).isFalse()
        assertThat(viewModel.evaluate("bad`value")).isFalse()
        assertThat(viewModel.evaluate("x".repeat(513))).isFalse()
        coVerify(exactly = 0) { service.evaluate(any(), any()) }

        val response = CompletableDeferred<Result<String>>()
        coEvery { service.evaluate("answer", any()) } coAnswers { response.await() }
        assertThat(viewModel.evaluate("answer")).isTrue()
        assertThat(viewModel.evaluate("other")).isFalse()
        scheduler.runCurrent()
        assertThat(viewModel.evaluate("other")).isFalse()

        response.complete(Result.success("(int) 42"))
        scheduler.runCurrent()
        assertThat(viewModel.evaluating.value).isFalse()

        state.value = DebugState.Running("session", canPause = true)
        scheduler.runCurrent()
        assertThat(viewModel.evaluate("answer")).isFalse()
    }

    @Test
    fun evaluationFailureIsShownInConsole() {
        val viewModel = createViewModel()
        startPaused("session", stopId = 9)
        coEvery { service.evaluate("missing", any()) } returns
            Result.failure(IllegalStateException("error: undeclared identifier"))

        var failure: Throwable? = null
        assertThat(viewModel.evaluate("missing") { failure = it.exceptionOrNull() }).isTrue()
        scheduler.runCurrent()

        assertThat(viewModel.consoleText()).contains("> missing")
        assertThat(viewModel.consoleText()).contains("error: undeclared identifier")
        assertThat(failure?.message).isEqualTo("error: undeclared identifier")
        assertThat(viewModel.evaluating.value).isFalse()
    }

    private fun createViewModel(): DebugViewModel {
        val projectContext = mockk<IProjectContext>(relaxed = true)
        every { projectContext.currentProjectFlow } returns MutableStateFlow<Project?>(null)
        every { projectContext.getCurrentProject() } returns null
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = DebugViewModel(
                application = application,
                breakpointStore = BreakpointStore(),
                projectContext = projectContext,
                configManager = mockk<IConfigManager>(relaxed = true),
                debugSessionService = service,
            ) as T
        }
        return ViewModelProvider(store, factory)[DebugViewModel::class.java].also { scheduler.runCurrent() }
    }

    private fun startPaused(sessionId: String, stopId: Long): DebugState.Paused {
        state.value = DebugState.Starting(sessionId, "/main", "main")
        events.tryEmit(DebugEvent.SessionStarting(sessionId))
        scheduler.runCurrent()
        val paused = DebugState.Paused(
            sessionId = sessionId,
            reason = PauseReason.BREAKPOINT,
            stopId = stopId,
        )
        state.value = paused
        scheduler.runCurrent()
        return paused
    }

    private fun DebugViewModel.consoleText(): String =
        console.state.textBuffer.let { it.substring(0, it.length) }
}

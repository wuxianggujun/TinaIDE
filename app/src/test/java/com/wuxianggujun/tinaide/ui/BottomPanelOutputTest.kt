package com.wuxianggujun.tinaide.ui

import android.app.Application
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.google.common.truth.Truth.assertThat
import com.wuxianggujun.tinaide.output.IOutputManager.OutputChannel
import com.wuxianggujun.tinaide.output.OutputManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE, application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class BottomPanelOutputTest {
    private val mainScheduler = TestCoroutineScheduler()
    private val outputScheduler = TestCoroutineScheduler()
    private val mainDispatcher = StandardTestDispatcher(mainScheduler)
    private val outputDispatcher = StandardTestDispatcher(outputScheduler)
    private val store = ViewModelStore()
    private lateinit var application: Application
    private lateinit var output: OutputManager

    @Before
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
        application = RuntimeEnvironment.getApplication()
        output = OutputManager(application)
    }

    @After
    fun tearDown() {
        store.clear()
        outputScheduler.advanceUntilIdle()
        mainScheduler.advanceUntilIdle()
        Dispatchers.resetMain()
    }

    @Test
    fun restoresOnlyBoundedHistoryForEachChannel() {
        val history = (0 until 8_000).joinToString("\n") { "line $it " + "中文🙂".repeat(20) } + "\n"
        output.appendOutput(history, OutputChannel.BUILD)
        output.appendOutput(history, OutputChannel.RUN)

        val panel = createPanel()

        assertThat(panel.buildLogs.value.sumOf { it.message.length }).isAtMost(MAX_UI_LOG_CHARS)
        assertThat(panel.runOutputLogs.value.sumOf { it.message.length }).isAtMost(MAX_UI_LOG_CHARS)
        assertThat(panel.buildLogs.value.last().message).startsWith("line 7999 ")
        assertThat(panel.runOutputLogs.value.last().message).startsWith("line 7999 ")
        assertThat(panel.buildLogCount.value).isEqualTo(panel.buildLogs.value.size)
        assertThat(panel.runOutputCount.value).isEqualTo(panel.runOutputLogs.value.size)
    }

    @Test
    fun processesPendingTextOnOutputDispatcherBeforePublishing() {
        val panel = createPanel()
        output.appendOutput("error 中文🙂\n", OutputChannel.BUILD)

        startBatch()
        assertThat(panel.buildLogs.value).isEmpty()

        finishBatch()
        assertThat(panel.buildLogs.value.single().message).isEqualTo("error 中文🙂")
        assertThat(panel.buildLogCount.value).isEqualTo(1)
    }

    @Test
    fun retainsBoundedTextAcrossManyFlushes() {
        val panel = createPanel()
        repeat(12) { batch ->
            val text = (0 until 8).joinToString("\n") { "x".repeat(16 * 1024) + " 最新🙂 $batch:$it" } + "\n"
            output.appendOutput(text, OutputChannel.BUILD)
            startBatch()
            finishBatch()
            assertThat(panel.buildLogs.value.sumOf { it.message.length }).isAtMost(MAX_UI_LOG_CHARS)
            assertThat(panel.buildLogs.value.size).isAtMost(MAX_UI_LOG_ENTRIES)
            assertThat(panel.buildLogs.value.last().message).endsWith("最新🙂 $batch:7")
        }
    }

    @Test
    fun preservesOrderWhenMoreOutputArrivesDuringBackgroundParsing() {
        val panel = createPanel()
        output.appendOutput("first\n", OutputChannel.BUILD)
        startBatch()
        output.appendOutput("second\n", OutputChannel.BUILD)

        finishBatch()
        assertThat(panel.buildLogs.value.map { it.message }).containsExactly("first")

        startBatch()
        finishBatch()
        assertThat(panel.buildLogs.value.map { it.message }).containsExactly("first", "second").inOrder()
    }

    @Test
    fun clearingBuildDiscardsInFlightBatchAndKeepsRunOutput() {
        val panel = createPanel()
        output.appendOutput("stale build\n", OutputChannel.BUILD)
        output.appendOutput("run survives\n", OutputChannel.RUN)
        startBatch()

        panel.clearBuildLogs()
        output.appendOutput("new build\n", OutputChannel.BUILD)
        finishBatch()
        assertThat(panel.buildLogs.value).isEmpty()
        assertThat(panel.buildLogCount.value).isEqualTo(0)
        assertThat(panel.runOutputLogs.value.single().message).isEqualTo("run survives")

        startBatch()
        finishBatch()
        assertThat(panel.buildLogs.value.single().message).isEqualTo("new build")
    }

    @Test
    fun clearingRunDiscardsInFlightBatchAndKeepsBuildOutput() {
        val panel = createPanel()
        output.appendOutput("build survives\n", OutputChannel.BUILD)
        output.appendOutput("stale run\n", OutputChannel.RUN)
        startBatch()

        panel.clearRunOutput()
        output.appendOutput("new run\n", OutputChannel.RUN)
        finishBatch()
        assertThat(panel.runOutputLogs.value).isEmpty()
        assertThat(panel.runOutputCount.value).isEqualTo(0)
        assertThat(panel.buildLogs.value.single().message).isEqualTo("build survives")

        startBatch()
        finishBatch()
        assertThat(panel.runOutputLogs.value.single().message).isEqualTo("new run")
    }

    @Test
    fun clearingViewModelCancelsParsingAndRemovesOutputListener() {
        val panel = createPanel()
        output.appendOutput("pending\n", OutputChannel.BUILD)
        startBatch()

        store.clear()
        output.appendOutput("after close\n", OutputChannel.BUILD)
        finishBatch()
        mainScheduler.advanceUntilIdle()

        assertThat(panel.buildLogs.value).isEmpty()
    }

    private fun createPanel(): BottomPanelViewModel {
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                BottomPanelViewModel(application, output, outputDispatcher) as T
        }
        return ViewModelProvider(store, factory)[BottomPanelViewModel::class.java]
    }

    private fun startBatch() {
        mainScheduler.runCurrent()
        mainScheduler.advanceTimeBy(32L)
        mainScheduler.runCurrent()
    }

    private fun finishBatch() {
        outputScheduler.advanceUntilIdle()
        mainScheduler.runCurrent()
    }
}

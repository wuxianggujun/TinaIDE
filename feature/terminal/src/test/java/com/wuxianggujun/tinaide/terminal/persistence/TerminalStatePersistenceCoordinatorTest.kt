package com.wuxianggujun.tinaide.terminal.persistence

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Test

class TerminalStatePersistenceCoordinatorTest {
    private class RecordingStore : TerminalStateStore {
        val saves = mutableListOf<ProjectTerminalState>()
        val clears = mutableListOf<String>()
        var loaded: ProjectTerminalState? = null
        var saveGate: CompletableDeferred<Unit>? = null
        var saveEntered: CompletableDeferred<Unit>? = null

        override suspend fun load(projectPath: String): ProjectTerminalState? = loaded

        override suspend fun save(projectPath: String, state: ProjectTerminalState) {
            saveEntered?.complete(Unit)
            saveGate?.await()
            saves += state
        }

        override suspend fun clear(projectPath: String) {
            clears += projectPath
        }
    }

    @Test
    fun saveDuringPendingRestore_shouldWaitForRestoreBeforeWriting() = runBlocking {
        val store = RecordingStore()
        val oldState = ProjectTerminalState(
            activeSessionId = "session-1",
            sessions = listOf(TerminalSessionSnapshot(id = "session-1")),
            updatedAt = 1L,
        )
        store.loaded = oldState
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val coordinator = TerminalStatePersistenceCoordinator(store, scope)
        val restoreStarted = CompletableDeferred<Unit>()
        val allowRestoreToFinish = CompletableDeferred<Unit>()

        coordinator.restore(
            projectPath = "/project",
            loadAndApply = {
                restoreStarted.complete(Unit)
                allowRestoreToFinish.await()
            },
            captureCurrentState = { oldState },
        )
        restoreStarted.await()

        coordinator.save(
            "/project",
            ProjectTerminalState(activeSessionId = null, sessions = emptyList(), updatedAt = 2L),
        )
        delay(50)

        assertThat(store.saves).isEmpty()
        allowRestoreToFinish.complete(Unit)
        delay(100)

        assertThat(store.saves).containsExactly(oldState)
        scope.cancel()
    }

    @Test
    fun newerSave_shouldNotBeOverwrittenByOlderQueuedSave() = runBlocking {
        val store = RecordingStore()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val coordinator = TerminalStatePersistenceCoordinator(store, scope)
        val saveEntered = CompletableDeferred<Unit>()
        val releaseSave = CompletableDeferred<Unit>()
        store.saveEntered = saveEntered
        store.saveGate = releaseSave

        coordinator.save("/project", ProjectTerminalState(updatedAt = 1L))
        saveEntered.await()
        coordinator.save("/project", ProjectTerminalState(updatedAt = 2L))
        releaseSave.complete(Unit)
        delay(100)
        coordinator.save("/project", ProjectTerminalState(updatedAt = 3L))
        delay(100)

        assertThat(store.saves.last().updatedAt).isEqualTo(3L)
        scope.cancel()
    }

    @Test
    fun explicitEmptySave_shouldBeWrittenAsAnEmptySnapshot() = runBlocking {
        val store = RecordingStore()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val coordinator = TerminalStatePersistenceCoordinator(store, scope)

        coordinator.save(
            "/project",
            ProjectTerminalState(activeSessionId = null, sessions = emptyList(), updatedAt = 9L),
        )
        delay(100)

        assertThat(store.saves).hasSize(1)
        assertThat(store.saves.single().sessions).isEmpty()
        assertThat(store.saves.single().activeSessionId).isNull()
        scope.cancel()
    }

    @Test
    fun clear_shouldBeSerializedWithSaves() = runBlocking {
        val store = RecordingStore()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val coordinator = TerminalStatePersistenceCoordinator(store, scope)

        coordinator.clear("/project")
        coordinator.save("/project", ProjectTerminalState(updatedAt = 7L))
        delay(100)

        assertThat(store.clears).containsExactly("/project")
        assertThat(store.saves.last().updatedAt).isEqualTo(7L)
        scope.cancel()
    }
}

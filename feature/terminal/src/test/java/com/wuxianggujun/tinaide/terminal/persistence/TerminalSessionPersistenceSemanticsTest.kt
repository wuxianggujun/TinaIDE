package com.wuxianggujun.tinaide.terminal.persistence

import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import com.wuxianggujun.tinaide.terminal.persistence.db.TerminalDatabase
import com.wuxianggujun.tinaide.terminal.persistence.db.TerminalSessionEntity
import com.wuxianggujun.tinaide.terminal.persistence.db.TerminalStateEntity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class TerminalSessionPersistenceSemanticsTest {
    private lateinit var database: TerminalDatabase

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            RuntimeEnvironment.getApplication(),
            TerminalDatabase::class.java,
        ).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun explicitEmptyState_shouldRemainDistinctFromNoSavedState() = runBlocking {
        val projectPath = "/storage/projects/explicit-empty"
        val explicitlyClosed = ProjectTerminalState(
            activeSessionId = null,
            sessions = emptyList(),
            updatedAt = 1234L
        ).normalized()
        val dao = database.terminalStateDao()

        dao.replaceProjectTerminal(
            projectPath = projectPath,
            state = TerminalStateEntity.fromSnapshot(projectPath, explicitlyClosed),
            sessions = emptyList()
        )

        val loadedState = dao.getState(projectPath)
        assertThat(loadedState).isNotNull()
        assertThat(loadedState?.activeSessionId).isNull()
        assertThat(loadedState?.updatedAt).isEqualTo(1234L)
        assertThat(dao.getSessions(projectPath)).isEmpty()
    }

    @Test
    fun savedSessionState_shouldKeepActiveSessionAfterNormalization() = runBlocking {
        val projectPath = "/storage/projects/session"
        val snapshot = TerminalSessionSnapshot(id = "session-1", title = "Terminal")
        val saved = ProjectTerminalState(
            activeSessionId = "session-1",
            sessions = listOf(snapshot),
            updatedAt = 42L
        ).normalized()
        val dao = database.terminalStateDao()

        dao.replaceProjectTerminal(
            projectPath = projectPath,
            state = TerminalStateEntity.fromSnapshot(projectPath, saved),
            sessions = saved.sessions.map { TerminalSessionEntity.fromDomainModel(projectPath, it) }
        )

        assertThat(dao.getState(projectPath)?.activeSessionId).isEqualTo("session-1")
        assertThat(dao.getSessions(projectPath).single().sessionId).isEqualTo("session-1")
    }
}

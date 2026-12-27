package com.wuxianggujun.tinaide.editor.session

import android.content.Context
import android.os.Build
import android.os.FileObserver
import com.wuxianggujun.tinaide.core.i18n.Strings
import com.wuxianggujun.tinaide.core.i18n.strOr
import com.wuxianggujun.tinaide.editor.io.AtomicTextFileWriter
import com.wuxianggujun.tinaide.editor.io.FileCharsetDetector
import com.wuxianggujun.tinaide.editor.symbol.ProjectSymbolIndexService
import com.wuxianggujun.tinaide.storage.ProjectPaths
import java.io.File
import java.io.IOException
import java.nio.charset.Charset
import java.nio.charset.CharacterCodingException
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber
data class DocumentSessionState(
    val tabId: String,
    val file: File,
    val title: String,
    val isDirty: Boolean = false,
    val isSaving: Boolean = false,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val lastSavedAt: Long? = null,
    val lastEditAt: Long? = null,
    val lastError: String? = null,
    val hasRecoveredDraft: Boolean = false,
    val recoveryError: String? = null,
    val cursorLine: Int = 0,
    val cursorColumn: Int = 0,
    val scrollX: Int = 0,
    val scrollY: Int = 0,
    val hasExternalModification: Boolean = false,
    val charsetName: String = Charsets.UTF_8.name(),
    val externalModificationDismissed: Boolean = false,
) {
    val shouldPromptForExternalModification: Boolean
        get() = hasExternalModification && !externalModificationDismissed
}

enum class SaveReason {
    MANUAL,
    AUTO,
    CLOSE
}

sealed class SaveResult {
    data class Success(
        val timestamp: Long,
        val reason: SaveReason,
        val target: SaveTarget? = null
    ) : SaveResult()
    data class Failure(val message: String) : SaveResult()
    data object NoOp : SaveResult()
}

data class SaveTarget(
    val tabId: String,
    val file: File
)

data class EditorViewState(
    val cursorLine: Int = 0,
    val cursorColumn: Int = 0,
    val scrollX: Int = 0,
    val scrollY: Int = 0
)

data class DetachedEditorSnapshot(
    val text: String,
    val viewState: EditorViewState,
    val isDirty: Boolean,
    val canUndo: Boolean,
    val canRedo: Boolean,
    val documentVersion: Long,
    val charsetName: String
)

class DocumentSession(
    private val context: Context,
    val tabId: String,
    file: File,
    private val projectSymbolIndexServiceProvider: () -> ProjectSymbolIndexService? = { null },
    initialViewState: EditorViewState? = null,
    private val coroutineScope: CoroutineScope,
    private val verificationDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    companion object {
        /**
         * 可疑文件事件先防抖再校验：同一原子替换在 inotify/FUSE 上常产生
         * CLOSE_WRITE + MOVED_TO 事件对，外部工具也可能连续多次写同一个文件。
         */
        internal const val EXTERNAL_EVENT_DEBOUNCE_MS = 250L
        private const val FILE_WATCH_EVENTS =
            FileObserver.CLOSE_WRITE or FileObserver.MOVED_TO or FileObserver.DELETE or FileObserver.MOVED_FROM
        private const val MAX_SNAPSHOT_READ_ATTEMPTS = 8
        const val UNSTABLE_DOCUMENT_VERSION = Long.MIN_VALUE
    }

    data class EditorContentSnapshot(
        val text: String,
        val documentVersion: Long
    )

    data class FingerprintSnapshot(
        val length: Int,
        val hash: Long,
        val documentVersion: Long
    )

    interface EditorBinding {
        fun readText(): String
        fun readSnapshot(): EditorContentSnapshot {
            var latestText = ""
            repeat(MAX_SNAPSHOT_READ_ATTEMPTS) {
                val versionBefore = currentDocumentVersion()
                latestText = readText()
                val versionAfter = currentDocumentVersion()
                if (versionBefore == versionAfter) {
                    return EditorContentSnapshot(latestText, versionAfter)
                }
            }
            return EditorContentSnapshot(latestText, UNSTABLE_DOCUMENT_VERSION)
        }

        /**
         * 直接读出内容指纹，不物化整份文本。返回 null 表示该实现不支持，
         * 调用方回退到 [readSnapshot] + 逐字符计算。
         *
         * 对 30MB 文档，走这条路可以省下一次 60MB 的 String 分配和一遍全量字符扫描。
         */
        fun readFingerprintSnapshot(): FingerprintSnapshot? = null
        /**
         * 允许编辑器缓冲区直接从文件流式重载，避免先把整份文件物化成 [String]。
         * 返回 null 表示当前 binding 不支持，调用方会回退到兼容路径。
         */
        suspend fun reloadFromFile(file: File, charset: Charset): Result<Unit>? = null
        fun setText(text: CharSequence)
        fun textLength(): Int
        fun canUndo(): Boolean
        fun canRedo(): Boolean
        fun undo()
        fun redo()
        fun currentDocumentVersion(): Long
        fun currentViewState(): EditorViewState? = null
    }

    private data class SaveSnapshot(
        val text: String,
        val timestamp: Long,
        val documentVersion: Long,
        val fingerprint: TextFingerprint,
        val fileMarker: FileWriteMarker,
        val isUpToDate: Boolean,
    )

    private data class TextFingerprint(
        val length: Int,
        val hash: Long
    )

    private data class FileWriteMarker(
        val modifiedAt: Long,
        val fileSize: Long,
        val fileKey: String?,
    )

    private data class EditorBindingState(
        val isDirty: Boolean,
        val canUndo: Boolean,
        val canRedo: Boolean
    )

    private enum class BaselineState {
        INITIAL_LOADING,
        READY
    }

    var file: File = file
        private set

    private val editorBinding = AtomicReference<EditorBinding?>()
    private val saveMutex = Mutex()
    private val draftStore = DocumentDraftStore(ProjectPaths.getEditorRecoveryRoot(context))
    private var recoveryPrepared = false
    @Volatile private var recoveryDiscarded = false
    private var lastCheckpointVersion: Long? = null
    private val initialFileCharset = FileCharsetDetector.detect(file)

    @Volatile
    private var fileCharset: Charset = initialFileCharset

    @Volatile
    private var cleanVersion: Long = -1L

    @Volatile
    private var cleanFingerprint: TextFingerprint? = null
    private var lastEditTimestamp: Long? = null

    @Volatile
    private var baselineState: BaselineState = BaselineState.INITIAL_LOADING

    @Volatile
    private var detachedEditorSnapshot: DetachedEditorSnapshot? = null

    // FileObserver 相关字段
    private var fileObserver: FileObserver? = null

    @Volatile
    private var isSavingInternally: Boolean = false

    @Volatile
    private var lastInternalWriteMarker: FileWriteMarker? = readCurrentWriteMarker()

    @Volatile
    private var dismissedExternalMarker: FileWriteMarker? = null

    private var externalEventVerificationJob: Job? = null

    private val _state = MutableStateFlow(
        DocumentSessionState(
            tabId = tabId,
            file = file,
            title = file.name.ifBlank { "Untitled" },
            cursorLine = initialViewState?.cursorLine ?: 0,
            cursorColumn = initialViewState?.cursorColumn ?: 0,
            scrollX = initialViewState?.scrollX ?: 0,
            scrollY = initialViewState?.scrollY ?: 0,
            charsetName = initialFileCharset.name()
        )
    )
    val state: StateFlow<DocumentSessionState> = _state.asStateFlow()

    init {
        startFileWatcher()
    }
    fun attachEditor(binding: EditorBinding) {
        editorBinding.set(binding)
        if (cleanVersion < 0L || cleanFingerprint == null) {
            val (fingerprint, version) = readFingerprintWithVersion(binding)
            if (cleanVersion < 0L) {
                cleanVersion = version
            }
            if (cleanFingerprint == null) {
                cleanFingerprint = fingerprint
            }
        }
        syncStateFromBinding(binding, changeCausedByUndoManager = false, forceCompare = true)
    }

    fun detachEditor(binding: EditorBinding) {
        if (!editorBinding.compareAndSet(binding, null)) return
        if (baselineState == BaselineState.INITIAL_LOADING && !_state.value.isDirty) return

        val viewState = binding.currentViewState() ?: currentViewState()
        val (currentFingerprint, currentVersion) = readFingerprintWithVersion(binding)
        val recoveredConflict = _state.value.hasRecoveredDraft && _state.value.hasExternalModification
        val dirty = recoveredConflict || currentVersion == UNSTABLE_DOCUMENT_VERSION ||
            (cleanFingerprint?.let { currentFingerprint != it } ?: _state.value.isDirty)
        if (!dirty) {
            detachedEditorSnapshot = null
            _state.update {
                it.copy(
                    isDirty = false,
                    canUndo = binding.canUndo(),
                    canRedo = binding.canRedo(),
                    cursorLine = viewState.cursorLine,
                    cursorColumn = viewState.cursorColumn,
                    scrollX = viewState.scrollX,
                    scrollY = viewState.scrollY,
                    charsetName = fileCharset.name(),
                    lastError = null
                )
            }
            return
        }

        val contentSnapshot = binding.readSnapshot()
        val snapshotDirty = recoveredConflict || (cleanFingerprint?.let { baseline ->
            contentSnapshot.documentVersion == UNSTABLE_DOCUMENT_VERSION ||
                buildTextFingerprint(contentSnapshot.text) != baseline
        } ?: true)
        val snapshot = DetachedEditorSnapshot(
            text = contentSnapshot.text,
            viewState = viewState,
            isDirty = snapshotDirty,
            canUndo = binding.canUndo(),
            canRedo = binding.canRedo(),
            documentVersion = contentSnapshot.documentVersion,
            charsetName = fileCharset.name()
        )
        detachedEditorSnapshot = snapshot
        _state.update {
            it.copy(
                isDirty = snapshot.isDirty,
                canUndo = snapshot.canUndo,
                canRedo = snapshot.canRedo,
                cursorLine = snapshot.viewState.cursorLine,
                cursorColumn = snapshot.viewState.cursorColumn,
                scrollX = snapshot.viewState.scrollX,
                scrollY = snapshot.viewState.scrollY,
                charsetName = snapshot.charsetName,
                lastError = null
            )
        }
    }

    fun detachedEditorSnapshot(): DetachedEditorSnapshot? = detachedEditorSnapshot

    /** Called before the initial file load, never after the user has started editing. */
    suspend fun prepareRecovery(): DetachedEditorSnapshot? = withContext(Dispatchers.IO) {
        saveMutex.withLock {
            detachedEditorSnapshot?.let { return@withLock it }
            if (recoveryPrepared || recoveryDiscarded || baselineState == BaselineState.READY) return@withLock null
            recoveryPrepared = true
            try {
                val draft = draftStore.read(file) ?: return@withLock null
                val charset = Charset.forName(draft.charsetName)
                val diskFingerprint = readDiskTextFingerprint(file, FileCharsetDetector.detectForEditing(file))
                if (diskFingerprint == null) {
                    recoveryDiscarded = true
                    _state.update { it.copy(recoveryError = Strings.editor_recovery_failed.strOr(context)) }
                    return@withLock null
                }
                val baseline = TextFingerprint(draft.baselineLength, draft.baselineHash)
                if (buildTextFingerprint(draft.text) == diskFingerprint) {
                    draftStore.delete(file)
                    return@withLock null
                }
                cleanFingerprint = baseline
                cleanVersion = -1L
                fileCharset = charset
                val snapshot = DetachedEditorSnapshot(
                    draft.text, EditorViewState(draft.cursorLine, draft.cursorColumn, draft.scrollX, draft.scrollY),
                    true, false, false, UNSTABLE_DOCUMENT_VERSION, charset.name()
                )
                detachedEditorSnapshot = snapshot
                _state.update { it.copy(isDirty = true, hasRecoveredDraft = true, hasExternalModification = diskFingerprint != baseline) }
                snapshot
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                // Keep the original record for diagnosis/retry; never silently replace corrupt recovery data.
                recoveryDiscarded = true
                Timber.w("Unable to read document recovery record (%s)", error.javaClass.simpleName)
                _state.update { it.copy(recoveryError = Strings.editor_recovery_failed.strOr(context)) }
                null
            }
        }
    }

    suspend fun checkpointDraft() = withContext(Dispatchers.IO) {
        saveMutex.withLock {
            if (recoveryDiscarded || baselineState != BaselineState.READY) return@withLock
            try {
                if (!_state.value.isDirty) {
                    draftStore.delete(file)
                    lastCheckpointVersion = null
                    return@withLock
                }
                val binding = editorBinding.get()
                if (binding != null && binding.currentDocumentVersion() == lastCheckpointVersion) return@withLock
                if (binding != null && binding.textLength() > DocumentDraftStore.MAX_TEXT_CHARS) {
                    throw IOException("Recovery content exceeds size limit")
                }
                val content = binding?.readSnapshot() ?: detachedEditorSnapshot?.let { EditorContentSnapshot(it.text, it.documentVersion) }
                    ?: return@withLock
                if (content.documentVersion == UNSTABLE_DOCUMENT_VERSION) return@withLock
                val baseline = cleanFingerprint ?: return@withLock
                val view = binding?.currentViewState() ?: currentViewState()
                draftStore.write(file, DocumentDraftStore.Draft(
                    sourcePath = file.canonicalPath, text = content.text, charsetName = fileCharset.name(),
                    baselineLength = baseline.length, baselineHash = baseline.hash,
                    cursorLine = view.cursorLine, cursorColumn = view.cursorColumn, scrollX = view.scrollX, scrollY = view.scrollY
                ))
                lastCheckpointVersion = content.documentVersion
                _state.update { it.copy(recoveryError = null) }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                Timber.w("Unable to checkpoint document recovery record (%s)", error.javaClass.simpleName)
                _state.update { it.copy(recoveryError = Strings.editor_recovery_checkpoint_failed.strOr(context)) }
            }
        }
    }

    suspend fun discardDraft(): Boolean = withContext(Dispatchers.IO) {
        saveMutex.withLock {
            try {
                draftStore.delete(file)
                recoveryDiscarded = true
                _state.update { it.copy(hasRecoveredDraft = false, recoveryError = null) }
                true
            } catch (error: IOException) {
                Timber.w("Unable to discard document recovery record (%s)", error.javaClass.simpleName)
                _state.update { it.copy(recoveryError = Strings.editor_recovery_discard_failed.strOr(context)) }
                false
            }
        }
    }

    fun markDetachedEditorSnapshotRestored(snapshot: DetachedEditorSnapshot) {
        if (detachedEditorSnapshot === snapshot) {
            detachedEditorSnapshot = null
        }
        fileCharset = runCatching { Charset.forName(snapshot.charsetName) }.getOrDefault(fileCharset)
        baselineState = BaselineState.READY
        cleanVersion = -1L
        val dirty = (_state.value.hasRecoveredDraft && _state.value.hasExternalModification) ||
            (cleanFingerprint?.let { buildTextFingerprint(snapshot.text) != it } ?: snapshot.isDirty)
        _state.update {
            it.copy(
                isDirty = dirty,
                canUndo = false,
                canRedo = false,
                cursorLine = snapshot.viewState.cursorLine,
                cursorColumn = snapshot.viewState.cursorColumn,
                scrollX = snapshot.viewState.scrollX,
                scrollY = snapshot.viewState.scrollY,
                charsetName = fileCharset.name(),
                lastError = null
            )
        }
    }

    fun markEditorSnapshotClean(charset: Charset? = null) {
        val binding = editorBinding.get() ?: return
        val effectiveCharset = charset ?: fileCharset
        fileCharset = effectiveCharset
        val (fingerprint, version) = readFingerprintWithVersion(binding)
        cleanVersion = version
        cleanFingerprint = fingerprint
        baselineState = BaselineState.READY
        val marker = readCurrentWriteMarker()
        if (marker != null) {
            lastInternalWriteMarker = marker
        }
        _state.update {
            it.copy(
                isDirty = false,
                canUndo = binding.canUndo(),
                canRedo = binding.canRedo(),
                lastError = null,
                charsetName = effectiveCharset.name()
            )
        }
        detachedEditorSnapshot = null
    }

    fun notifyEditorContentChanged(
        canUndo: Boolean,
        canRedo: Boolean,
        changeCausedByUndoManager: Boolean = false
    ) {
        lastEditTimestamp = System.currentTimeMillis()
        val binding = editorBinding.get()
        if (binding == null) {
            _state.update {
                it.copy(
                    canUndo = canUndo,
                    canRedo = canRedo,
                    lastEditAt = lastEditTimestamp,
                    lastError = null
                )
            }
            return
        }
        detachedEditorSnapshot = null

        syncStateFromBinding(
            binding = binding,
            changeCausedByUndoManager = changeCausedByUndoManager,
            forceCompare = false,
            lastEditAt = lastEditTimestamp
        )
    }

    internal fun refreshDirtyStateForSave(): Boolean {
        val binding = editorBinding.get()
        if (binding != null) {
            return syncStateFromBinding(
                binding = binding,
                changeCausedByUndoManager = false,
                forceCompare = true
            )
        }

        val dirty = detachedEditorSnapshot?.isDirty ?: _state.value.isDirty

        _state.update { current ->
            if (current.isDirty == dirty) current else current.copy(isDirty = dirty)
        }
        return dirty
    }

    fun updateCursorPosition(line: Int, column: Int) {
        _state.update { current ->
            if (current.cursorLine == line && current.cursorColumn == column) {
                current
            } else {
                current.copy(cursorLine = line, cursorColumn = column)
            }
        }
    }

    fun updateScrollPosition(scrollX: Int, scrollY: Int) {
        _state.update { current ->
            if (current.scrollX == scrollX && current.scrollY == scrollY) {
                current
            } else {
                current.copy(scrollX = scrollX, scrollY = scrollY)
            }
        }
    }

    fun updateViewState(state: EditorViewState) {
        _state.update { current ->
            val targetCursorLine = state.cursorLine
            val targetCursorColumn = state.cursorColumn
            val targetScrollX = state.scrollX
            val targetScrollY = state.scrollY
            if (
                current.cursorLine == targetCursorLine &&
                current.cursorColumn == targetCursorColumn &&
                current.scrollX == targetScrollX &&
                current.scrollY == targetScrollY
            ) {
                current
            } else {
                current.copy(
                    cursorLine = targetCursorLine,
                    cursorColumn = targetCursorColumn,
                    scrollX = targetScrollX,
                    scrollY = targetScrollY
                )
            }
        }
    }

    fun retargetFile(newFile: File) {
        if (file.absolutePath == newFile.absolutePath) return

        val previousFile = file
        stopFileWatcher()
        file = newFile
        val marker = readCurrentWriteMarker()
        lastInternalWriteMarker = marker
        _state.update {
            it.copy(
                file = newFile,
                title = newFile.name.ifBlank { "Untitled" },
                hasExternalModification = false,
                externalModificationDismissed = false,
                lastError = null
            )
        }
        startFileWatcher()
        coroutineScope.launch(Dispatchers.IO) {
            saveMutex.withLock {
                try {
                    draftStore.read(previousFile)?.let { draft ->
                        // A checkpoint under the new identity may already be newer.
                        if (draftStore.read(newFile) == null) {
                            draftStore.write(newFile, draft.copy(sourcePath = newFile.canonicalPath))
                        }
                        draftStore.delete(previousFile)
                    }
                    lastCheckpointVersion = null
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    Timber.w("Unable to migrate document recovery record (%s)", error.javaClass.simpleName)
                    _state.update { it.copy(recoveryError = Strings.editor_recovery_checkpoint_failed.strOr(context)) }
                }
            }
        }
    }

    private fun currentViewState(): EditorViewState {
        val state = _state.value
        return EditorViewState(
            cursorLine = state.cursorLine,
            cursorColumn = state.cursorColumn,
            scrollX = state.scrollX,
            scrollY = state.scrollY
        )
    }

    private fun readBindingState(
        binding: EditorBinding,
        changeCausedByUndoManager: Boolean,
        forceCompare: Boolean
    ): EditorBindingState = EditorBindingState(
        isDirty = computeDirty(binding, changeCausedByUndoManager, forceCompare),
        canUndo = binding.canUndo(),
        canRedo = binding.canRedo()
    )

    private fun syncStateFromBinding(
        binding: EditorBinding,
        changeCausedByUndoManager: Boolean,
        forceCompare: Boolean,
        lastEditAt: Long? = null
    ): Boolean {
        val bindingState = readBindingState(binding, changeCausedByUndoManager, forceCompare)
        _state.update { current ->
            current.copy(
                isDirty = bindingState.isDirty,
                canUndo = bindingState.canUndo,
                canRedo = bindingState.canRedo,
                lastEditAt = lastEditAt ?: current.lastEditAt,
                lastError = null
            )
        }
        return bindingState.isDirty
    }

    private fun refreshState() {
        val binding = editorBinding.get()
        if (binding != null) {
            syncStateFromBinding(binding, changeCausedByUndoManager = false, forceCompare = true)
        }
    }
    fun requestUndo() {
        editorBinding.get()?.let {
            it.undo()
            refreshState()
        }
    }

    fun requestRedo() {
        editorBinding.get()?.let {
            it.redo()
            refreshState()
        }
    }

    suspend fun save(reason: SaveReason): SaveResult = saveInternal(reason, overwriteConflict = false)

    suspend fun forceOverwrite(reason: SaveReason): SaveResult = saveInternal(reason, overwriteConflict = true)

    private suspend fun saveInternal(reason: SaveReason, overwriteConflict: Boolean): SaveResult {
        var saveStarted = false
        return try {
            saveMutex.withLock {
                // 覆盖只对本次持锁写入生效。失败或协程取消时仍保留冲突和原磁盘基线。
                val hasConflict = _state.value.hasExternalModification
                val blocked = if (hasConflict) !overwriteConflict else hasDiskDivergedFromLastKnownWrite()
                if (blocked) {
                    if (reason != SaveReason.AUTO || !hasConflict) {
                        markExternalModification()
                    }
                    return@withLock SaveResult.Failure(
                        Strings.editor_conflict_message.strOr(context, file.name)
                    )
                }
                saveStarted = true
                _state.update { it.copy(isSaving = true, lastError = null) }
                isSavingInternally = true
                try {
                    val binding = editorBinding.get()
                    val detachedSnapshot = if (binding == null) detachedEditorSnapshot else null
                    if (binding == null && detachedSnapshot == null) {
                        _state.update { it.copy(isSaving = false) }
                        return@withLock SaveResult.Failure(Strings.editor_error_not_initialized.strOr(context))
                    }

                    val targetFile = file
                    val snapshot = withContext(Dispatchers.IO) {
                        val contentSnapshot = binding?.readSnapshot() ?: detachedSnapshot!!.let {
                            EditorContentSnapshot(
                                text = it.text,
                                documentVersion = it.documentVersion
                            )
                        }
                        val text = contentSnapshot.text
                        val snapshotVersion = contentSnapshot.documentVersion
                        val fingerprint = buildTextFingerprint(text)
                        writeFileSafely(targetFile, text)
                        val versionAfterWrite = binding?.currentDocumentVersion() ?: snapshotVersion
                        val timestamp = System.currentTimeMillis()
                        val fileMarker = readWriteMarker(targetFile)
                            ?: FileWriteMarker(
                                modifiedAt = targetFile.lastModified(),
                                fileSize = targetFile.length(),
                                fileKey = null,
                            )
                        SaveSnapshot(
                            text = text,
                            timestamp = timestamp,
                            documentVersion = snapshotVersion,
                            fingerprint = fingerprint,
                            fileMarker = fileMarker,
                            isUpToDate = versionAfterWrite == snapshotVersion,
                        )
                    }

                    cleanVersion = snapshot.documentVersion
                    cleanFingerprint = snapshot.fingerprint
                    baselineState = BaselineState.READY
                    lastInternalWriteMarker = snapshot.fileMarker
                    dismissedExternalMarker = null
                    if (fileObserver == null) {
                        startFileWatcher()
                    }

                    val currentBinding = editorBinding.get()
                    val activeBindingDirty = currentBinding?.let { activeBinding ->
                        val (activeFingerprint, activeVersion) = readFingerprintWithVersion(activeBinding)
                        activeVersion == UNSTABLE_DOCUMENT_VERSION ||
                            activeBinding.currentDocumentVersion() != activeVersion ||
                            activeFingerprint != snapshot.fingerprint
                    }
                    val detachedDirty = if (currentBinding != null) {
                        detachedEditorSnapshot = null
                        false
                    } else {
                        detachedEditorSnapshot?.let { detached ->
                            val isDirty = buildTextFingerprint(detached.text) != snapshot.fingerprint
                            detachedEditorSnapshot = detached.copy(
                                isDirty = isDirty,
                                charsetName = fileCharset.name()
                            )
                            isDirty
                        } ?: false
                    }
                    val isDirtyAfterSave = activeBindingDirty
                        ?: (detachedDirty || !snapshot.isUpToDate)
                    // Serialize deletion with checkpoints so a stale task cannot resurrect a saved draft.
                    var recoveryCleanupFailed = false
                    if (!isDirtyAfterSave) {
                        try {
                            withContext(Dispatchers.IO) { draftStore.delete(targetFile) }
                        } catch (error: IOException) {
                            Timber.w(error, "Saved document, but could not remove recovery record")
                            recoveryCleanupFailed = true
                        }
                    }
                    lastCheckpointVersion = null
                    recoveryDiscarded = false
                    _state.update {
                        it.copy(
                            isDirty = isDirtyAfterSave,
                            isSaving = false,
                            lastSavedAt = snapshot.timestamp,
                            hasExternalModification = false,
                            externalModificationDismissed = false,
                            hasRecoveredDraft = false,
                            recoveryError = if (recoveryCleanupFailed) Strings.editor_recovery_discard_failed.strOr(context) else null,
                            lastError = null,
                            charsetName = fileCharset.name()
                        )
                    }

                    // 保存后更新项目级符号索引（只影响当前文件，后台异步处理）
                    projectSymbolIndexServiceProvider()?.onFileSaved(targetFile, snapshot.text)
                    SaveResult.Success(
                        timestamp = snapshot.timestamp,
                        reason = reason,
                        target = SaveTarget(tabId = tabId, file = targetFile)
                    )
                } finally {
                    isSavingInternally = false
                }
            }
        } catch (cancellation: CancellationException) {
            if (saveStarted) {
                _state.update { it.copy(isSaving = false) }
            }
            throw cancellation
        } catch (e: CharacterCodingException) {
            val message = Strings.editor_error_encoding_loss.strOr(context, fileCharset.name())
            _state.update { it.copy(isSaving = false, lastError = message) }
            SaveResult.Failure(message)
        } catch (e: Exception) {
            _state.update { it.copy(isSaving = false, lastError = e.message) }
            SaveResult.Failure(e.message ?: Strings.editor_error_save_failed.strOr(context))
        }
    }
    private fun writeFileSafely(targetFile: File, content: String) {
        val parent = targetFile.parentFile ?: throw IOException(Strings.editor_error_cannot_resolve_dir.strOr(context))
        if (!parent.exists() && !parent.mkdirs()) {
            throw IOException(Strings.editor_error_cannot_create_dir.strOr(context, parent.absolutePath))
        }
        AtomicTextFileWriter.write(targetFile, content, fileCharset)
    }

    fun lastEditAt(): Long? = lastEditTimestamp

    // ========== FileObserver 相关方法 ==========

    private fun startFileWatcher() {
        if (!file.exists() || file.isDirectory) return
        val watchDirectory = file.parentFile?.takeIf { it.isDirectory } ?: return

        fileObserver = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            object : FileObserver(watchDirectory, FILE_WATCH_EVENTS) {
                override fun onEvent(event: Int, path: String?) {
                    handleFileEvent(event, path)
                }
            }
        } else {
            @Suppress("DEPRECATION")
            object : FileObserver(watchDirectory.absolutePath, FILE_WATCH_EVENTS) {
                override fun onEvent(event: Int, path: String?) {
                    handleFileEvent(event, path)
                }
            }
        }
        fileObserver?.startWatching()
    }

    internal fun handleFileEvent(event: Int, eventPath: String?) {
        if (event and FILE_WATCH_EVENTS == 0) return
        if (!eventPath.isNullOrBlank()) {
            val normalized = eventPath.replace('\\', '/')
            val fileName = file.name.replace('\\', '/')
            val fullPath = file.absolutePath.replace('\\', '/')
            if (normalized != fileName && normalized != fullPath) {
                return
            }
        }

        if (isSavingInternally) return
        scheduleExternalWriteVerification()
    }

    internal fun markExternalModification() {
        _state.update { it.copy(hasExternalModification = true, externalModificationDismissed = false) }
    }

    /** 取消只推迟本次提示，保留未保存缓冲区、保存保护和原磁盘基线。 */
    fun dismissExternalModification() {
        dismissedExternalMarker = readCurrentWriteMarker()
        _state.update { current ->
            if (current.hasExternalModification) current.copy(externalModificationDismissed = true) else current
        }
    }

    fun stopFileWatcher() {
        fileObserver?.stopWatching()
        fileObserver = null
    }

    fun acknowledgeExternalModification() {
        val marker = readCurrentWriteMarker()
        if (marker != null) {
            // 用户已确认接受当前磁盘版本（或刚从磁盘重载），它就是新的已知基线；
            // 否则保存前的磁盘兜底比对会把确认过的版本再次判成外部修改。
            lastInternalWriteMarker = marker
        }
        dismissedExternalMarker = null
        _state.update { it.copy(hasExternalModification = false, externalModificationDismissed = false) }
    }

    suspend fun reloadFromDisk(): Boolean = saveMutex.withLock {
        try {
            val binding = editorBinding.get() ?: return@withLock false
            val charset = withContext(Dispatchers.IO) {
                FileCharsetDetector.detectForEditing(file)
            }
            val streamingReload = binding.reloadFromFile(file, charset)
            if (streamingReload == null) {
                val newContent = withContext(Dispatchers.IO) { FileCharsetDetector.readTextStrict(file, charset) }
                binding.setText(newContent)
            } else {
                streamingReload.getOrThrow()
            }
            fileCharset = charset
            val (fingerprint, documentVersion) = readFingerprintWithVersion(binding)
            cleanFingerprint = fingerprint
            cleanVersion = documentVersion
            baselineState = BaselineState.READY
            val marker = readCurrentWriteMarker()
            if (marker != null) {
                lastInternalWriteMarker = marker
            }

            acknowledgeExternalModification()
            var recoveryCleanupFailed = false
            try {
                withContext(Dispatchers.IO) { draftStore.delete(file) }
            } catch (error: IOException) {
                // The buffer has already been reloaded. Report only recovery cleanup failure.
                Timber.w("Reloaded document, but could not remove recovery record (%s)", error.javaClass.simpleName)
                recoveryCleanupFailed = true
            }
            recoveryDiscarded = false
            lastCheckpointVersion = null
            detachedEditorSnapshot = null
            _state.update {
                it.copy(
                    isDirty = false,
                    hasRecoveredDraft = false,
                    recoveryError = if (recoveryCleanupFailed) Strings.editor_recovery_discard_failed.strOr(context) else null,
                    canUndo = binding.canUndo(),
                    canRedo = binding.canRedo(),
                    lastError = null,
                    charsetName = charset.name()
                )
            }
            true
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: CharacterCodingException) {
            _state.update { it.copy(lastError = Strings.editor_error_decoding_failed.strOr(context)) }
            false
        } catch (e: Exception) {
            _state.update { it.copy(lastError = e.message) }
            false
        }
    }

    private fun computeDirty(
        binding: EditorBinding,
        changeCausedByUndoManager: Boolean,
        forceCompare: Boolean
    ): Boolean {
        if (_state.value.hasRecoveredDraft && _state.value.hasExternalModification) return true
        if (binding.currentDocumentVersion() == cleanVersion) {
            return false
        }

        val baseline = cleanFingerprint
        if (baseline == null) {
            cleanFingerprint = readFingerprintWithVersion(binding).first
            return false
        }

        val shouldCompare = forceCompare ||
            changeCausedByUndoManager ||
            baselineState == BaselineState.INITIAL_LOADING
        if (!shouldCompare) {
            return true
        }

        return readFingerprintWithVersion(binding).first != baseline
    }

    private fun buildTextFingerprint(text: String): TextFingerprint {
        var hash = -0x340d631b8c4675d9L // FNV-1a 64-bit offset basis
        val prime = 0x100000001b3L
        for (ch in text) {
            hash = hash xor ch.code.toLong()
            hash *= prime
        }
        return TextFingerprint(length = text.length, hash = hash)
    }

    /**
     * 流式读取磁盘文本并按 [buildTextFingerprint] 同一套 FNV-1a 参数计算指纹，
     * 不物化整份文本，两条路径的结果可直接互相比较。读取失败返回 null。
     */
    private fun readDiskTextFingerprint(targetFile: File, charset: Charset): TextFingerprint? = try {
        FileCharsetDetector.strictReader(targetFile, charset).use { reader ->
            var length = 0
            var hash = -0x340d631b8c4675d9L
            val buffer = CharArray(8192)
            while (true) {
                val count = reader.read(buffer)
                if (count < 0) break
                repeat(count) { hash = (hash xor buffer[it].code.toLong()) * 0x100000001b3L }
                length += count
            }
            TextFingerprint(length, hash)
        }
    } catch (_: Exception) {
        null
    }

    /**
     * 优先走 binding 的分片指纹；不支持时回退到物化文本再逐字符计算。
     * 两条路径使用同一套 FNV-1a 参数，结果可互相比较。
     */
    private fun readFingerprintWithVersion(binding: EditorBinding): Pair<TextFingerprint, Long> {
        binding.readFingerprintSnapshot()?.let { snapshot ->
            return TextFingerprint(
                length = snapshot.length,
                hash = snapshot.hash
            ) to snapshot.documentVersion
        }
        val snapshot = binding.readSnapshot()
        return buildTextFingerprint(snapshot.text) to snapshot.documentVersion
    }

    private fun readCurrentWriteMarker(): FileWriteMarker? =
        readWriteMarker(file)

    private fun readWriteMarker(targetFile: File): FileWriteMarker? {
        if (!targetFile.exists() || !targetFile.isFile) return null
        val attributes = runCatching {
            Files.readAttributes(targetFile.toPath(), BasicFileAttributes::class.java)
        }.getOrNull()
        return FileWriteMarker(
            modifiedAt = attributes?.lastModifiedTime()?.toMillis() ?: targetFile.lastModified(),
            fileSize = attributes?.size() ?: targetFile.length(),
            fileKey = attributes?.fileKey()?.toString(),
        )
    }

    /**
     * 可疑事件（签名与最近一次内部写入不一致，或文件短暂消失）不立即判定冲突，
     * 而是防抖后重新核对磁盘状态与内容。事件投递可能被进程冻结、线程繁忙推迟
     * 数秒甚至数分钟，任何依赖"事件到达时间"的判断都会把自家写入误判为外部修改。
     */
    private fun scheduleExternalWriteVerification() {
        externalEventVerificationJob?.cancel()
        externalEventVerificationJob = coroutineScope.launch(verificationDispatcher) {
            delay(EXTERNAL_EVENT_DEBOUNCE_MS)
            saveMutex.withLock { verifySuspiciousWrite() }
        }
    }

    private fun verifySuspiciousWrite() {
        val marker = readCurrentWriteMarker()
        // 同一次替换可能延迟送达多个事件，取消后只在磁盘版本再次变化时提示。
        if (_state.value.externalModificationDismissed && marker == dismissedExternalMarker) return
        if (marker == null) {
            // 磁盘文件已不存在：视为外部删除。
            markExternalModification()
            return
        }
        if (shouldIgnoreInternalWrite(marker)) return
        val baseline = cleanFingerprint ?: run {
            // 编辑器尚未挂载、基线未建立，无法用内容判定，保持保守策略。
            markExternalModification()
            return
        }
        val diskFingerprint = readDiskTextFingerprint(file, fileCharset)
        if (diskFingerprint != null && diskFingerprint == baseline) {
            // 磁盘内容与最近一次保存一致：只是元数据变化或补发事件，不算外部修改。
            lastInternalWriteMarker = marker
            return
        }
        markExternalModification()
    }

    /**
     * FUSE 上跨 uid 的写入（如 adb shell / 其他 App 直接 cp、mv）不一定向本进程
     * 投递 FileObserver 事件，只靠事件检测会漏。保存前用磁盘 stat 兜底比对：
     * 当前签名与最近一次已知写入不同时，先用内容指纹复核——内容一致说明只是
     * 元数据差异（touch / 保留内容的重写），放行保存；内容不同才算外部修改。
     * 宁可多读一次文件，也不静默覆盖别人的改动。
     */
    private fun hasDiskDivergedFromLastKnownWrite(): Boolean {
        if (isSavingInternally) return false
        val current = readCurrentWriteMarker() ?: return false
        val known = lastInternalWriteMarker ?: return false
        if (known.hasSameFileSignature(current)) return false
        val baseline = cleanFingerprint ?: return true
        val diskFingerprint = readDiskTextFingerprint(file, fileCharset) ?: return true
        if (diskFingerprint == baseline) {
            lastInternalWriteMarker = current
            return false
        }
        return true
    }

    /** 磁盘签名与最近一次内部写入一致时，无论事件何时送达都视为自家写入。 */
    private fun shouldIgnoreInternalWrite(marker: FileWriteMarker): Boolean {
        val internal = lastInternalWriteMarker ?: return false
        return internal.hasSameFileSignature(marker)
    }

    private fun FileWriteMarker.hasSameFileSignature(other: FileWriteMarker): Boolean {
        if (modifiedAt != other.modifiedAt || fileSize != other.fileSize) return false
        return fileKey == null || other.fileKey == null || fileKey == other.fileKey
    }
}

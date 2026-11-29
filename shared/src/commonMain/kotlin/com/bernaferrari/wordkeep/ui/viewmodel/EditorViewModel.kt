package com.bernaferrari.wordkeep.ui.viewmodel

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bernaferrari.wordkeep.data.repository.EditorDraft
import com.bernaferrari.wordkeep.data.repository.EditorDraftStore
import com.bernaferrari.wordkeep.data.repository.buildConflictCopyName
import com.bernaferrari.wordkeep.data.repository.platformEditorDraftStore
import com.bernaferrari.wordkeep.domain.model.Document
import com.bernaferrari.wordkeep.domain.repository.ConflictPolicy
import com.bernaferrari.wordkeep.domain.repository.DocumentRenameResult
import com.bernaferrari.wordkeep.domain.repository.DocumentSaveResult
import com.bernaferrari.wordkeep.domain.repository.IDocumentRepository
import com.bernaferrari.wordkeep.domain.repository.IFavoritesRepository
import com.bernaferrari.wordkeep.domain.repository.INoteMetadataRepository
import com.bernaferrari.wordkeep.ui.components.UserMessageManager
import com.bernaferrari.wordkeep.ui.screens.editor.EditorUndoRedoState
import com.bernaferrari.wordkeep.ui.screens.editor.commitTitleRenameIfNeeded
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import markor.shared.generated.resources.Res
import markor.shared.generated.resources.conflict_detected_message
import markor.shared.generated.resources.failed_to_rename
import markor.shared.generated.resources.failed_to_save
import markor.shared.generated.resources.saved
import markor.shared.generated.resources.saved_to_recovery_copy
import markor.shared.generated.resources.saved_metadata_pending
import okio.Path
import okio.Path.Companion.toPath
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.koin.core.annotation.KoinViewModel

data class EditorConflictState(
    val diskDocument: Document,
    val localContent: String,
    val conflictCopyPath: Path?,
)

@KoinViewModel
class EditorViewModel(
    private val documentRepository: IDocumentRepository,
    private val metadataRepository: INoteMetadataRepository,
    private val favoritesRepository: IFavoritesRepository,
    private val messageManager: UserMessageManager,
) : ViewModel() {
    var document by mutableStateOf<Document?>(null)
        private set
    var content by mutableStateOf(TextFieldValue())
        private set
    private var titleInputState = mutableStateOf("")
    // Monotonic revision bumped ONLY by user-driven title edits: programmatic normalization
    // after a rename or selecting a unique filename is not a fresh edit and must not veto saves.
    private var titleEditRevision = 0
    // Last title committed to disk (post-normalization), for title-only dirty detection.
    private var committedTitle by mutableStateOf("")
    var titleInput: String
        get() = titleInputState.value
        set(value) {
            titleInputState.value = value
            titleEditRevision++
        }

    /** Title-only edits not yet committed to disk — part of the dirty state. */
    val isTitleDirty: Boolean get() = titleInputState.value != committedTitle

    /** Programmatic title write — never counts as a user edit. */
    private fun setTitleProgrammatically(value: String) {
        titleInputState.value = value
    }
    var isLoading by mutableStateOf(true)
        private set
    var noteColor by mutableStateOf<Int?>(null)
        private set
    var isArchived by mutableStateOf(false)
        private set
    var conflictState by mutableStateOf<EditorConflictState?>(null)
        private set

    internal val undoRedo = EditorUndoRedoState(viewModelScope)
    private val writes = Mutex()
    private var autosave: Job? = null
    private var stringResolver: suspend (StringResource, Array<out Any>) -> String = { resource, args ->
        if (args.isEmpty()) getString(resource) else getString(resource, *args)
    }
    internal var draftStore: EditorDraftStore = platformEditorDraftStore

    private suspend fun resolveString(resource: StringResource, vararg args: Any): String =
        stringResolver(resource, args)

    private var loadedSessionKey: String? = null

    fun load(path: String, sessionId: String = "") {
        val sessionKey = "$sessionId:$path"
        if (loadedSessionKey == sessionKey && document != null) return
        viewModelScope.launch {
            writes.withLock {
                if (loadedSessionKey == sessionKey && document != null) return@withLock
                if (loadedSessionKey != sessionKey) {
                    // A dirty outgoing session must be saved before it can be discarded;
                    // if the save fails (or a conflict is live) stay on the old note.
                    // Title-only edits count as dirty too — they must never be silently dropped.
                    val titleDirty = titleInput != committedTitle
                    if (document != null && (content.text != document?.content || titleDirty)) {
                        if (!saveLocked(commitTitle = titleDirty, notifySuccess = false)) {
                            return@withLock
                        }
                        if (content.text != document?.content || isTitleDirty) return@withLock
                    } else if (conflictState != null) {
                        return@withLock
                    }
                    autosave?.cancel()
                    autosave = null
                    undoRedo.clear()
                    conflictState = null
                    document = null
                    content = TextFieldValue()
                    setTitleProgrammatically("")
                    committedTitle = ""
                    noteColor = null
                    isArchived = false
                    isLoading = true
                    loadedSessionKey = sessionKey
                }
                try {
                    documentRepository.loadDocument(path.toPath())?.let { loaded ->
                        var baseline = loaded
                        var editorText = loaded.content
                        // Same-tab reload recovery: restore journaled unsaved text scoped to
                        // exactly this path, using the journaled baseline for conflict detection.
                        var draft = draftStore.get(path)
                        if (draft != null && draft.base == draft.text) {
                            // No-op journal (e.g. left behind by an undo) — discard eagerly.
                            draftStore.remove(path)
                            draft = null
                        }
                        if (draft != null) {
                            if (draft.text == loaded.content) {
                                draftStore.remove(path)
                            } else {
                                baseline = loaded.copy(content = draft.base)
                                editorText = draft.text
                            }
                        }
                        content = TextFieldValue(editorText)
                        setTitleProgrammatically(
                            loaded.title.ifBlank {
                                com.bernaferrari.wordkeep.data.local.db.titleFromPath(loaded.path.toString())
                            },
                        )
                        committedTitle = titleInputState.value
                        val metadata = try {
                            metadataRepository.getNoteByPath(path)
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                            null
                        }
                        noteColor = metadata?.color
                        isArchived = metadata?.isArchived == true
                        document = baseline
                        if (draft != null && draft.text != loaded.content) {
                            // Persist the recovered draft through the ordinary save path so a
                            // concurrent external edit still produces a conflict copy.
                            autosave = viewModelScope.launch {
                                delay(500)
                                autosave = null
                                save()
                            }
                        }
                        try {
                            favoritesRepository.recordFileAccess(path)
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                        }
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    document = null
                    content = TextFieldValue()
                    setTitleProgrammatically("")
                    committedTitle = ""
                    loadedSessionKey = null
                } finally {
                    isLoading = false
                }
            }
        }
    }

    fun updateContent(value: TextFieldValue, trackTyping: Boolean = false) {
        val textChanged = content.text != value.text
        if (trackTyping) undoRedo.trackContentChange(content, value)
        content = value
        if (!textChanged) return
        // Same-tab reload recovery journal — synchronously recorded against the acknowledged
        // baseline so a refresh can restore exact text without touching the filesystem index.
        document?.let { doc ->
            if (value.text == doc.content) {
                // Back at the acknowledged baseline (e.g. undo): no journal may survive —
                // a stale draft would shadow a real external edit after a reload.
                draftStore.remove(doc.path.toString())
            } else {
                draftStore.put(doc.path.toString(), EditorDraft(base = doc.content, text = value.text))
            }
        }
        autosave?.cancel()
        if (conflictState != null) {
            autosave = null
            return
        }
        autosave = viewModelScope.launch {
            delay(2_000)
            autosave = null
            save()
        }
    }

    /**
     * Writes [local] into the conflict recovery copy without ever overwriting an externally
     * changed copy: a copy identical to the request is reused, a copy differing from the last
     * successfully written snapshot (or a vanished one) is left untouched and a new unique
     * sibling is created instead, otherwise the copy is updated guarded by FAIL_ON_CONFLICT.
     */
    private suspend fun ensureConflictCopy(conflict: EditorConflictState, local: String): Document? {
        val copyPath = conflict.conflictCopyPath
        if (copyPath != null) {
            val loaded = documentRepository.loadDocument(copyPath)
            if (loaded != null) {
                if (loaded.content == local) return loaded
                if (loaded.content == conflict.localContent) {
                    when (val result = documentRepository.saveDocument(
                        document = loaded,
                        content = local,
                        conflictPolicy = ConflictPolicy.FAIL_ON_CONFLICT,
                        existingConflictCopyPath = copyPath,
                    )) {
                        is DocumentSaveResult.Saved -> return result.document
                        is DocumentSaveResult.Failed -> return null
                        is DocumentSaveResult.Conflict -> Unit // raced — fall through to a new sibling
                    }
                }
                // else: externally edited — never overwrite, create a unique sibling below.
            }
        }
        val parent = conflict.diskDocument.path.parent ?: ".".toPath()
        return documentRepository.createDocument(
            parent / buildConflictCopyName(conflict.diskDocument.path.name),
            local,
        )
    }

    fun flushOnStop() {
        viewModelScope.launch {
            val saveNormally = writes.withLock {
                val conflict = conflictState
                if (conflict != null) {
                    try {
                        val copyDocument = ensureConflictCopy(conflict, content.text)
                        if (copyDocument != null) {
                            // Record the baseline as what the copy actually contains now —
                            // the user may have typed more while the write was suspended.
                            conflictState = conflict.copy(
                                conflictCopyPath = copyDocument.path,
                                localContent = copyDocument.content,
                            )
                        } else {
                            messageManager.error(resolveString(Res.string.failed_to_save))
                        }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        messageManager.error(resolveString(Res.string.failed_to_save))
                    }
                    false
                } else {
                    true
                }
            }
            if (saveNormally) save()
        }
    }

    suspend fun save(commitTitle: Boolean = false, notifySuccess: Boolean = false): Boolean =
        writes.withLock {
            val capturedText = content.text
            val capturedTitleRevision = titleEditRevision
            val saved = saveLocked(commitTitle, notifySuccess)
            if (!saved) return@withLock false
            // A fresh edit or user-driven title change that arrived while suspended must not
            // be treated as acknowledged — report the stale snapshot so callers can save again
            // instead of dropping the newer keystrokes.
            if (content.text != capturedText) return@withLock false
            if (commitTitle && titleEditRevision != capturedTitleRevision) return@withLock false
            true
        }

    private suspend fun saveLocked(commitTitle: Boolean = false, notifySuccess: Boolean = false): Boolean {
        if (conflictState != null) return false
        val previous = document ?: return true
        return try {
            var metadataPending = false
            val text = content.text
            if (previous.content != text) {
                when (val result = documentRepository.saveDocument(
                    document = previous,
                    content = text,
                    conflictPolicy = ConflictPolicy.PRESERVE_BOTH,
                )) {
                    is DocumentSaveResult.Saved -> {
                        document = result.document
                        metadataPending = !result.metadataSynced
                        // Rebase or clear the reload journal: remove only when the exact
                        // journaled text persisted; otherwise rebase pending text onto the
                        // newly acknowledged baseline.
                        val journalPath = previous.path.toString()
                        // Unconditional: an undo to the previous baseline during the suspended
                        // save deletes the journal key, yet after the save that undo is newly
                        // dirty and must be journaled even when no key currently exists.
                        if (content.text == result.document.content) {
                            draftStore.remove(journalPath)
                        } else {
                            draftStore.put(
                                journalPath,
                                EditorDraft(base = result.document.content, text = content.text),
                            )
                        }
                    }

                    is DocumentSaveResult.Conflict -> {
                        autosave?.cancel()
                        autosave = null
                        conflictState = EditorConflictState(
                            diskDocument = result.diskDocument,
                            localContent = text,
                            conflictCopyPath = result.conflictCopyPath,
                        )
                        return false
                    }

                    is DocumentSaveResult.Failed -> {
                        if (result.reason == DocumentSaveResult.FailureReason.NOT_FOUND) {
                            // The original vanished underneath the editor — never silently
                            // recreate it; preserve the draft in a unique recovery sibling.
                            val parent = previous.path.parent ?: ".".toPath()
                            val titleRevisionBeforeRecovery = titleEditRevision
                            val recovery = try {
                                documentRepository.createDocument(
                                    parent / buildConflictCopyName(previous.path.name),
                                    text,
                                )
                            } catch (error: CancellationException) {
                                throw error
                            } catch (_: Exception) {
                                null
                            }
                            if (recovery != null) {
                                draftStore.remove(previous.path.toString())
                                document = recovery
                                // Text typed while the save was suspended must travel with
                                // the editor onto the recovery path, rebased on what was
                                // actually persisted there.
                                if (content.text != text) {
                                    draftStore.put(
                                        recovery.path.toString(),
                                        EditorDraft(base = recovery.content, text = content.text),
                                    )
                                }
                                // Adopt the recovery title only when the user did not type a
                                // newer one while the recovery write was suspended.
                                if (titleEditRevision == titleRevisionBeforeRecovery) {
                                    setTitleProgrammatically(
                                        recovery.title.ifBlank {
                                            com.bernaferrari.wordkeep.data.local.db.titleFromPath(recovery.path.toString())
                                        },
                                    )
                                }
                                committedTitle = recovery.title
                                messageManager.info(
                                    resolveString(Res.string.saved_to_recovery_copy, recovery.path.toString())
                                )
                                return true
                            }
                        }
                        messageManager.error(resolveString(Res.string.failed_to_save))
                        return false
                    }
                }
            }
            if (commitTitle) {
                val title = titleInput
                val result = commitTitleRenameIfNeeded(title, document) { doc, name ->
                    when (val renameResult = documentRepository.renameDocument(doc, name)) {
                        is DocumentRenameResult.Renamed -> {
                            try {
                                favoritesRepository.updatePath(doc.path.toString(), renameResult.path.toString())
                            } catch (error: CancellationException) {
                                throw error
                            } catch (_: Exception) {
                            }
                            // Migrate the journal only after every suspension completed, so
                            // the latest typed text travels under the actual new path.
                            val existingDraft = draftStore.get(doc.path.toString())
                            if (existingDraft != null) {
                                draftStore.put(renameResult.path.toString(), existingDraft)
                                draftStore.remove(doc.path.toString())
                            }
                            if (!renameResult.fullySynced) metadataPending = true
                            renameResult.path
                        }

                        is DocumentRenameResult.Failed -> null
                    }
                }
                document = result.document
                if (titleInput == title) setTitleProgrammatically(result.updatedTitleInput)
                if (title.isNotBlank() && result.updatedPath == null &&
                    result.document?.title != title.trim()
                ) {
                    messageManager.error(resolveString(Res.string.failed_to_rename))
                    return false
                }
                committedTitle = result.updatedTitleInput
            }
            if (metadataPending) {
                messageManager.info(resolveString(Res.string.saved_metadata_pending))
            } else if (notifySuccess) {
                messageManager.success(resolveString(Res.string.saved))
            }
            true
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            messageManager.error(resolveString(Res.string.failed_to_save))
            false
        }
    }

    suspend fun resolveConflictKeepBoth(): Boolean = writes.withLock {
        val conflict = conflictState ?: return@withLock true
        val copyDocument = try {
            ensureConflictCopy(conflict, content.text)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        }
        if (copyDocument == null) {
            messageManager.error(resolveString(Res.string.failed_to_save))
            return@withLock false
        }

        autosave?.cancel()
        autosave = null
        draftStore.remove(conflict.diskDocument.path.toString())
        document = copyDocument
        setTitleProgrammatically(copyDocument.title.ifBlank { com.bernaferrari.wordkeep.data.local.db.titleFromPath(copyDocument.path.toString()) })
        committedTitle = titleInputState.value
        conflictState = null
        true
    }

    suspend fun resolveConflictLoadExternal(): Boolean = writes.withLock {
        val conflict = conflictState ?: return@withLock true
        // Re-read the original NOW — the disk snapshot captured at conflict time may be stale
        // or the file may have vanished; never discard local edits against unreadable disk.
        val fresh = try {
            documentRepository.loadDocument(conflict.diskDocument.path)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        }
        if (fresh == null) {
            messageManager.error(resolveString(Res.string.failed_to_save))
            return@withLock false
        }
        autosave?.cancel()
        autosave = null
        undoRedo.clear()
        // The local draft is discarded only after the external content loaded successfully.
        draftStore.remove(conflict.diskDocument.path.toString())
        document = fresh
        content = TextFieldValue(fresh.content)
        setTitleProgrammatically(fresh.title.ifBlank { com.bernaferrari.wordkeep.data.local.db.titleFromPath(fresh.path.toString()) })
        committedTitle = titleInputState.value
        conflictState = null
        true
    }

    suspend fun resolveConflictOverwrite(): Boolean = writes.withLock {
        val conflict = conflictState ?: return@withLock true
        // Guarded by FAIL_ON_CONFLICT against the last displayed disk snapshot: a newer
        // external edit refreshes the conflict instead of being silently overwritten,
        // and a vanished original is never blindly recreated.
        val result = try {
            documentRepository.saveDocument(
                document = conflict.diskDocument,
                content = content.text,
                conflictPolicy = ConflictPolicy.FAIL_ON_CONFLICT,
            )
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            messageManager.error(resolveString(Res.string.failed_to_save))
            return@withLock false
        }
        when (result) {
            is DocumentSaveResult.Saved -> {
                document = result.document
                conflict.conflictCopyPath?.let { copyPath ->
                    try {
                        documentRepository.deleteDocumentIfUnchanged(copyPath, conflict.localContent)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                    }
                }
                autosave?.cancel()
                autosave = null
                draftStore.remove(conflict.diskDocument.path.toString())
                conflictState = null
                true
            }

            is DocumentSaveResult.Conflict -> {
                // Newer external edit — refresh the snapshot and require confirmation again,
                // telling the user WHY they are being asked a second time.
                conflictState = conflict.copy(diskDocument = result.diskDocument)
                messageManager.info(resolveString(Res.string.conflict_detected_message))
                false
            }

            else -> {
                messageManager.error(resolveString(Res.string.failed_to_save))
                false
            }
        }
    }

    fun setColor(color: Int?) {
        viewModelScope.launch {
            writes.withLock {
                val path = document?.path?.toString() ?: return@withLock
                try {
                    metadataRepository.setColor(path, color)
                    noteColor = color
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    messageManager.error(resolveString(Res.string.failed_to_save))
                }
            }
        }
    }

    suspend fun setArchived(archived: Boolean): Boolean {
        return writes.withLock {
            val path = document?.path?.toString() ?: return@withLock false
            try {
                metadataRepository.setArchived(path, archived)
                isArchived = archived
                true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                messageManager.error(resolveString(Res.string.failed_to_save))
                false
            }
        }
    }

    internal companion object {
        fun createForTesting(
            documentRepository: IDocumentRepository,
            metadataRepository: INoteMetadataRepository,
            favoritesRepository: IFavoritesRepository,
            messageManager: UserMessageManager,
            stringResolver: suspend (StringResource, Array<out Any>) -> String = { resource, _ -> resource.key },
            draftStore: EditorDraftStore = platformEditorDraftStore,
        ): EditorViewModel = EditorViewModel(
            documentRepository = documentRepository,
            metadataRepository = metadataRepository,
            favoritesRepository = favoritesRepository,
            messageManager = messageManager,
        ).apply {
            this.stringResolver = stringResolver
            this.draftStore = draftStore
        }
    }
}

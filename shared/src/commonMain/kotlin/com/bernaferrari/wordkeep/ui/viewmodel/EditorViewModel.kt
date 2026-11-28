package com.bernaferrari.wordkeep.ui.viewmodel

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bernaferrari.wordkeep.data.repository.buildConflictCopyName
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
import markor.shared.generated.resources.failed_to_rename
import markor.shared.generated.resources.failed_to_save
import markor.shared.generated.resources.saved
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
    var titleInput by mutableStateOf("")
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

    private suspend fun resolveString(resource: StringResource, vararg args: Any): String =
        stringResolver(resource, args)

    private var loadedSessionKey: String? = null

    fun load(path: String, sessionId: Int = 0) {
        val sessionKey = "$sessionId:$path"
        if (loadedSessionKey == sessionKey && document != null) return
        viewModelScope.launch {
            writes.withLock {
                if (loadedSessionKey == sessionKey && document != null) return@withLock
                if (loadedSessionKey != sessionKey) {
                    autosave?.cancel()
                    autosave = null
                    undoRedo.clear()
                    conflictState = null
                    document = null
                    noteColor = null
                    isArchived = false
                    isLoading = true
                    loadedSessionKey = sessionKey
                }
                try {
                    documentRepository.loadDocument(path.toPath())?.let { loaded ->
                        content = TextFieldValue(loaded.content)
                        titleInput = loaded.title.ifBlank {
                            com.bernaferrari.wordkeep.data.local.db.titleFromPath(loaded.path.toString())
                        }
                        val metadata = try {
                            metadataRepository.getNoteByPath(path)
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                            null
                        }
                        noteColor = metadata?.color
                        isArchived = metadata?.isArchived == true
                        document = loaded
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

    fun flushOnStop() {
        viewModelScope.launch {
            val saveNormally = writes.withLock {
                val conflict = conflictState
                val copyPath = conflict?.conflictCopyPath
                if (conflict != null && copyPath != null) {
                    try {
                        val copyDocument = documentRepository.loadDocument(copyPath)
                            ?: Document.fromPath(copyPath)
                        if (copyDocument.content != content.text) {
                            documentRepository.saveDocument(
                                document = copyDocument,
                                content = content.text,
                                conflictPolicy = ConflictPolicy.OVERWRITE,
                                existingConflictCopyPath = copyPath,
                            )
                        }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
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
            if (conflictState != null) return@withLock false
            val previous = document ?: return@withLock true
            try {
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
                        }

                        is DocumentSaveResult.Conflict -> {
                            autosave?.cancel()
                            autosave = null
                            conflictState = EditorConflictState(
                                diskDocument = result.diskDocument,
                                localContent = text,
                                conflictCopyPath = result.conflictCopyPath,
                            )
                            return@withLock false
                        }

                        is DocumentSaveResult.Failed -> {
                            messageManager.error(resolveString(Res.string.failed_to_save))
                            return@withLock false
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
                                if (!renameResult.fullySynced) metadataPending = true
                                renameResult.path
                            }

                            is DocumentRenameResult.Failed -> null
                        }
                    }
                    document = result.document
                    if (titleInput == title) titleInput = result.updatedTitleInput
                    if (title.isNotBlank() && result.updatedPath == null &&
                        result.document?.title != title.trim()
                    ) {
                        messageManager.error(resolveString(Res.string.failed_to_rename))
                        return@withLock false
                    }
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
        val copyPath = conflict.conflictCopyPath
        val copyDocument = if (copyPath != null) {
            val currentCopy = documentRepository.loadDocument(copyPath) ?: Document.fromPath(copyPath)
            when (val result = documentRepository.saveDocument(
                document = currentCopy,
                content = content.text,
                conflictPolicy = ConflictPolicy.OVERWRITE,
                existingConflictCopyPath = copyPath,
            )) {
                is DocumentSaveResult.Saved -> result.document
                else -> {
                    messageManager.error(resolveString(Res.string.failed_to_save))
                    return@withLock false
                }
            }
        } else {
            val parent = conflict.diskDocument.path.parent ?: ".".toPath()
            val desiredPath = parent / buildConflictCopyName(conflict.diskDocument.path.name)
            documentRepository.createDocument(desiredPath, content.text) ?: run {
                messageManager.error(resolveString(Res.string.failed_to_save))
                return@withLock false
            }
        }

        autosave?.cancel()
        autosave = null
        document = copyDocument
        titleInput = copyDocument.title.ifBlank { com.bernaferrari.wordkeep.data.local.db.titleFromPath(copyDocument.path.toString()) }
        conflictState = null
        true
    }

    suspend fun resolveConflictLoadExternal(): Boolean = writes.withLock {
        val conflict = conflictState ?: return@withLock true
        val diskDocument = conflict.diskDocument
        autosave?.cancel()
        autosave = null
        undoRedo.clear()
        document = diskDocument
        content = TextFieldValue(diskDocument.content)
        titleInput = diskDocument.title.ifBlank { com.bernaferrari.wordkeep.data.local.db.titleFromPath(diskDocument.path.toString()) }
        conflictState = null
        true
    }

    suspend fun resolveConflictOverwrite(): Boolean = writes.withLock {
        val conflict = conflictState ?: return@withLock true
        when (val result = documentRepository.saveDocument(
            document = conflict.diskDocument,
            content = content.text,
            conflictPolicy = ConflictPolicy.OVERWRITE,
        )) {
            is DocumentSaveResult.Saved -> {
                document = result.document
                conflict.conflictCopyPath?.let { copyPath ->
                    try {
                        documentRepository.deleteDocument(copyPath)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                    }
                }
                autosave?.cancel()
                autosave = null
                conflictState = null
                true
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
        ): EditorViewModel = EditorViewModel(
            documentRepository = documentRepository,
            metadataRepository = metadataRepository,
            favoritesRepository = favoritesRepository,
            messageManager = messageManager,
        ).apply { this.stringResolver = stringResolver }
    }
}

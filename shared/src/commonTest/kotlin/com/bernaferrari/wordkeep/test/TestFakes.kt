package com.bernaferrari.wordkeep.test

import com.bernaferrari.wordkeep.domain.model.NoteLabel
import com.bernaferrari.wordkeep.domain.model.NoteMetadata
import com.bernaferrari.wordkeep.domain.repository.FileSortOrder
import com.bernaferrari.wordkeep.domain.repository.IFavoritesRepository
import com.bernaferrari.wordkeep.domain.repository.INoteMetadataRepository
import com.bernaferrari.wordkeep.domain.repository.ISettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

internal class InMemorySettingsRepository(
    notebookDirectory: String = "/Notebook",
    quickNoteFilePath: String = "/Notebook/quicknote.md",
    todoFilePath: String = "/Notebook/todo.txt",
) : ISettingsRepository {
    var failNextWrite: Boolean = false

    private val firstRun = MutableStateFlow(false)
    private val showHiddenFiles = MutableStateFlow(false)
    private val showFileExtensions = MutableStateFlow(true)
    private val sortOrder = MutableStateFlow(FileSortOrder.NEWEST)
    private val folderFirst = MutableStateFlow(true)
    private val showLineNumbers = MutableStateFlow(false)
    private val wordWrap = MutableStateFlow(true)
    private val autoFormat = MutableStateFlow(true)
    private val fontSize = MutableStateFlow(16)
    private val notebookDirectoryState = MutableStateFlow(notebookDirectory)
    private val quickNoteFilePathState = MutableStateFlow(quickNoteFilePath)
    private val todoFilePathState = MutableStateFlow(todoFilePath)
    private val appTheme = MutableStateFlow("auto")
    private val externalStorage = MutableStateFlow(false)

    override val isFirstRun: Flow<Boolean> = firstRun
    override val isFileBrowserShowHiddenFiles: Flow<Boolean> = showHiddenFiles
    override val isFileBrowserShowFileExtensions: Flow<Boolean> = showFileExtensions
    override val getFileBrowserSortOrder: Flow<FileSortOrder> = sortOrder
    override val isFileBrowserFolderFirst: Flow<Boolean> = folderFirst
    override val isShowLineNumbers: Flow<Boolean> = showLineNumbers
    override val isWordWrap: Flow<Boolean> = wordWrap
    override val isEditorAutoFormat: Flow<Boolean> = autoFormat
    override val getEditorFontSize: Flow<Int> = fontSize
    override val getNotebookDirectory: Flow<String> = notebookDirectoryState
    override val getQuickNoteFilePath: Flow<String> = quickNoteFilePathState
    override val getTodoFilePath: Flow<String> = todoFilePathState
    override val getAppTheme: Flow<String> = appTheme
    override val isExternalStorageEnabled: Flow<Boolean> = externalStorage

    private fun throwIfWriteFails() {
        if (failNextWrite) {
            failNextWrite = false
            throw IllegalStateException("Simulated settings write failure")
        }
    }

    override suspend fun setFirstRun(value: Boolean) = throwIfWriteFails().also { firstRun.value = value }
    override suspend fun setFileBrowserShowHiddenFiles(value: Boolean) = throwIfWriteFails().also { showHiddenFiles.value = value }
    override suspend fun setFileBrowserShowFileExtensions(value: Boolean) = throwIfWriteFails().also { showFileExtensions.value = value }
    override suspend fun setFileBrowserSortOrder(value: FileSortOrder) = throwIfWriteFails().also { sortOrder.value = value }
    override suspend fun setFileBrowserFolderFirst(value: Boolean) = throwIfWriteFails().also { folderFirst.value = value }
    override suspend fun setShowLineNumbers(value: Boolean) = throwIfWriteFails().also { showLineNumbers.value = value }
    override suspend fun setWordWrap(value: Boolean) = throwIfWriteFails().also { wordWrap.value = value }
    override suspend fun setEditorAutoFormat(value: Boolean) = throwIfWriteFails().also { autoFormat.value = value }
    override suspend fun setEditorFontSize(value: Int) = throwIfWriteFails().also { fontSize.value = value }
    override suspend fun setNotebookDirectory(value: String) = throwIfWriteFails().also { notebookDirectoryState.value = value }
    override suspend fun setQuickNoteFilePath(value: String) = throwIfWriteFails().also { quickNoteFilePathState.value = value }
    override suspend fun setTodoFilePath(value: String) = throwIfWriteFails().also { todoFilePathState.value = value }
    override suspend fun setAppTheme(value: String) = throwIfWriteFails().also { appTheme.value = value }
    override suspend fun setExternalStorageEnabled(value: Boolean) = throwIfWriteFails().also { externalStorage.value = value }
}

internal class InMemoryFavoritesRepository : IFavoritesRepository {
    private val favoritesState = MutableStateFlow<Set<String>>(emptySet())
    private val recentFilesState = MutableStateFlow<List<String>>(emptyList())

    override val favorites: Flow<Set<String>> = favoritesState
    override val recentFiles: Flow<List<String>> = recentFilesState

    override fun isFavorite(path: String): Flow<Boolean> = favorites.map { it.contains(path) }

    override suspend fun toggleFavorite(path: String) {
        favoritesState.value = favoritesState.value.toMutableSet().apply {
            if (!add(path)) remove(path)
        }
    }

    override suspend fun addFavorite(path: String) {
        favoritesState.value = favoritesState.value + path
    }

    override suspend fun removeFavorite(path: String) {
        favoritesState.value = favoritesState.value - path
    }

    override suspend fun updatePath(oldPath: String, newPath: String) {
        favoritesState.value = favoritesState.value.map { it.replaceMovedPath(oldPath, newPath) }.toSet()
        recentFilesState.value = recentFilesState.value.map { it.replaceMovedPath(oldPath, newPath) }
    }

    override suspend fun recordFileAccess(path: String) {
        recentFilesState.value = listOf(path) + recentFilesState.value.filter { it != path }.take(9)
    }

    override suspend fun clearRecentFiles() {
        recentFilesState.value = emptyList()
    }

    private fun String.replaceMovedPath(oldPath: String, newPath: String): String = when {
        this == oldPath -> newPath
        startsWith("$oldPath/") -> newPath + removePrefix(oldPath)
        else -> this
    }
}

internal class InMemoryNoteMetadataRepository : INoteMetadataRepository {
    val notesState = MutableStateFlow<Map<String, NoteMetadata>>(emptyMap())
    val upserts = mutableListOf<String>()
    val deletes = mutableListOf<String>()
    val recursiveDeletes = mutableListOf<String>()
    val pathUpdates = mutableListOf<Pair<String, String>>()

    var failNextUpsert: Boolean = false
    var failNextUpdatePath: Boolean = false
    var failNextDelete: Boolean = false

    private fun consumeFailure(flag: String): Boolean {
        val shouldFail = when (flag) {
            "upsert" -> failNextUpsert.also { if (it) failNextUpsert = false }
            "updatePath" -> failNextUpdatePath.also { if (it) failNextUpdatePath = false }
            else -> failNextDelete.also { if (it) failNextDelete = false }
        }
        return shouldFail
    }

    private fun throwIfFailure(flag: String) {
        if (consumeFailure(flag)) throw IllegalStateException("Simulated DB failure")
    }

    override fun observeNotes(): Flow<List<NoteMetadata>> = notesState.map { it.values.toList() }
    override fun observeLabels(): Flow<List<NoteLabel>> = notesState.map { notes ->
        notes.values.flatMap { it.labels }.distinctBy { it.name }
    }

    override suspend fun upsertFromContent(path: String, content: String, nowMillis: Long) {
        throwIfFailure("upsert")
        upserts += path
        val existing = notesState.value[path]
        notesState.value = notesState.value + (path to NoteMetadata(
            id = existing?.id ?: (notesState.value.size + 1L),
            path = path,
            title = content.lineSequence().firstOrNull()?.removePrefix("# ")?.ifBlank { null }
                ?: existing?.title ?: path.substringAfterLast('/').substringBeforeLast('.'),
            pinned = existing?.pinned == true,
            isArchived = existing?.isArchived == true,
            color = existing?.color,
            preview = content.take(150),
            labels = existing?.labels.orEmpty(),
            updatedAt = nowMillis,
        ))
    }

    override suspend fun upsertFromPath(path: String, nowMillis: Long) {
        throwIfFailure("upsert")
        upserts += path
        val existing = notesState.value[path]
        notesState.value = notesState.value + (path to NoteMetadata(
            id = existing?.id ?: (notesState.value.size + 1L),
            path = path,
            title = existing?.title ?: path.substringAfterLast('/').substringBeforeLast('.'),
            pinned = existing?.pinned == true,
            isArchived = existing?.isArchived == true,
            color = existing?.color,
            preview = existing?.preview,
            labels = existing?.labels.orEmpty(),
            updatedAt = nowMillis,
        ))
    }

    override suspend fun getNoteByPath(path: String): NoteMetadata? = notesState.value[path]

    override suspend fun updatePath(oldPath: String, newPath: String, nowMillis: Long) {
        throwIfFailure("updatePath")
        pathUpdates += oldPath to newPath
        val existing = notesState.value[oldPath] ?: return
        notesState.value = notesState.value - oldPath + (newPath to existing.copy(path = newPath, updatedAt = nowMillis))
    }

    override suspend fun deleteByPath(path: String) {
        throwIfFailure("delete")
        deletes += path
        notesState.value = notesState.value - path
    }

    override suspend fun deleteByPathRecursively(path: String) {
        throwIfFailure("delete")
        recursiveDeletes += path
        notesState.value = notesState.value.filterKeys { it != path && !it.startsWith("$path/") }
    }

    override suspend fun setLabelsForPath(path: String, labels: List<String>) {
        val existing = notesState.value[path] ?: return
        val labelObjects = labels.mapIndexed { index, name -> NoteLabel(index.toLong() + 1, name) }
        notesState.value = notesState.value + (path to existing.copy(labels = labelObjects))
    }

    override suspend fun setColor(path: String, color: Int?) {
        val existing = notesState.value[path] ?: return
        notesState.value = notesState.value + (path to existing.copy(color = color))
    }

    override suspend fun setArchived(path: String, archived: Boolean) {
        val existing = notesState.value[path] ?: return
        notesState.value = notesState.value + (path to existing.copy(isArchived = archived))
    }

    override suspend fun togglePinned(path: String, nowMillis: Long) {
        val existing = notesState.value[path] ?: return
        notesState.value = notesState.value + (path to existing.copy(pinned = !existing.pinned, updatedAt = nowMillis))
    }
}

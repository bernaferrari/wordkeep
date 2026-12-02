package com.bernaferrari.wordkeep.ui.viewmodel

import com.bernaferrari.wordkeep.data.repository.DocumentRenameRecovery
import com.bernaferrari.wordkeep.domain.repository.DocumentRenameResult
import markor.shared.generated.resources.failed_to_rename
import markor.shared.generated.resources.rename_sync_pending
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bernaferrari.wordkeep.domain.model.NoteLabel
import com.bernaferrari.wordkeep.domain.model.NoteMetadata
import com.bernaferrari.wordkeep.domain.repository.FileInfo
import com.bernaferrari.wordkeep.domain.repository.FileSortOrder
import com.bernaferrari.wordkeep.domain.repository.IFavoritesRepository
import com.bernaferrari.wordkeep.domain.repository.IFileRepository
import com.bernaferrari.wordkeep.domain.repository.INoteMetadataRepository
import com.bernaferrari.wordkeep.domain.repository.ISettingsRepository
import com.bernaferrari.wordkeep.domain.usecase.IndexNoteMetadataUseCase
import com.bernaferrari.wordkeep.ui.components.UserMessageManager
import com.bernaferrari.wordkeep.ui.viewmodel.filebrowser.FileBrowserActionController
import com.bernaferrari.wordkeep.ui.viewmodel.filebrowser.FileBrowserOperations
import com.bernaferrari.wordkeep.ui.viewmodel.filebrowser.FileSelectionController
import com.bernaferrari.wordkeep.ui.viewmodel.filebrowser.filterAndSortBrowserFiles
import com.bernaferrari.wordkeep.ui.viewmodel.filebrowser.NotebookSearchResult
import com.bernaferrari.wordkeep.ui.viewmodel.filebrowser.searchNotebook as searchNotebookFiles
import com.bernaferrari.wordkeep.util.nowMillis
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import markor.shared.generated.resources.Res
import markor.shared.generated.resources.failed_to_index_files
import markor.shared.generated.resources.failed_to_load_files
import markor.shared.generated.resources.failed_to_load_files_with_arg
import okio.Path
import okio.Path.Companion.toPath
import org.jetbrains.compose.resources.getString
import org.koin.core.annotation.KoinViewModel
import org.koin.core.annotation.Named

enum class FileFilterMode {
    ALL, FAVORITES, ARCHIVE, LABEL, TRASH
}

@KoinViewModel
class FileBrowserViewModel(
    private val fileRepository: IFileRepository,
    private val settingsRepository: ISettingsRepository,
    private val favoritesRepository: IFavoritesRepository,
    private val noteMetadataRepository: INoteMetadataRepository,
    renameRecovery: DocumentRenameRecovery,
    private val indexNoteMetadata: IndexNoteMetadataUseCase,
    @Named("default_notebook_path") private val defaultNotebookPath: String,
    private val messageManager: UserMessageManager,
) : ViewModel() {
    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()
    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()
    private val _files = MutableStateFlow<List<FileInfo>>(emptyList())
    val files: StateFlow<List<FileInfo>> = _files.asStateFlow()
    private val _trashFiles = MutableStateFlow<List<FileInfo>>(emptyList())
    val trashFiles: StateFlow<List<FileInfo>> = _trashFiles.asStateFlow()
    private val _hasLoadedFiles = MutableStateFlow(false)
    val hasLoadedFiles: StateFlow<Boolean> = _hasLoadedFiles.asStateFlow()
    private val _hasLoadedTrash = MutableStateFlow(false)
    val hasLoadedTrash: StateFlow<Boolean> = _hasLoadedTrash.asStateFlow()

    private val selectionController = FileSelectionController()
    val selectedFiles: StateFlow<Set<Path>> = selectionController.selectedFiles
    val isSelectionMode: StateFlow<Boolean> = selectionController.isSelectionMode
    private val operations = FileBrowserOperations(fileRepository, favoritesRepository, noteMetadataRepository, renameRecovery)
    private val actionController = FileBrowserActionController(
        operations = operations,
        messageManager = messageManager,
        files = _files,
        trashFiles = _trashFiles,
        refreshFiles = { refreshFiles() },
        loadTrashFiles = { loadTrashFiles() },
        clearSelection = { clearSelection() },
    )

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()
    val favorites: StateFlow<Set<String>> = favoritesRepository.favorites.stateIn(viewModelScope, SharingStarted.Lazily, emptySet())
    val recentFiles: StateFlow<List<String>> = favoritesRepository.recentFiles.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    private val foldersFirst = settingsRepository.isFileBrowserFolderFirst.stateIn(viewModelScope, SharingStarted.Lazily, true)
    val sortOrder: StateFlow<FileSortOrder> = settingsRepository.getFileBrowserSortOrder.stateIn(viewModelScope, SharingStarted.Lazily, FileSortOrder.NEWEST)
    val noteMetadataByPath: StateFlow<Map<String, NoteMetadata>> = noteMetadataRepository.observeNotes()
        .map { notes -> notes.associateBy { it.path } }
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyMap())
    private val _filterMode = MutableStateFlow(FileFilterMode.ALL)
    val filterMode: StateFlow<FileFilterMode> = _filterMode.asStateFlow()
    private val _currentLabel = MutableStateFlow<String?>(null)
    val currentLabel: StateFlow<String?> = _currentLabel.asStateFlow()
    val labels: StateFlow<List<NoteLabel>> = noteMetadataRepository.observeLabels().stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    val filteredFiles: StateFlow<List<FileInfo>> = combine(
        listOf<Flow<Any?>>(
            _files, _trashFiles, _filterMode, _searchQuery, favorites, noteMetadataByPath, sortOrder,
            _currentLabel, foldersFirst,
        )
    ) { getFilteredFiles() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private var currentPathString: String? = null
    private var indexJob: kotlinx.coroutines.Job? = null

    /**
     * Full-content notebook search on a background dispatcher: [path] is the effective
     * notebook root (blank falls back to the default), and failures propagate to the
     * caller so the UI can distinguish failure from an empty notebook.
     */
    internal suspend fun searchNotebook(path: String, query: String): NotebookSearchResult =
        withContext(Dispatchers.Default) {
            searchNotebookFiles(fileRepository, path.ifBlank { defaultNotebookPath }.toPath(), query)
        }

    suspend fun loadFiles(path: String?): String {
        _isLoading.value = true
        _errorMessage.value = null
        var resolvedPathString = path ?: defaultNotebookPath
        try {
            resolvedPathString = path?.takeIf { it.isNotEmpty() }
                ?: settingsRepository.getNotebookDirectory.first().ifEmpty { defaultNotebookPath }
            currentPathString = resolvedPathString
            if (path.isNullOrEmpty()) operations.ensureNotebookDirectory(resolvedPathString.toPath())
            refreshFiles()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            _errorMessage.value = getString(Res.string.failed_to_load_files_with_arg, e.message ?: "")
            messageManager.error(getString(Res.string.failed_to_load_files))
            if (_filterMode.value == FileFilterMode.TRASH) _hasLoadedTrash.value = true else _hasLoadedFiles.value = true
        } finally {
            _isLoading.value = false
        }
        if (_errorMessage.value != null || indexJob?.isActive == true) return resolvedPathString
        indexJob = viewModelScope.launch {
            try {
                val root = settingsRepository.getNotebookDirectory.first().ifEmpty { defaultNotebookPath }
                indexNoteMetadata(root.toPath())
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (_: Exception) {
                messageManager.error(getString(Res.string.failed_to_index_files))
            }
        }
        return resolvedPathString
    }

    private suspend fun refreshFiles() {
        val path = currentPathString?.toPath() ?: return
        val mode = _filterMode.value
        try {
            if (mode == FileFilterMode.TRASH) {
                loadTrashFiles()
            } else {
                val loaded = fileRepository.listFiles(path)
                if (currentPathString?.toPath() != path) return
                _files.value = loaded
                _hasLoadedFiles.value = true
            }
            if (currentPathString == path.toString() && mode == _filterMode.value) _errorMessage.value = null
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (error: Exception) {
            if (currentPathString == path.toString() && mode == _filterMode.value) {
                _errorMessage.value = getString(Res.string.failed_to_load_files_with_arg, error.message.orEmpty())
            }
        }
    }

    suspend fun loadTrashFiles() {
        _trashFiles.value = fileRepository.listTrash()
        _hasLoadedTrash.value = true
    }

    fun deleteFile(path: Path) {
        viewModelScope.launch {
            actionController.deleteFile(path, _filterMode.value == FileFilterMode.TRASH)
        }
    }

    fun restoreFile(path: Path) {
        viewModelScope.launch { actionController.restoreFile(path) }
    }

    fun emptyTrash() {
        viewModelScope.launch { actionController.emptyTrash() }
    }

    fun deleteSelectedFiles() {
        viewModelScope.launch {
            actionController.deleteSelected(
                selected = selectionController.selectedFiles.value.toList(),
                isTrashMode = _filterMode.value == FileFilterMode.TRASH,
            )
        }
    }

    fun createNewFile(
        parent: Path,
        name: String = "NewFile_${kotlin.random.Random.nextInt(1000)}.md",
        onCreated: ((Path) -> Unit)? = null
    ) {
        viewModelScope.launch {
            try {
                if (currentPathString == null) currentPathString = parent.toString()
                operations.createFile(parent, name)?.let { onCreated?.invoke(it) }
                refreshFiles()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    fun createNewFolder(parent: Path, name: String) {
        viewModelScope.launch {
            try {
                if (currentPathString == null) currentPathString = parent.toString()
                operations.createFolder(parent, name)
                refreshFiles()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    fun renameFile(path: Path, newName: String) {
        viewModelScope.launch {
            try {
                when (val renamed = operations.renameFile(path, newName)) {
                    is DocumentRenameResult.Failed -> messageManager.error(getString(Res.string.failed_to_rename))
                    is DocumentRenameResult.Renamed -> if (!renamed.fullySynced) {
                        messageManager.info(getString(Res.string.rename_sync_pending))
                    }
                }
                refreshFiles()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                messageManager.error(getString(Res.string.failed_to_rename))
            }
        }
    }

    fun toggleSelection(path: Path) = selectionController.toggle(path)
    fun enterSelectionMode(initialPath: Path) = selectionController.enter(initialPath)
    fun selectAll() = selectionController.selectAll(getFilteredFiles().map { it.path }.toSet())

    fun toggleSelectAll() {
        val allPaths = if (_filterMode.value == FileFilterMode.TRASH) {
            _trashFiles.value.map { it.path }.toSet()
        } else {
            getFilteredFiles().map { it.path }.toSet()
        }
        selectionController.toggleSelectAll(allPaths)
    }

    fun clearSelection() = selectionController.clear()
    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun toggleFavorite(path: String) {
        viewModelScope.launch {
            try {
                favoritesRepository.toggleFavorite(path)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    fun toggleFavoriteForSelected() {
        val paths = selectionController.selectedFiles.value.map { it.toString() }
        if (paths.isEmpty()) return
        val removeFromFavorites = paths.all(favorites.value::contains)
        viewModelScope.launch {
            try {
                paths.forEach { path ->
                    if (removeFromFavorites) favoritesRepository.removeFavorite(path) else favoritesRepository.addFavorite(path)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    fun isFavorite(path: String): Boolean = favorites.value.contains(path)

    fun recordFileAccess(path: String) {
        viewModelScope.launch {
            try {
                favoritesRepository.recordFileAccess(path)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    fun setFilterMode(mode: FileFilterMode) {
        if (mode != _filterMode.value) {
            // Prevent non-trash selected items from being permanently deleted
            // after switching to the trash filter tab.
            clearSelection()
        }
        _filterMode.value = mode
        viewModelScope.launch {
            try {
                refreshFiles()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    fun setSortOrder(order: FileSortOrder) {
        viewModelScope.launch {
            try {
                settingsRepository.setFileBrowserSortOrder(order)
                refreshFiles()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    fun setLabelFilter(label: String) {
        _currentLabel.value = label
        setFilterMode(FileFilterMode.LABEL)
    }

    fun getFilteredFiles(): List<FileInfo> = filterAndSortBrowserFiles(
        files = _files.value,
        trashFiles = _trashFiles.value,
        filterMode = _filterMode.value,
        searchQuery = _searchQuery.value,
        favorites = favorites.value,
        metadataByPath = noteMetadataByPath.value,
        sortOrder = sortOrder.value,
        currentLabel = _currentLabel.value,
        foldersFirst = foldersFirst.value,
    )

    fun togglePin(path: Path) {
        viewModelScope.launch {
            try {
                noteMetadataRepository.togglePinned(path.toString(), nowMillis())
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    fun setLabels(path: String, labels: List<String>) {
        viewModelScope.launch {
            try {
                operations.setLabels(path, labels)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    fun setColorForSelectedFiles(color: Int?) {
        viewModelScope.launch {
            try {
                val selected = selectionController.selectedFiles.value.toList()
                if (selected.isEmpty()) {
                    clearSelection()
                    return@launch
                }
                operations.setColorForFiles(selected, color)
                clearSelection()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }
}

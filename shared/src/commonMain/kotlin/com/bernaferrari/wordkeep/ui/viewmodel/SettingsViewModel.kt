package com.bernaferrari.wordkeep.ui.viewmodel

import com.bernaferrari.wordkeep.domain.repository.FileSortOrder
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bernaferrari.wordkeep.domain.repository.ISettingsRepository
import com.bernaferrari.wordkeep.domain.repository.IFileRepository
import com.bernaferrari.wordkeep.ui.theme.ThemePaletteOption
import com.bernaferrari.wordkeep.ui.theme.resolveThemePalette
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import okio.Path.Companion.toPath
import org.koin.core.annotation.KoinViewModel
import org.koin.core.annotation.Named

enum class ThemeModeOption(val token: String) {
    AUTO("auto"),
    LIGHT("light"),
    DARK("dark")
}

@KoinViewModel
class SettingsViewModel(
    private val settingsRepository: ISettingsRepository,
    private val fileRepository: IFileRepository,
    @Named("default_notebook_path") private val sharedNotebookPath: String,
    @Named("internal_notebook_path") private val privateNotebookPath: String
) : ViewModel() {
    private val themeMutex = Mutex()
    private val storageMutex = Mutex()

    val showLineNumbers = settingsRepository.isShowLineNumbers
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val wordWrap = settingsRepository.isWordWrap
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    val autoFormat = settingsRepository.isEditorAutoFormat
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    val appTheme = settingsRepository.getAppTheme
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "markor")

    val themeMode = settingsRepository.getAppTheme
        .map { parseThemeSelection(it).second }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ThemeModeOption.AUTO)

    val themePalette = settingsRepository.getAppTheme
        .map { parseThemeSelection(it).first }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ThemePaletteOption.DYNAMIC)

    // File Browser
    val fileBrowserShowHidden = settingsRepository.isFileBrowserShowHiddenFiles
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val fileBrowserShowExt = settingsRepository.isFileBrowserShowFileExtensions
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)
    val fileBrowserSortOrder = settingsRepository.getFileBrowserSortOrder
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), FileSortOrder.NAME)
    val fileBrowserFolderFirst = settingsRepository.isFileBrowserFolderFirst
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    // Editor
    val editorFontSize = settingsRepository.getEditorFontSize
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 16)

    // Storage
    val notebookDirectory = settingsRepository.getNotebookDirectory
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")
    val isExternalStorageEnabled = settingsRepository.isExternalStorageEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val quickNotePath = settingsRepository.getQuickNoteFilePath
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")
    val todoFilePath = settingsRepository.getTodoFilePath
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")

    fun setShowLineNumbers(value: Boolean) {
        viewModelScope.launch { settingsRepository.setShowLineNumbers(value) }
    }

    fun setWordWrap(value: Boolean) {
        viewModelScope.launch { settingsRepository.setWordWrap(value) }
    }

    fun setAutoFormat(value: Boolean) {
        viewModelScope.launch { settingsRepository.setEditorAutoFormat(value) }
    }

    fun setFileBrowserShowHidden(value: Boolean) {
        viewModelScope.launch { settingsRepository.setFileBrowserShowHiddenFiles(value) }
    }

    fun setFileBrowserShowExt(value: Boolean) {
        viewModelScope.launch { settingsRepository.setFileBrowserShowFileExtensions(value) }
    }

    fun setFileBrowserSortOrder(value: FileSortOrder) {
        viewModelScope.launch { settingsRepository.setFileBrowserSortOrder(value) }
    }

    fun setFileBrowserFolderFirst(value: Boolean) {
        viewModelScope.launch { settingsRepository.setFileBrowserFolderFirst(value) }
    }

    fun setEditorFontSize(value: Int) {
        viewModelScope.launch { settingsRepository.setEditorFontSize(value) }
    }

    fun setNotebookDirectory(value: String) {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch { settingsRepository.setNotebookDirectory(trimmed) }
    }

    fun setQuickNotePath(value: String) {
        viewModelScope.launch { settingsRepository.setQuickNoteFilePath(value) }
    }

    fun setTodoFilePath(value: String) {
        viewModelScope.launch { settingsRepository.setTodoFilePath(value) }
    }

    fun setThemeMode(mode: ThemeModeOption) {
        viewModelScope.launch {
            themeMutex.withLock {
                // Read the persisted theme rather than the WhileSubscribed flow, which
                // resets to defaults when collectors are inactive.
                val (palette, _) = parseThemeSelection(settingsRepository.getAppTheme.first())
                settingsRepository.setAppTheme("${palette.token} ${mode.token}")
            }
        }
    }

    fun setThemePalette(palette: ThemePaletteOption) {
        viewModelScope.launch {
            themeMutex.withLock {
                val (_, mode) = parseThemeSelection(settingsRepository.getAppTheme.first())
                settingsRepository.setAppTheme("${palette.token} ${mode.token}")
            }
        }
    }

    fun storageDestination(useSharedStorage: Boolean): String =
        if (useSharedStorage) sharedNotebookPath else privateNotebookPath

    fun switchStorageMode(useSharedStorage: Boolean, onResult: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            val switched = storageMutex.withLock {
                try {
                    val notebookPath = storageDestination(useSharedStorage).toPath()
                    if (fileRepository.isMissing(notebookPath)) {
                        val parent = notebookPath.parent ?: return@withLock false
                        fileRepository.createDirectory(parent, notebookPath.name)
                    }
                    if (!fileRepository.isDirectory(notebookPath)) return@withLock false

                    settingsRepository.setNotebookStorage(
                        isExternal = useSharedStorage,
                        directory = notebookPath.toString(),
                        todoPath = (notebookPath / "todo.txt").toString(),
                        quickNotePath = (notebookPath / "quicknote.md").toString(),
                    )
                    true
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    false
                }
            }
            onResult(switched)
        }
    }

    private fun parseThemeSelection(rawValue: String): Pair<ThemePaletteOption, ThemeModeOption> {
        if (rawValue.isBlank()) return ThemePaletteOption.DYNAMIC to ThemeModeOption.AUTO

        var palette = ThemePaletteOption.DYNAMIC
        var mode = ThemeModeOption.AUTO
        val tokens = rawValue
            .trim()
            .lowercase()
            .split(Regex("[\\s_\\-|]+"))
            .filter { it.isNotBlank() }

        tokens.forEach { token ->
            ThemePaletteOption.fromToken(token)?.let {
                palette = it
            }

            when (token) {
                "light" -> mode = ThemeModeOption.LIGHT
                "dark" -> mode = ThemeModeOption.DARK
                "system", "auto" -> mode = ThemeModeOption.AUTO
            }
        }

        return resolveThemePalette(palette) to mode
    }
}

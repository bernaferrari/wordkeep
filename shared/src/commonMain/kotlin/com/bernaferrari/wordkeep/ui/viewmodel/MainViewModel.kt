package com.bernaferrari.wordkeep.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bernaferrari.wordkeep.domain.repository.ISettingsRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import org.koin.core.annotation.KoinViewModel
import org.koin.core.annotation.Named

@KoinViewModel
class MainViewModel(
    private val settingsRepository: ISettingsRepository,
    @Named("default_notebook_path") private val defaultNotebookPath: String
) : ViewModel() {
    val notebookDirectory: StateFlow<String> = settingsRepository.getNotebookDirectory
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")

    private fun fallbackPath(fileName: String, notebookDir: String): String {
        val base = notebookDir.ifBlank { defaultNotebookPath }.trimEnd('/')
        return "$base/$fileName"
    }

    val quickNotePath: StateFlow<String> = combine(
        settingsRepository.getNotebookDirectory,
        settingsRepository.getQuickNoteFilePath,
    ) { notebookDir, quickNote ->
        quickNote.ifEmpty { fallbackPath("quicknote.md", notebookDir) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")

    val todoFilePath: StateFlow<String> = combine(
        settingsRepository.getNotebookDirectory,
        settingsRepository.getTodoFilePath,
    ) { notebookDir, todo ->
        todo.ifEmpty { fallbackPath("todo.txt", notebookDir) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")
}

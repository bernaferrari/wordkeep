package com.bernaferrari.wordkeep.ui.viewmodel.filebrowser

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okio.Path

internal class FileSelectionController {
    private val _selectedFiles = MutableStateFlow<Set<Path>>(emptySet())
    val selectedFiles: StateFlow<Set<Path>> = _selectedFiles.asStateFlow()

    private val _isSelectionMode = MutableStateFlow(false)
    val isSelectionMode: StateFlow<Boolean> = _isSelectionMode.asStateFlow()

    fun toggle(path: Path) {
        val currentSelection = _selectedFiles.value.toMutableSet()
        if (currentSelection.contains(path)) {
            currentSelection.remove(path)
        } else {
            currentSelection.add(path)
        }
        _selectedFiles.value = currentSelection
        _isSelectionMode.value = currentSelection.isNotEmpty()
    }

    fun enter(initialPath: Path) {
        _isSelectionMode.value = true
        _selectedFiles.value = setOf(initialPath)
    }

    fun selectAll(paths: Set<Path>) {
        _selectedFiles.value = paths
        _isSelectionMode.value = paths.isNotEmpty()
    }

    fun toggleSelectAll(paths: Set<Path>) {
        val allAreAlreadySelected = paths.isNotEmpty() &&
            _selectedFiles.value.size == paths.size &&
            _selectedFiles.value.containsAll(paths)

        if (allAreAlreadySelected) {
            clear()
        } else {
            selectAll(paths)
        }
    }

    fun clear() {
        _selectedFiles.value = emptySet()
        _isSelectionMode.value = false
    }
}

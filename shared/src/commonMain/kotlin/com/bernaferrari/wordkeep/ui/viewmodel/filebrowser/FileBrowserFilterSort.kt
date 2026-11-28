package com.bernaferrari.wordkeep.ui.viewmodel.filebrowser

import com.bernaferrari.wordkeep.domain.model.NoteMetadata
import com.bernaferrari.wordkeep.domain.repository.FileInfo
import com.bernaferrari.wordkeep.domain.repository.FileSortOrder
import com.bernaferrari.wordkeep.ui.viewmodel.FileFilterMode

internal fun filterAndSortBrowserFiles(
    files: List<FileInfo>,
    trashFiles: List<FileInfo>,
    filterMode: FileFilterMode,
    searchQuery: String,
    favorites: Set<String>,
    metadataByPath: Map<String, NoteMetadata>,
    sortOrder: FileSortOrder,
    currentLabel: String?,
    foldersFirst: Boolean,
): List<FileInfo> {
    if (filterMode == FileFilterMode.TRASH) {
        var result = trashFiles
        if (searchQuery.isNotBlank()) {
            result = result.filter { it.name.contains(searchQuery, ignoreCase = true) }
        }
        return result
    }

    var result = files

    if (filterMode == FileFilterMode.ARCHIVE) {
        result = result.filter { file ->
            metadataByPath[file.path.toString()]?.isArchived == true
        }
    } else if (filterMode == FileFilterMode.LABEL) {
        val label = currentLabel
        if (label != null) {
            result = result.filter { file ->
                val noteWithLabels = metadataByPath[file.path.toString()]
                noteWithLabels?.labels?.any { it.name == label } == true && noteWithLabels.isArchived != true
            }
        } else {
            result = result.filter { file ->
                metadataByPath[file.path.toString()]?.isArchived != true
            }
        }
    } else {
        result = result.filter { file ->
            metadataByPath[file.path.toString()]?.isArchived != true
        }
    }

    if (filterMode == FileFilterMode.FAVORITES) {
        result = result.filter { favorites.contains(it.path.toString()) }
    }

    if (searchQuery.isNotBlank()) {
        result = result.filter { it.name.contains(searchQuery, ignoreCase = true) }
    }

    return result.sortedWith(
        compareBy<FileInfo> { foldersFirst && !it.isDirectory }
            .thenByDescending { metadataByPath[it.path.toString()]?.pinned == true }
            .then(sortOrder.comparator()),
    )
}

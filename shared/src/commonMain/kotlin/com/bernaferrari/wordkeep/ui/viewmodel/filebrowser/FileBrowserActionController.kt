package com.bernaferrari.wordkeep.ui.viewmodel.filebrowser

import com.bernaferrari.wordkeep.domain.repository.FileInfo
import com.bernaferrari.wordkeep.domain.repository.IFileRepository
import com.bernaferrari.wordkeep.ui.components.UserMessageManager
import kotlinx.coroutines.flow.MutableStateFlow
import markor.shared.generated.resources.Res
import markor.shared.generated.resources.deleted_permanently
import markor.shared.generated.resources.failed_to_delete_permanently
import markor.shared.generated.resources.failed_to_delete_with_arg
import markor.shared.generated.resources.failed_to_empty_trash
import markor.shared.generated.resources.failed_to_empty_trash_with_arg
import markor.shared.generated.resources.failed_to_move_to_trash
import markor.shared.generated.resources.failed_to_restore_file
import markor.shared.generated.resources.failed_to_restore_with_arg
import markor.shared.generated.resources.file_restored
import markor.shared.generated.resources.moved_to_trash
import markor.shared.generated.resources.some_items_not_deleted
import markor.shared.generated.resources.trash_emptied
import okio.Path
import org.jetbrains.compose.resources.getString

internal class FileBrowserActionController(
    private val fileRepository: IFileRepository,
    private val operations: FileBrowserOperations,
    private val messageManager: UserMessageManager,
    private val files: MutableStateFlow<List<FileInfo>>,
    private val trashFiles: MutableStateFlow<List<FileInfo>>,
    private val refreshFiles: suspend () -> Unit,
    private val loadTrashFiles: suspend () -> Unit,
    private val clearSelection: () -> Unit,
) {
    suspend fun deleteFile(path: Path, isTrashMode: Boolean) {
        try {
            if (isTrashMode) {
                trashFiles.value = trashFiles.value.filterNot { it.path == path }
                if (operations.deleteTrashEntry(path)) {
                    operations.removeTrashMetadata(path)
                    messageManager.success(getString(Res.string.deleted_permanently))
                } else {
                    messageManager.error(getString(Res.string.failed_to_delete_permanently))
                }
            } else {
                files.value = files.value.filterNot { it.path == path }
                val destination = operations.moveToTrash(path)
                if (destination != null) {
                    operations.moveNoteMetadata(path, destination)
                    messageManager.success(getString(Res.string.moved_to_trash))
                } else {
                    messageManager.error(getString(Res.string.failed_to_move_to_trash))
                }
            }
            if (isTrashMode) loadTrashFiles() else refreshFiles()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            messageManager.error(getString(Res.string.failed_to_delete_with_arg, e.message ?: ""))
        }
    }

    suspend fun restoreFile(path: Path) {
        try {
            val destination = operations.restoreFromTrash(path)
            if (destination != null) {
                operations.moveNoteMetadata(path, destination)
                messageManager.success(getString(Res.string.file_restored))
            } else {
                messageManager.error(getString(Res.string.failed_to_restore_file))
            }
            refreshFiles()
            loadTrashFiles()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            messageManager.error(getString(Res.string.failed_to_restore_with_arg, e.message ?: ""))
        }
    }

    suspend fun emptyTrash() {
        try {
            val entries = fileRepository.listTrash()
            if (operations.emptyTrash()) {
                entries.forEach { operations.removeTrashMetadata(it.path) }
                messageManager.success(getString(Res.string.trash_emptied))
            } else {
                messageManager.error(getString(Res.string.failed_to_empty_trash))
            }
            loadTrashFiles()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            messageManager.error(getString(Res.string.failed_to_empty_trash_with_arg, e.message ?: ""))
        }
    }

    suspend fun deleteSelected(selected: List<Path>, isTrashMode: Boolean) {
        if (selected.isEmpty()) {
            clearSelection()
            return
        }
        try {
            var failures = 0
            val selectedSet = selected.toSet()
            if (isTrashMode) {
                trashFiles.value = trashFiles.value.filterNot { it.path in selectedSet }
                selected.forEach { path ->
                    if (operations.deleteTrashEntry(path)) operations.removeTrashMetadata(path) else failures++
                }
            } else {
                files.value = files.value.filterNot { it.path in selectedSet }
                selected.forEach { path ->
                    val destination = operations.moveToTrash(path)
                    if (destination == null) failures++ else operations.moveNoteMetadata(path, destination)
                }
            }
            clearSelection()
            if (isTrashMode) loadTrashFiles() else refreshFiles()
            if (failures > 0) {
                messageManager.error(getString(Res.string.some_items_not_deleted))
            } else {
                messageManager.success(getString(if (isTrashMode) Res.string.deleted_permanently else Res.string.moved_to_trash))
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            clearSelection()
            val reload = runCatching { if (isTrashMode) loadTrashFiles() else refreshFiles() }
            reload.exceptionOrNull()?.let { reloadError ->
                if (reloadError is kotlinx.coroutines.CancellationException) throw reloadError
            }
            messageManager.error(getString(Res.string.failed_to_delete_with_arg, e.message ?: ""))
        }
    }
}

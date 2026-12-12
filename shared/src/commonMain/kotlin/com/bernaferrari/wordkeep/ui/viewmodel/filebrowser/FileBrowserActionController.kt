package com.bernaferrari.wordkeep.ui.viewmodel.filebrowser

import com.bernaferrari.wordkeep.domain.repository.FileInfo
import com.bernaferrari.wordkeep.ui.components.UserMessageManager
import kotlinx.coroutines.flow.MutableStateFlow
import markor.shared.generated.resources.metadata_sync_failed
import markor.shared.generated.resources.Res
import markor.shared.generated.resources.deleted_permanently
import markor.shared.generated.resources.failed_to_delete_permanently
import markor.shared.generated.resources.failed_to_delete_with_arg
import markor.shared.generated.resources.trash_entries_skipped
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
import org.jetbrains.compose.resources.StringResource

internal class FileBrowserActionController(
    private val operations: FileBrowserOperations,
    private val messageManager: UserMessageManager,
    private val files: MutableStateFlow<List<FileInfo>>,
    private val trashFiles: MutableStateFlow<List<FileInfo>>,
    private val refreshFiles: suspend () -> Unit,
    private val loadTrashFiles: suspend () -> Unit,
    private val clearSelection: () -> Unit,
) {
    private suspend fun reportResult(synced: Boolean, success: StringResource) {
        if (synced) messageManager.success(getString(success))
        else messageManager.error(getString(Res.string.metadata_sync_failed))
    }

    suspend fun deleteFile(path: Path, isTrashMode: Boolean) {
        try {
            if (isTrashMode) {
                trashFiles.value = trashFiles.value.filterNot { it.path == path }
                if (operations.deleteTrashEntry(path)) {
                    reportResult(operations.removeTrashMetadata(path), Res.string.deleted_permanently)
                } else {
                    messageManager.error(getString(Res.string.failed_to_delete_permanently))
                }
            } else {
                files.value = files.value.filterNot { it.path == path }
                val destination = operations.moveToTrash(path)
                if (destination != null) {
                    reportResult(operations.moveNoteMetadata(path, destination), Res.string.moved_to_trash)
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
                reportResult(operations.moveNoteMetadata(path, destination), Res.string.file_restored)
            } else {
                messageManager.error(getString(Res.string.failed_to_restore_file))
            }
            refreshFiles()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            messageManager.error(getString(Res.string.failed_to_restore_with_arg, e.message ?: ""))
        }
    }

    suspend fun emptyTrash() {
        try {
            val result = operations.emptyTrash()
            var synced = true
            for (path in result.deletedPaths) {
                if (!operations.removeTrashMetadata(path)) synced = false
            }
            if (result.skipped == 0) {
                reportResult(synced, Res.string.trash_emptied)
            } else {
                messageManager.info(getString(Res.string.trash_entries_skipped, result.skipped))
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
            var synced = true
            val selectedSet = selected.toSet()
            if (isTrashMode) {
                trashFiles.value = trashFiles.value.filterNot { it.path in selectedSet }
                selected.forEach { path ->
                    if (!operations.deleteTrashEntry(path)) failures++
                    else if (!operations.removeTrashMetadata(path)) synced = false
                }
            } else {
                files.value = files.value.filterNot { it.path in selectedSet }
                selected.forEach { path ->
                    val destination = operations.moveToTrash(path)
                    if (destination == null) failures++
                    else if (!operations.moveNoteMetadata(path, destination)) synced = false
                }
            }
            clearSelection()
            if (isTrashMode) loadTrashFiles() else refreshFiles()
            if (failures > 0) {
                messageManager.error(getString(Res.string.some_items_not_deleted))
            } else {
                reportResult(synced, if (isTrashMode) Res.string.deleted_permanently else Res.string.moved_to_trash)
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

package com.bernaferrari.wordkeep.ui.viewmodel.filebrowser

import com.bernaferrari.wordkeep.domain.repository.IFavoritesRepository
import com.bernaferrari.wordkeep.domain.repository.IFileRepository
import com.bernaferrari.wordkeep.domain.repository.INoteMetadataRepository
import com.bernaferrari.wordkeep.data.repository.DocumentRenameRecovery
import com.bernaferrari.wordkeep.util.nowMillis
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import okio.Path

internal class FileBrowserOperations(
    private val fileRepository: IFileRepository,
    private val favoritesRepository: IFavoritesRepository,
    private val noteMetadataRepository: INoteMetadataRepository,
    private val renameRecovery: DocumentRenameRecovery,
) {
    /** Retry idempotent metadata writes once after the filesystem change has succeeded. */
    private suspend fun sync(block: suspend () -> Unit): Boolean {
        repeat(2) {
            try {
                block()
                return true
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // Report partial success to the browser if the second attempt also fails.
            }
        }
        return false
    }

    suspend fun moveNoteMetadata(from: Path, to: Path): Boolean {
        val source = from.toString()
        val notesSynced = sync {
            for (note in noteMetadataRepository.observeNotes().first()) {
                if (note.path == source || note.path.startsWith("$source/")) {
                    val destination = to.toString() + note.path.removePrefix(source)
                    noteMetadataRepository.updatePath(note.path, destination, note.updatedAt)
                }
            }
        }
        val favoritesSynced = sync { favoritesRepository.updatePath(source, to.toString()) }
        return notesSynced && favoritesSynced
    }

    suspend fun removeTrashMetadata(path: Path): Boolean {
        val source = path.toString()
        val notesSynced = sync { noteMetadataRepository.deleteByPathRecursively(source) }
        val favoritesSynced = sync {
            favoritesRepository.favorites.first().filter {
                it == source || it.startsWith("$source/")
            }.forEach { favoritesRepository.removeFavorite(it) }
        }
        return notesSynced && favoritesSynced
    }

    suspend fun ensureNotebookDirectory(path: Path) {
        val parent = path.parent ?: return
        if (fileRepository.isMissing(path) && fileRepository.isDirectory(parent)) {
            fileRepository.createDirectory(parent, path.name)
        }
    }

    suspend fun deleteTrashEntry(path: Path): Boolean = fileRepository.deleteTrashEntry(path)

    suspend fun moveToTrash(path: Path): Path? = fileRepository.moveToTrash(path)

    suspend fun restoreFromTrash(path: Path): Path? = fileRepository.restoreFromTrash(path)

    suspend fun emptyTrash() = fileRepository.emptyTrash()

    suspend fun createFile(parent: Path, name: String): Path? {
        val created = fileRepository.createFile(parent, name)
        if (created != null) {
            // An index scan can recreate this initial row from the new file.
            sync { noteMetadataRepository.upsertFromPath(created.toString(), nowMillis()) }
        }
        return created
    }

    suspend fun createFolder(parent: Path, name: String): Path? =
        fileRepository.createDirectory(parent, name)

    suspend fun renameFile(path: Path, newName: String) =
        renameRecovery.rename(path, newName, allowDirectory = true)

    suspend fun setLabels(path: String, labels: List<String>) {
        val existing = noteMetadataRepository.getNoteByPath(path)
        if (existing == null) {
            noteMetadataRepository.upsertFromPath(path, nowMillis())
        }
        noteMetadataRepository.setLabelsForPath(path, labels)
    }

    suspend fun setColorForFiles(paths: List<Path>, color: Int?) {
        val now = nowMillis()
        paths.forEach { path ->
            if (fileRepository.isDirectory(path)) return@forEach
            val pathString = path.toString()
            if (noteMetadataRepository.getNoteByPath(pathString) == null) {
                noteMetadataRepository.upsertFromPath(pathString, now)
            }
            noteMetadataRepository.setColor(pathString, color)
        }
    }
}

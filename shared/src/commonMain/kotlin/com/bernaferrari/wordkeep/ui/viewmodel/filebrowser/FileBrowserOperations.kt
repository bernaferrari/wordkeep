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
    suspend fun moveNoteMetadata(from: Path, to: Path) {
        val source = from.toString()
        val notes = bestEffort { noteMetadataRepository.observeNotes().first().map { it.path } } ?: emptyList()
        for (path in notes) {
            if (path == source || path.startsWith("$source/")) {
                val destination = to.toString() + path.removePrefix(source)
                bestEffort { noteMetadataRepository.updatePath(path, destination, nowMillis()) }
            }
        }
        bestEffort { favoritesRepository.updatePath(source, to.toString()) }
    }

    private suspend fun <T> bestEffort(block: suspend () -> T): T? = try {
        block()
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        null
    }

    suspend fun removeTrashMetadata(path: Path) {
        val source = path.toString()
        bestEffort { noteMetadataRepository.deleteByPathRecursively(source) }
        val favorites = bestEffort { favoritesRepository.favorites.first() } ?: emptySet()
        favorites.filter {
            it == source || it.startsWith("$source/")
        }.forEach { bestEffort { favoritesRepository.removeFavorite(it) } }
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
            bestEffort { noteMetadataRepository.upsertFromPath(created.toString(), nowMillis()) }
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

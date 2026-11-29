package com.bernaferrari.wordkeep.ui.viewmodel.filebrowser

import com.bernaferrari.wordkeep.domain.repository.IFavoritesRepository
import com.bernaferrari.wordkeep.domain.repository.IFileRepository
import com.bernaferrari.wordkeep.domain.repository.INoteMetadataRepository
import com.bernaferrari.wordkeep.domain.repository.ISettingsRepository
import com.bernaferrari.wordkeep.util.nowMillis
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import okio.Path
import okio.Path.Companion.toPath

internal class FileBrowserOperations(
    private val fileRepository: IFileRepository,
    private val favoritesRepository: IFavoritesRepository,
    private val noteMetadataRepository: INoteMetadataRepository,
    private val settingsRepository: ISettingsRepository,
    private val defaultNotebookPath: String,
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


    suspend fun resolveNotebookPath(pathString: String): String {
        val path = pathString.toPath()
        val parent = path.parent
        if (fileRepository.isDirectory(path)) return pathString
        if (parent != null && fileRepository.isDirectory(parent)) {
            fileRepository.createDirectory(parent, path.name)
            if (fileRepository.isDirectory(path)) return pathString
        }
        return pathString
    }

    suspend fun deleteTrashEntry(path: Path): Boolean = fileRepository.deleteTrashEntry(path)

    suspend fun moveToTrash(path: Path): Path? = fileRepository.moveToTrash(path)

    suspend fun restoreFromTrash(path: Path): Path? = fileRepository.restoreFromTrash(path)

    suspend fun emptyTrash(): Boolean = fileRepository.emptyTrash()

    suspend fun createFile(parent: Path, name: String): Path? {
        val created = fileRepository.createFile(parent, name)
        if (created != null) {
            bestEffort { noteMetadataRepository.upsertFromPath(created.toString(), nowMillis()) }
        }
        return created
    }

    suspend fun createFolder(parent: Path, name: String): Path? =
        fileRepository.createDirectory(parent, name)

    suspend fun renameFile(path: Path, newName: String): Path? {
        val renamedPath = fileRepository.renameFile(path, newName)
        if (renamedPath != null) {
            moveNoteMetadata(path, renamedPath)
            updateConfiguredFilePaths(path, renamedPath)
        }
        return renamedPath
    }

    private suspend fun updateConfiguredFilePaths(from: Path, to: Path) {
        val source = from.toString()
        suspend fun movedPath(configuredPath: String): String? = when {
            configuredPath == source -> to.toString()
            configuredPath.startsWith("$source/") -> to.toString() + configuredPath.removePrefix(source)
            else -> null
        }

        val notebook = bestEffort { settingsRepository.getNotebookDirectory.first() }
            ?.ifBlank { defaultNotebookPath }
            ?: defaultNotebookPath

        val quickNotePath = bestEffort { settingsRepository.getQuickNoteFilePath.first() }
        if (quickNotePath != null) {
            movedPath(quickNotePath.ifEmpty { "$notebook/quicknote.md" })?.let { moved ->
                bestEffort { settingsRepository.setQuickNoteFilePath(moved) }
            }
        }

        val todoPath = bestEffort { settingsRepository.getTodoFilePath.first() }
        if (todoPath != null) {
            movedPath(todoPath.ifEmpty { "$notebook/todo.txt" })?.let { moved ->
                bestEffort { settingsRepository.setTodoFilePath(moved) }
            }
        }
    }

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

package com.bernaferrari.wordkeep.appfunctions

import androidx.annotation.RequiresApi
import androidx.appfunctions.AppFunctionAppUnknownException
import androidx.appfunctions.AppFunctionDeclaration
import androidx.appfunctions.AppFunctionElementNotFoundException
import androidx.appfunctions.AppFunctionInvalidArgumentException
import androidx.appfunctions.AppFunctionSerializable
import androidx.appfunctions.AppFunctionService
import androidx.appfunctions.AppFunctionServiceEntryPoint
import com.bernaferrari.wordkeep.domain.model.isNoteFileName
import com.bernaferrari.wordkeep.domain.repository.FileInfo
import com.bernaferrari.wordkeep.domain.repository.DocumentSaveResult
import com.bernaferrari.wordkeep.domain.repository.IDocumentRepository
import com.bernaferrari.wordkeep.domain.repository.IFileRepository
import com.bernaferrari.wordkeep.domain.repository.ISettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import okio.Path
import okio.Path.Companion.toPath
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.koin.core.qualifier.named

/**
 * Exposes Markor note-taking capabilities to Android AppFunctions (on-device AI agents).
 */
@RequiresApi(36)
@AppFunctionServiceEntryPoint(serviceName = "WordkeepAppFunctionService", appFunctionXmlFileName = "wordkeep_functions")
abstract class NoteFunctions : AppFunctionService(), KoinComponent {
    private val fileRepository by inject<IFileRepository>()
    private val documentRepository by inject<IDocumentRepository>()
    private val settingsRepository by inject<ISettingsRepository>()
    private val defaultNotebookPath by inject<String>(named("default_notebook_path"))

    /** A note returned by AppFunctions. */
    @AppFunctionSerializable(isDescribedByKDoc = true)
    data class Note(
        /** The absolute file path, used as a stable identifier. */
        val id: String,
        /** The note title (filename without extension). */
        val title: String,
        /** The note body content. */
        val content: String,
    )

    /**
     * Lists all notes in the user's notebook directory.
     *
     * @return All notes, or null if the notebook is empty.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun listNotes(): List<Note>? {
        val notes = listNoteFiles().map { file -> file.toNote() }
        return notes.ifEmpty { null }
    }

    /**
     * Creates a new markdown note in the user's notebook.
     *
     * @param title The title of the note (used as the filename).
     * @param content The note body content. Defaults to empty.
     * @return The created note.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun createNote(
        title: String,
        content: String?,
    ): Note {
        if (title.isBlank()) {
            throw AppFunctionInvalidArgumentException("Title cannot be blank")
        }

        val noteContent = content.orEmpty()
        val notebook = getNotebookPath()
        val fileName = "${sanitizeFileName(title)}.md"
        val path = fileRepository.createFileWithContent(notebook, fileName, noteContent)
            ?: throw AppFunctionAppUnknownException("Failed to create note")

        return Note(
            id = path.toString(),
            title = title.trim(),
            content = noteContent,
        )
    }

    /**
     * Searches notes by filename or content within the notebook.
     *
     * @param query The search term to match against note titles and content.
     * @return Matching notes.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun searchNotes(
        query: String,
    ): List<Note> {
        if (query.isBlank()) {
            throw AppFunctionInvalidArgumentException("Search query cannot be blank")
        }

        val matches = fileRepository.listFilesRecursively(getNotebookPath(), includePreview = false)
            .filter { file ->
                isNoteFile(file) && (file.name.contains(query, ignoreCase = true) ||
                    fileRepository.readText(file.path)?.contains(query, ignoreCase = true) == true)
            }

        if (matches.isEmpty()) {
            throw AppFunctionElementNotFoundException("No notes found matching: $query")
        }

        return matches.map { it.toNote() }
    }

    /**
     * Appends text to the Quick Note scratchpad.
     *
     * @param text The text to append to the quick note.
     * @return The updated quick note.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun appendToQuickNote(
        text: String,
    ): Note {
        if (text.isBlank()) {
            throw AppFunctionInvalidArgumentException("Text to append cannot be blank")
        }

        val quickNotePath = settingsRepository.getQuickNoteFilePath.first()
        val path: Path
        var persistQuickNotePath = false
        if (quickNotePath.isNotEmpty()) {
            path = quickNotePath.toPath()
        } else {
            val notebook = getNotebookPath()
            val defaultPath = notebook / "quicknote.md"
            path = if (documentRepository.documentExists(defaultPath)) {
                defaultPath
            } else {
                fileRepository.createFileWithContent(notebook, "quicknote.md", "")
                    ?: throw AppFunctionAppUnknownException("Failed to create quick note")
            }
            persistQuickNotePath = true
        }

        if (!documentRepository.documentExists(path)) {
            documentRepository.createDocument(path, "")
                ?: throw AppFunctionAppUnknownException("Failed to create quick note")
        }
        if (persistQuickNotePath) {
            try {
                settingsRepository.setQuickNoteFilePath(path.toString())
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }

        val document = documentRepository.loadDocument(path)
            ?: throw AppFunctionAppUnknownException("Failed to load quick note")
        val updated = if (document.content.isEmpty()) text else "${document.content}\n$text"
        val result = documentRepository.saveDocument(document, updated)
        if (result !is DocumentSaveResult.Saved) {
            throw AppFunctionAppUnknownException("Failed to save quick note")
        }

        return Note(
            id = path.toString(),
            title = "Quick Note",
            content = updated,
        )
    }

    private suspend fun getNotebookPath(): Path {
        val configured = settingsRepository.getNotebookDirectory.first()
        val path = configured.ifEmpty { defaultNotebookPath }
        return path.toPath()
    }

    private suspend fun listNoteFiles(): List<FileInfo> {
        val notebook = getNotebookPath()
        return fileRepository.listFilesRecursively(notebook).filter { isNoteFile(it) }
    }

    private suspend fun FileInfo.toNote(): Note {
        val body = preview ?: fileRepository.readText(path).orEmpty().take(MAX_PREVIEW_LENGTH)
        return Note(
            id = path.toString(),
            title = com.bernaferrari.wordkeep.data.local.db.titleFromPath(path.toString()),
            content = body,
        )
    }

    private fun isNoteFile(fileInfo: FileInfo): Boolean {
        return isNoteFileName(fileInfo.name)
    }

    private fun sanitizeFileName(title: String): String {
        val sanitized = title.trim()
            .replace(Regex("""[\\/:*?"<>|]"""), "_")
        return if (sanitized.isEmpty() || sanitized == "." || sanitized == "..") "note" else sanitized
    }

    private companion object {
        const val MAX_PREVIEW_LENGTH = 500
    }
}
package com.bernaferrari.wordkeep.domain.usecase

import com.bernaferrari.wordkeep.di.NotebookPaths
import com.bernaferrari.wordkeep.domain.repository.IFavoritesRepository
import com.bernaferrari.wordkeep.domain.repository.IFileRepository
import com.bernaferrari.wordkeep.domain.repository.ISettingsRepository
import okio.Path
import okio.Path.Companion.toPath
import org.koin.core.annotation.Single

@Single
class InitializeNotebookUseCase(
    private val settingsRepository: ISettingsRepository,
    private val fileRepository: IFileRepository,
    private val favoritesRepository: IFavoritesRepository,
    private val notebookPaths: NotebookPaths,
) {
    suspend operator fun invoke(isExternal: Boolean, internalFilesDir: String) {

        val notebookDir = if (isExternal) {
            notebookPaths.shared
        } else {
            val trimmedInternal = internalFilesDir.trimEnd('/')
            val trimmedPrivate = notebookPaths.private.trimEnd('/')
            when {
                trimmedInternal.isEmpty() -> notebookPaths.private
                trimmedInternal == trimmedPrivate -> notebookPaths.private
                else -> "$trimmedInternal/Notebook"
            }
        }
        val todoPath = (notebookDir.toPath() / "todo.txt").toString()
        val quicknotePath = (notebookDir.toPath() / "quicknote.md").toString()

        // Disk setup must complete before ANY settings persist — including the storage
        // flag itself: a partial failure leaves settings untouched so onboarding retries.
        initializeDefaultFiles(notebookDir.toPath(), todoPath, quicknotePath)

        settingsRepository.setExternalStorageEnabled(isExternal)
        settingsRepository.setNotebookDirectory(notebookDir)
        settingsRepository.setTodoFilePath(todoPath)
        settingsRepository.setQuickNoteFilePath(quicknotePath)
    }

    private suspend fun initializeDefaultFiles(
        notebookDir: Path,
        todoPath: String,
        quicknotePath: String,
    ) {
        val notebookParent = notebookDir.parent ?: notebookDir
        // Ensure notebook root exists without renaming an existing directory.
        if (fileRepository.getFileInfo(notebookDir) == null) {
            fileRepository.createDirectory(notebookParent, notebookDir.name)
        }
        if (!fileRepository.isDirectory(notebookDir)) {
            throw okio.IOException("Notebook directory unavailable: $notebookDir")
        }

        val todoName = todoPath.toPath().name
        val quickName = quicknotePath.toPath().name
        val todoTarget = notebookDir / todoName
        val quickTarget = notebookDir / quickName
        val todoExisting = fileRepository.getFileInfo(todoTarget)
        val quickExisting = fileRepository.getFileInfo(quickTarget)

        // Only seed defaults once — re-running after refresh must not clobber user notes.
        val todoFilePath = todoExisting?.path ?: fileRepository.createFileWithContent(
            notebookDir,
            todoName,
            DEFAULT_TODO_CONTENT,
        )

        val quicknoteFilePath = quickExisting?.path ?: fileRepository.createFileWithContent(
            notebookDir,
            quickName,
            DEFAULT_QUICKNOTE_CONTENT,
        )

        // The exact seed paths must exist as regular files before settings persist.
        if (todoFilePath == null || todoFilePath != todoTarget || !fileRepository.isFile(todoTarget)) {
            throw okio.IOException("Failed to initialize $todoTarget")
        }
        if (quicknoteFilePath == null || quicknoteFilePath != quickTarget || !fileRepository.isFile(quickTarget)) {
            throw okio.IOException("Failed to initialize $quickTarget")
        }

        // Only favorite newly created files — re-running must not re-favorite files
        // the user explicitly unfavorited.
        if (todoExisting == null) {
            favoritesRepository.addFavorite(todoFilePath.toString())
        }
        if (quickExisting == null) {
            favoritesRepository.addFavorite(quicknoteFilePath.toString())
        }
    }

    private companion object {
        const val DEFAULT_TODO_CONTENT = """# Todo List

## Inbox
- [ ] Welcome to Wordkeep!
- [ ] Try creating your first todo item

## Today

## This Week
"""
        const val DEFAULT_QUICKNOTE_CONTENT = """# Quick Note

Welcome to Wordkeep! This is your quick note file for jotting down thoughts.

## Ideas
- 

## Tasks
- 

## Notes
- 
"""
    }
}
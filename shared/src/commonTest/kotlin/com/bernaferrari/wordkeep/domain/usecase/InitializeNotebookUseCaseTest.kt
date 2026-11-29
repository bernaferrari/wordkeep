package com.bernaferrari.wordkeep.domain.usecase

import com.bernaferrari.wordkeep.data.repository.FileRepository
import com.bernaferrari.wordkeep.di.NotebookPaths
import com.bernaferrari.wordkeep.test.InMemoryFavoritesRepository
import com.bernaferrari.wordkeep.test.InMemorySettingsRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InitializeNotebookUseCaseTest {
    private class Fixture(
        val fs: FakeFileSystem,
        val settings: InMemorySettingsRepository,
        val favorites: InMemoryFavoritesRepository,
        val useCase: InitializeNotebookUseCase,
    )

    private fun fixture(paths: NotebookPaths): Fixture {
        val fs = FakeFileSystem()
        val settings = InMemorySettingsRepository()
        val favorites = InMemoryFavoritesRepository()
        val files = FileRepository.createForTesting(settingsRepository = settings, fileSystem = fs)
        return Fixture(fs, settings, favorites, InitializeNotebookUseCase(settings, files, favorites, paths))
    }

    @Test
    fun webStyleInternalDirDoesNotDoubleNotebook() = runTest {
        val fixture = fixture(NotebookPaths(private = "/Notebook", shared = "/shared"))

        fixture.useCase(isExternal = false, internalFilesDir = "/Notebook")

        assertEquals("/Notebook", fixture.settings.getNotebookDirectory.first())
        assertTrue(fixture.fs.exists("/Notebook/todo.txt".toPath()))
        assertFalse(fixture.fs.exists("/Notebook/Notebook".toPath()))
    }

    @Test
    fun standardInternalDirAppendsNotebook() = runTest {
        val fixture = fixture(NotebookPaths(private = "/app/files/Notebook", shared = "/shared"))

        fixture.useCase(isExternal = false, internalFilesDir = "/app/files")

        assertEquals("/app/files/Notebook", fixture.settings.getNotebookDirectory.first())
        assertTrue(fixture.fs.exists("/app/files/Notebook/todo.txt".toPath()))
    }

    @Test
    fun blockedRootPreservesSettingsAndRetrySucceeds() = runTest {
        // Sentinel initial settings prove nothing was persisted when disk setup fails.
        val fs = FakeFileSystem()
        val settings = InMemorySettingsRepository(
            notebookDirectory = "/sentinel",
            quickNoteFilePath = "/sentinel/quicknote.md",
            todoFilePath = "/sentinel/todo.txt",
        )
        val favorites = InMemoryFavoritesRepository()
        val files = FileRepository.createForTesting(settingsRepository = settings, fileSystem = fs)
        val useCase = InitializeNotebookUseCase(settings, files, favorites, NotebookPaths(private = "/Notebook", shared = "/shared"))
        // A regular file blocking the notebook root genuinely cannot become a directory.
        fs.write("/Notebook".toPath()) { writeUtf8("blocker") }

        val failed = runCatching { useCase(isExternal = false, internalFilesDir = "/Notebook") }

        assertTrue(failed.isFailure, "initialization must fail when the root cannot be created")
        assertEquals("/sentinel", settings.getNotebookDirectory.first(),
            "no settings may persist when disk setup fails")
        assertEquals("/sentinel/todo.txt", settings.getTodoFilePath.first())
        assertEquals("/sentinel/quicknote.md", settings.getQuickNoteFilePath.first())

        // Clearing the blocker and retrying must complete the full initialization.
        fs.delete("/Notebook".toPath())
        useCase(isExternal = false, internalFilesDir = "/Notebook")

        assertEquals("/Notebook", settings.getNotebookDirectory.first())
        assertTrue(fs.exists("/Notebook/todo.txt".toPath()))
        assertTrue(fs.exists("/Notebook/quicknote.md".toPath()))
    }

    @Test
    fun blockedSharedTargetPreservesExternalFlagAndPaths() = runTest {
        val fs = FakeFileSystem()
        val settings = InMemorySettingsRepository(
            notebookDirectory = "/sentinel",
            quickNoteFilePath = "/sentinel/quicknote.md",
            todoFilePath = "/sentinel/todo.txt",
        )
        val favorites = InMemoryFavoritesRepository()
        val files = FileRepository.createForTesting(settingsRepository = settings, fileSystem = fs)
        val useCase = InitializeNotebookUseCase(settings, files, favorites, NotebookPaths(private = "/Notebook", shared = "/shared"))
        assertFalse(settings.isExternalStorageEnabled.first())
        // Shared target blocked by a regular file.
        fs.write("/shared".toPath()) { writeUtf8("blocker") }

        val failed = runCatching { useCase(isExternal = true, internalFilesDir = "/app/files") }

        assertTrue(failed.isFailure, "blocked shared target must fail initialization")
        assertFalse(settings.isExternalStorageEnabled.first(),
            "the external flag must not persist when disk setup fails")
        assertEquals("/sentinel", settings.getNotebookDirectory.first())
        assertEquals("/sentinel/todo.txt", settings.getTodoFilePath.first())
        assertEquals("/sentinel/quicknote.md", settings.getQuickNoteFilePath.first())
    }

    @Test
    fun rerunDoesNotOverwriteOrRefavoriteExistingFiles() = runTest {
        val fixture = fixture(NotebookPaths(private = "/Notebook", shared = "/shared"))
        fixture.useCase(isExternal = false, internalFilesDir = "/Notebook")
        assertTrue("/Notebook/todo.txt" in fixture.favorites.favorites.first())

        // User edits todo.txt and unfavorites it.
        fixture.fs.write("/Notebook/todo.txt".toPath()) { writeUtf8("user tasks") }
        fixture.favorites.removeFavorite("/Notebook/todo.txt")
        fixture.favorites.removeFavorite("/Notebook/quicknote.md")

        fixture.useCase(isExternal = false, internalFilesDir = "/Notebook")

        assertEquals("user tasks", fixture.fs.read("/Notebook/todo.txt".toPath()) { readUtf8() })
        assertFalse("/Notebook/todo.txt" in fixture.favorites.favorites.first())
        assertFalse("/Notebook/quicknote.md" in fixture.favorites.favorites.first())
    }
}

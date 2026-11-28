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

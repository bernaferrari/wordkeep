package com.bernaferrari.wordkeep.ui.viewmodel.filebrowser

import com.bernaferrari.wordkeep.data.repository.DocumentRenameRecovery
import com.bernaferrari.wordkeep.domain.repository.DocumentRenameResult
import com.bernaferrari.wordkeep.data.repository.FileRepository
import com.bernaferrari.wordkeep.domain.repository.FileInfo
import com.bernaferrari.wordkeep.domain.repository.FileSortOrder
import com.bernaferrari.wordkeep.test.InMemoryFavoritesRepository
import com.bernaferrari.wordkeep.test.InMemoryNoteMetadataRepository
import com.bernaferrari.wordkeep.test.InMemorySettingsRepository
import com.bernaferrari.wordkeep.ui.viewmodel.FileFilterMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okio.Path
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FileBrowserFilterSortTest {
    @Test
    fun filter_allHidesArchivedFiles() = runTest {
        val metadata = metadataRepo()
        metadata.upsertFromPath("/notes/archived.md", 1)
        metadata.setArchived("/notes/archived.md", true)

        val result = filter(
            files = listOf(file("/notes/archived.md"), file("/notes/plain.md")),
            metadataByPath = metadata.observeNotes().first().associateBy { it.path },
        )

        assertEquals(listOf("/notes/plain.md"), result.map { it.path.toString() })
    }

    @Test
    fun filter_archiveShowsOnlyArchivedFiles() = runTest {
        val metadata = metadataRepo()
        metadata.upsertFromPath("/notes/archived.md", 1)
        metadata.setArchived("/notes/archived.md", true)

        val result = filter(
            files = listOf(file("/notes/archived.md"), file("/notes/plain.md")),
            filterMode = FileFilterMode.ARCHIVE,
            metadataByPath = metadata.observeNotes().first().associateBy { it.path },
        )

        assertEquals(listOf("/notes/archived.md"), result.map { it.path.toString() })
    }

    @Test
    fun filter_favoritesShowsOnlyUnarchivedFavoriteFiles() = runTest {
        val metadata = metadataRepo()
        metadata.upsertFromPath("/notes/archived-favorite.md", 1)
        metadata.setArchived("/notes/archived-favorite.md", true)

        val result = filter(
            files = listOf(
                file("/notes/favorite.md"),
                file("/notes/plain.md"),
                file("/notes/archived-favorite.md"),
            ),
            filterMode = FileFilterMode.FAVORITES,
            favorites = setOf("/notes/favorite.md", "/notes/archived-favorite.md"),
            metadataByPath = metadata.observeNotes().first().associateBy { it.path },
        )

        assertEquals(listOf("/notes/favorite.md"), result.map { it.path.toString() })
    }

    @Test
    fun filter_labelFiltersByLabelAndHidesArchived() = runTest {
        val metadata = metadataRepo()
        metadata.upsertFromPath("/notes/work.md", 1)
        metadata.setLabelsForPath("/notes/work.md", listOf("work"))
        metadata.upsertFromPath("/notes/archived-work.md", 1)
        metadata.setLabelsForPath("/notes/archived-work.md", listOf("work"))
        metadata.setArchived("/notes/archived-work.md", true)
        metadata.upsertFromPath("/notes/home.md", 1)
        metadata.setLabelsForPath("/notes/home.md", listOf("home"))

        val result = filter(
            files = listOf(file("/notes/work.md"), file("/notes/archived-work.md"), file("/notes/home.md")),
            filterMode = FileFilterMode.LABEL,
            currentLabel = "work",
            metadataByPath = metadata.observeNotes().first().associateBy { it.path },
        )

        assertEquals(listOf("/notes/work.md"), result.map { it.path.toString() })
    }

    @Test
    fun filter_trashSearchesTrashWithoutNormalFilters() {
        val result = filter(
            trashFiles = listOf(file("/trash/a/item/note.md"), file("/trash/b/item/image.png")),
            filterMode = FileFilterMode.TRASH,
            searchQuery = "note",
        )

        assertEquals(listOf("/trash/a/item/note.md"), result.map { it.path.toString() })
    }

    @Test
    fun disablingFoldersFirstPreservesMixedOrder() {
        val note = file("/notes/a.md")
        val folder = file("/notes/b", isDirectory = true)
        assertEquals(listOf(note, folder), filter(
            files = listOf(folder, note), sortOrder = FileSortOrder.NAME, foldersFirst = false,
        ))
    }

    @Test
    fun sort_foldersThenPinnedThenRequestedOrder() = runTest {
        val metadata = metadataRepo()
        metadata.upsertFromPath("/notes/pinned.md", 1)
        metadata.togglePinned("/notes/pinned.md", 2)

        val result = filter(
            files = listOf(
                file("/notes/z-last.md", modified = 3),
                file("/notes/a-first.md", modified = 1),
                file("/notes/pinned.md", modified = 2),
                file("/notes/folder", isDirectory = true, modified = 4),
            ),
            metadataByPath = metadata.observeNotes().first().associateBy { it.path },
            sortOrder = FileSortOrder.NEWEST,
        )

        assertEquals(
            listOf("/notes/folder", "/notes/pinned.md", "/notes/z-last.md", "/notes/a-first.md"),
            result.map { it.path.toString() },
        )
    }

    @Test
    fun selectionController_toggleEnterSelectAllToggleSelectAllAndClear() {
        val controller = FileSelectionController()
        val first = "/notes/a.md".toPath()
        val second = "/notes/b.md".toPath()

        controller.toggle(first)
        assertEquals(setOf(first), controller.selectedFiles.value)
        assertTrue(controller.isSelectionMode.value)

        controller.toggle(first)
        assertTrue(controller.selectedFiles.value.isEmpty())
        assertFalse(controller.isSelectionMode.value)

        controller.enter(second)
        assertEquals(setOf(second), controller.selectedFiles.value)
        assertTrue(controller.isSelectionMode.value)

        controller.selectAll(setOf(first, second))
        assertEquals(setOf(first, second), controller.selectedFiles.value)
        controller.toggleSelectAll(setOf(first, second))
        assertTrue(controller.selectedFiles.value.isEmpty())
        assertFalse(controller.isSelectionMode.value)

        controller.toggleSelectAll(setOf(first))
        assertEquals(setOf(first), controller.selectedFiles.value)
        controller.clear()
        assertTrue(controller.selectedFiles.value.isEmpty())
        assertFalse(controller.isSelectionMode.value)
    }

    @Test
    fun operations_trashRestoreMovesMetadataAndFavoritesEvenWhenMetadataUpdateFails() = runTest {
        val fixture = operationsFixture()
        val source = "/notes/note.md".toPath()
        fixture.fileSystem.write(source) { writeUtf8("content") }
        fixture.metadata.upsertFromPath(source.toString(), 1)
        fixture.favorites.addFavorite(source.toString())
        fixture.metadata.failNextUpdatePath = true

        val trashed = fixture.operations.moveToTrash(source)
        assertNotNull(trashed)
        assertTrue(fixture.operations.moveNoteMetadata(source, trashed))

        assertTrue(trashed.toString() in fixture.favorites.favorites.first())
        assertFalse(source.toString() in fixture.favorites.favorites.first())
        assertEquals(trashed.toString(), fixture.metadata.observeNotes().first().single().path)

        val restored = fixture.operations.restoreFromTrash(trashed)
        assertNotNull(restored)
        fixture.operations.moveNoteMetadata(trashed, restored)

        assertEquals("content", fixture.fileSystem.read(restored) { readUtf8() })
        assertTrue(restored.toString() in fixture.favorites.favorites.first())
    }

    @Test
    fun permanentMetadataFailureIsReportedAndFavoritesStillMove() = runTest {
        val fixture = operationsFixture()
        val source = "/notes/note.md".toPath()
        val destination = "/notes/.trash/note.md".toPath()
        val metadata = object : com.bernaferrari.wordkeep.domain.repository.INoteMetadataRepository by fixture.metadata {
            override suspend fun updatePath(oldPath: String, newPath: String, nowMillis: Long) {
                throw okio.IOException("metadata unavailable")
            }
        }
        val operations = FileBrowserOperations(
            FileRepository.createForTesting(fixture.settings, fileSystem = fixture.fileSystem),
            fixture.favorites, metadata,
            DocumentRenameRecovery.createForTesting(fixture.fileSystem, fixture.settings, metadata, fixture.favorites),
        )
        fixture.metadata.upsertFromPath(source.toString(), 1)
        fixture.favorites.addFavorite(source.toString())
        assertFalse(operations.moveNoteMetadata(source, destination))
        assertTrue(destination.toString() in fixture.favorites.favorites.first())
    }

    @Test
    fun operations_renameSyncsMetadataAndFavorites() = runTest {
        val fixture = operationsFixture()
        val source = "/notes/note.md".toPath()
        fixture.fileSystem.write(source) { writeUtf8("content") }
        fixture.metadata.upsertFromPath(source.toString(), 1)
        fixture.favorites.addFavorite(source.toString())

        val renamed = (fixture.operations.renameFile(source, "renamed.md") as DocumentRenameResult.Renamed).path

        assertNotNull(renamed)
        assertEquals("/notes/renamed.md", renamed.toString())
        assertEquals("content", fixture.fileSystem.read(renamed) { readUtf8() })
        assertEquals(renamed.toString(), fixture.metadata.observeNotes().first().single().path)
        assertEquals(setOf(renamed.toString()), fixture.favorites.favorites.first())
    }

    @Test
    fun operations_removeTrashMetadataDeletesRecursiveNotesAndMatchingFavorites() = runTest {
        val fixture = operationsFixture()
        fixture.metadata.upsertFromPath("/trash/id/item/folder/note.md", 1)
        fixture.metadata.upsertFromPath("/notes/keep.md", 1)
        fixture.favorites.addFavorite("/trash/id/item/folder/note.md")
        fixture.favorites.addFavorite("/notes/keep.md")

        fixture.operations.removeTrashMetadata("/trash/id/item/folder".toPath())

        assertEquals(listOf("/notes/keep.md"), fixture.metadata.observeNotes().first().map { it.path })
        assertEquals(setOf("/notes/keep.md"), fixture.favorites.favorites.first())
    }

    @Test
    fun renameFolder_movesNestedMetadataFavoritesAndConfiguredPaths() = runTest {
        val fixture = operationsFixture()
        val folder = "/Notebook/folder".toPath()
        val nestedNote = "/Notebook/folder/nested/note.md"
        fixture.fileSystem.createDirectories(folder / "nested")
        fixture.fileSystem.write(folder / "nested" / "note.md") { writeUtf8("nested") }
        fixture.metadata.upsertFromPath(nestedNote, 1)
        fixture.favorites.addFavorite(nestedNote)
        fixture.settings.setQuickNoteFilePath("/Notebook/folder/quicknote.md")
        fixture.settings.setTodoFilePath("/Notebook/folder/todo.txt")

        val renamed = (fixture.operations.renameFile(folder, "renamed") as DocumentRenameResult.Renamed).path

        assertNotNull(renamed)
        assertEquals("/Notebook/renamed", renamed.toString())
        assertEquals(
            "/Notebook/renamed/nested/note.md",
            fixture.metadata.observeNotes().first().single().path,
        )
        assertEquals(
            setOf("/Notebook/renamed/nested/note.md"),
            fixture.favorites.favorites.first(),
        )
        assertEquals("/Notebook/renamed/quicknote.md", fixture.settings.getQuickNoteFilePath.first())
        assertEquals("/Notebook/renamed/todo.txt", fixture.settings.getTodoFilePath.first())
    }

    @Test
    fun folderRenameCanRecoverNestedMetadataAfterRestart() = runTest {
        val fixture = operationsFixture()
        val folder = "/notes/trip".toPath()
        val source = folder / "journal.md"
        fixture.fileSystem.createDirectories(folder)
        fixture.fileSystem.write(source) { writeUtf8("day one") }
        fixture.metadata.upsertFromPath(source.toString(), 1)
        fixture.metadata.setColor(source.toString(), 7)
        fixture.metadata.failNextUpdatePath = true

        val result = fixture.operations.renameFile(folder, "holiday") as DocumentRenameResult.Renamed
        assertFalse(result.fullySynced)
        val reopened = DocumentRenameRecovery.createForTesting(
            fixture.fileSystem, fixture.settings, fixture.metadata, fixture.favorites,
        )
        assertTrue(reopened.recoverBeforeIndexing().isEmpty())
        assertEquals(7, fixture.metadata.getNoteByPath((result.path / "journal.md").toString())?.color)
    }

    private fun file(
        path: String,
        isDirectory: Boolean = false,
        modified: Long = 0,
        size: Long = 0,
    ) = FileInfo(
        path = path.toPath(),
        name = path.substringAfterLast('/'),
        isDirectory = isDirectory,
        size = size,
        lastModified = modified,
        extension = path.substringAfterLast('.', ""),
    )

    private fun filter(
        files: List<FileInfo> = emptyList(),
        trashFiles: List<FileInfo> = emptyList(),
        filterMode: FileFilterMode = FileFilterMode.ALL,
        searchQuery: String = "",
        favorites: Set<String> = emptySet(),
        metadataByPath: Map<String, com.bernaferrari.wordkeep.domain.model.NoteMetadata> = emptyMap(),
        sortOrder: FileSortOrder = FileSortOrder.NEWEST,
        currentLabel: String? = null,
        foldersFirst: Boolean = true,
    ) = filterAndSortBrowserFiles(
        files = files,
        trashFiles = trashFiles,
        filterMode = filterMode,
        searchQuery = searchQuery,
        favorites = favorites,
        metadataByPath = metadataByPath,
        sortOrder = sortOrder,
        currentLabel = currentLabel,
        foldersFirst = foldersFirst,
    )

    private fun metadataRepo() = InMemoryNoteMetadataRepository()

    private class OperationsFixture(
        val fileSystem: FakeFileSystem,
        val metadata: InMemoryNoteMetadataRepository,
        val favorites: InMemoryFavoritesRepository,
        val settings: InMemorySettingsRepository,
        val operations: FileBrowserOperations,
    )

    private fun operationsFixture(): OperationsFixture {
        val fileSystem = FakeFileSystem()
        fileSystem.createDirectories("/notes".toPath())
        val settings = InMemorySettingsRepository()
        val fileRepository = FileRepository.createForTesting(
            settingsRepository = settings,
            defaultNotebookPath = "/notes",
            fileSystem = fileSystem,
        )
        val metadata = InMemoryNoteMetadataRepository()
        val favorites = InMemoryFavoritesRepository()
        return OperationsFixture(
            fileSystem = fileSystem,
            metadata = metadata,
            favorites = favorites,
            settings = settings,
            operations = FileBrowserOperations(fileRepository, favorites, metadata, DocumentRenameRecovery.createForTesting(fileSystem, settings, metadata, favorites)),
        )
    }
}

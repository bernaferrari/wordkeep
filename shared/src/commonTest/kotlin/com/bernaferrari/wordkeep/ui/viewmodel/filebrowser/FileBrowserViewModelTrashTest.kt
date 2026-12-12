package com.bernaferrari.wordkeep.ui.viewmodel.filebrowser

import com.bernaferrari.wordkeep.data.repository.DocumentRenameRecovery
import com.bernaferrari.wordkeep.data.repository.FileRepository
import com.bernaferrari.wordkeep.domain.repository.MetadataReconciliationState
import com.bernaferrari.wordkeep.domain.usecase.IndexNoteMetadataUseCase
import com.bernaferrari.wordkeep.test.InMemoryFavoritesRepository
import com.bernaferrari.wordkeep.test.InMemoryNoteMetadataRepository
import com.bernaferrari.wordkeep.test.InMemorySettingsRepository
import com.bernaferrari.wordkeep.ui.components.UserMessageManager
import com.bernaferrari.wordkeep.ui.viewmodel.FileBrowserViewModel
import com.bernaferrari.wordkeep.ui.viewmodel.FileFilterMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class FileBrowserViewModelTrashTest {
    private lateinit var dispatcher: TestDispatcher

    @BeforeTest
    fun setUp() {
        dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
    }

    private fun fixture(): Pair<FileBrowserViewModel, FakeFileSystem> {
        val fs = FakeFileSystem()
        fs.createDirectories("/Notebook".toPath())
        val settings = InMemorySettingsRepository()
        val files = FileRepository.createForTesting(settingsRepository = settings, fileSystem = fs)
        val metadata = InMemoryNoteMetadataRepository()
        val reconciliation = MetadataReconciliationState()
        val favorites = InMemoryFavoritesRepository()
        val viewModel = FileBrowserViewModel(
            fileRepository = files,
            settingsRepository = settings,
            favoritesRepository = favorites,
            renameRecovery = DocumentRenameRecovery.createForTesting(fs, settings, metadata, favorites),
            noteMetadataRepository = metadata,
            indexNoteMetadata = IndexNoteMetadataUseCase(files, metadata, reconciliation),
            defaultNotebookPath = "/Notebook",
            messageManager = UserMessageManager(),
        )
        return viewModel to fs
    }

    @Test
    fun openingAFolderLoadsOnlyItsRowsAndResolvesTheirPreviews() = runTest(dispatcher) {
        val (viewModel, fs) = fixture()
        val folder = "/Notebook/trips".toPath()
        fs.createDirectories(folder)
        fs.write(folder / "plans.md") { writeUtf8("train at noon") }
        viewModel.loadFiles(null)
        assertEquals(folder, viewModel.files.value.single().path)
        viewModel.loadFiles(folder.toString())
        val note = viewModel.files.value.single()
        assertEquals(folder / "plans.md", note.path)
        assertEquals(null, note.preview)
        assertEquals("train at noon", viewModel.loadPreview(note))
        viewModel.loadFiles(null)
        assertEquals(folder, viewModel.files.value.single().path)
    }

    @Test
    fun switchingToTrashFilter_clearsExistingSelection() = runTest(dispatcher) {
        val (viewModel, fs) = fixture()
        fs.write("/Notebook/note.md".toPath()) { writeUtf8("content") }
        viewModel.loadFiles(null)
        advanceUntilIdle()

        viewModel.enterSelectionMode("/Notebook/note.md".toPath())
        assertEquals(setOf("/Notebook/note.md".toPath()), viewModel.selectedFiles.value)

        viewModel.setFilterMode(FileFilterMode.TRASH)
        advanceUntilIdle()

        assertTrue(viewModel.selectedFiles.value.isEmpty(), "selection must be cleared when switching filter modes")
    }

    @Test
    fun switchingBackToAll_clearsTrashSelection() = runTest(dispatcher) {
        val (viewModel, fs) = fixture()
        fs.write("/Notebook/note.md".toPath()) { writeUtf8("content") }
        viewModel.loadFiles(null)
        advanceUntilIdle()
        viewModel.setFilterMode(FileFilterMode.TRASH)
        advanceUntilIdle()

        viewModel.enterSelectionMode("/trash/some.md".toPath())
        viewModel.setFilterMode(FileFilterMode.ALL)
        advanceUntilIdle()

        assertTrue(viewModel.selectedFiles.value.isEmpty())
    }
}

package com.bernaferrari.wordkeep.ui.viewmodel

import androidx.compose.ui.text.input.TextFieldValue
import com.bernaferrari.wordkeep.data.repository.buildConflictCopyName
import com.bernaferrari.wordkeep.domain.model.Document
import com.bernaferrari.wordkeep.domain.repository.ConflictPolicy
import com.bernaferrari.wordkeep.domain.repository.DocumentRenameResult
import com.bernaferrari.wordkeep.domain.repository.DocumentSaveResult
import com.bernaferrari.wordkeep.domain.repository.IDocumentRepository
import com.bernaferrari.wordkeep.test.InMemoryFavoritesRepository
import com.bernaferrari.wordkeep.test.InMemoryNoteMetadataRepository
import com.bernaferrari.wordkeep.ui.components.UserMessage
import com.bernaferrari.wordkeep.ui.components.UserMessageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okio.Path
import okio.Path.Companion.toPath
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class EditorViewModelTest {
    private lateinit var dispatcher: TestDispatcher

    @BeforeTest
    fun setUp() {
        dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
    }

    @Test
    fun load_populatesStateMetadataAndRecordsRecentAccess() = runTest(dispatcher) {
        val fixture = editorFixture()
        fixture.documents.files[fixture.path] = "content"
        fixture.metadata.upsertFromPath(fixture.path.toString(), 1)
        fixture.metadata.setColor(fixture.path.toString(), 7)
        fixture.metadata.setArchived(fixture.path.toString(), true)

        fixture.viewModel.load(fixture.path.toString())
        advanceUntilIdle()

        assertFalse(fixture.viewModel.isLoading)
        assertEquals("content", fixture.viewModel.content.text)
        assertEquals("note", fixture.viewModel.titleInput)
        assertEquals(7, fixture.viewModel.noteColor)
        assertTrue(fixture.viewModel.isArchived)
        assertEquals(listOf(fixture.path.toString()), fixture.favorites.recentFiles.first())
    }

    @Test
    fun updateContent_debouncesAutosaveAndUpdatesDocument() = runTest(dispatcher) {
        val fixture = loadedFixture(testScheduler)

        fixture.viewModel.updateContent(TextFieldValue("new"))
        advanceTimeBy(1_999)
        runCurrent()
        assertEquals(0, fixture.documents.saveCalls)

        advanceTimeBy(1)
        runCurrent()

        assertEquals(1, fixture.documents.saveCalls)
        assertEquals("new", fixture.documents.files[fixture.path])
        assertEquals("new", fixture.viewModel.document?.content)
    }

    @Test
    fun flushOnStop_savesUnsavedEditsBeforeDebounceElapses() = runTest(dispatcher) {
        val fixture = loadedFixture(testScheduler)
        fixture.viewModel.updateContent(TextFieldValue("new"))

        fixture.viewModel.flushOnStop()
        advanceUntilIdle()

        assertEquals(1, fixture.documents.saveCalls)
        assertEquals("new", fixture.documents.files[fixture.path])
    }

    @Test
    fun save_failurePreservesPreviousDocumentAndReportsError() = runTest(dispatcher) {
        val fixture = loadedFixture(testScheduler)
        val messages = mutableListOf<UserMessage>()
        backgroundScope.launch { fixture.messages.messages.collect { messages += it } }
        runCurrent()
        fixture.viewModel.updateContent(TextFieldValue("new"))
        fixture.documents.failNextSave = true

        val result = fixture.viewModel.save()
        runCurrent()

        assertFalse(result)
        assertEquals("old", fixture.viewModel.document?.content)
        assertTrue(messages.any { it is UserMessage.Error })
    }

    @Test
    fun save_partialMetadataFailureUpdatesDocumentReturnsTrueAndReportsPendingSync() = runTest(dispatcher) {
        val fixture = loadedFixture(testScheduler)
        val messages = mutableListOf<UserMessage>()
        backgroundScope.launch { fixture.messages.messages.collect { messages += it } }
        runCurrent()
        fixture.viewModel.updateContent(TextFieldValue("new"))
        fixture.documents.metadataSyncedOnSave = false

        val result = fixture.viewModel.save()
        runCurrent()

        assertTrue(result)
        assertEquals("new", fixture.viewModel.document?.content)
        assertTrue(messages.any { it is UserMessage.Info })
    }

    @Test
    fun autosave_externalConflictSetsConflictStateAndPausesFurtherAutosaves() = runTest(dispatcher) {
        val fixture = conflictedFixture(testScheduler)
        val saveCalls = fixture.documents.saveCalls

        fixture.viewModel.updateContent(TextFieldValue("later edit"))
        advanceTimeBy(3_000)
        runCurrent()

        assertNotNull(fixture.viewModel.conflictState)
        assertEquals(saveCalls, fixture.documents.saveCalls)
    }

    @Test
    fun resolveConflictKeepBoth_switchesToConflictCopyAndClearsConflict() = runTest(dispatcher) {
        val fixture = conflictedFixture(testScheduler)
        val copyPath = assertNotNull(fixture.viewModel.conflictState?.conflictCopyPath)

        val result = fixture.viewModel.resolveConflictKeepBoth()

        assertTrue(result)
        assertNull(fixture.viewModel.conflictState)
        assertEquals(copyPath, fixture.viewModel.document?.path)
        assertEquals("local", fixture.documents.files[copyPath])
        assertEquals("external", fixture.documents.files[fixture.path])
    }

    @Test
    fun resolveConflictLoadExternal_loadsDiskContentAndClearsConflict() = runTest(dispatcher) {
        val fixture = conflictedFixture(testScheduler)

        val result = fixture.viewModel.resolveConflictLoadExternal()

        assertTrue(result)
        assertNull(fixture.viewModel.conflictState)
        assertEquals("external", fixture.viewModel.content.text)
        assertEquals(fixture.path, fixture.viewModel.document?.path)
    }

    @Test
    fun resolveConflictOverwrite_overwritesOriginalDeletesBackupAndClearsConflict() = runTest(dispatcher) {
        val fixture = conflictedFixture(testScheduler)
        val copyPath = assertNotNull(fixture.viewModel.conflictState?.conflictCopyPath)

        val result = fixture.viewModel.resolveConflictOverwrite()

        assertTrue(result)
        assertNull(fixture.viewModel.conflictState)
        assertEquals("local", fixture.documents.files[fixture.path])
        assertFalse(copyPath in fixture.documents.files)
    }

    @Test
    fun flushOnStop_duringConflictUpdatesBackupCopyWithoutOverwritingOriginal() = runTest(dispatcher) {
        val fixture = conflictedFixture(testScheduler)
        val copyPath = assertNotNull(fixture.viewModel.conflictState?.conflictCopyPath)
        fixture.viewModel.updateContent(TextFieldValue("local updated"))

        fixture.viewModel.flushOnStop()
        advanceUntilIdle()

        assertEquals("external", fixture.documents.files[fixture.path])
        assertEquals("local updated", fixture.documents.files[copyPath])
    }

    @Test
    fun saveWithCommitTitle_renamesDocumentAndUpdatesFavorites() = runTest(dispatcher) {
        val fixture = loadedFixture(testScheduler)
        fixture.favorites.addFavorite(fixture.path.toString())
        fixture.viewModel.titleInput = "renamed"

        val result = fixture.viewModel.save(commitTitle = true)

        assertTrue(result)
        val renamedPath = "/notes/renamed.md".toPath()
        assertEquals(renamedPath, fixture.viewModel.document?.path)
        assertEquals("old", fixture.documents.files[renamedPath])
        assertFalse(fixture.path.toString() in fixture.favorites.favorites.first())
        assertTrue(renamedPath.toString() in fixture.favorites.favorites.first())
    }

    private suspend fun loadedFixture(scheduler: TestCoroutineScheduler): EditorFixture {
        val fixture = editorFixture()
        fixture.documents.files[fixture.path] = "old"
        fixture.viewModel.load(fixture.path.toString())
        scheduler.advanceUntilIdle()
        return fixture
    }

    private suspend fun conflictedFixture(scheduler: TestCoroutineScheduler): EditorFixture {
        val fixture = loadedFixture(scheduler)
        fixture.documents.files[fixture.path] = "external"
        fixture.viewModel.updateContent(TextFieldValue("local"))
        scheduler.advanceTimeBy(2_000)
        scheduler.runCurrent()
        assertNotNull(fixture.viewModel.conflictState)
        return fixture
    }

    @Test
    fun load_preservesContentWhenMetadataLookupThrows() = runTest(dispatcher) {
        val fixture = editorFixture()
        fixture.documents.files[fixture.path] = "content"
        val throwing = object : com.bernaferrari.wordkeep.domain.repository.INoteMetadataRepository by fixture.metadata {
            override suspend fun getNoteByPath(path: String) = throw IllegalStateException("metadata boom")
        }
        val viewModel = EditorViewModel.createForTesting(
            documentRepository = fixture.documents,
            metadataRepository = throwing,
            favoritesRepository = fixture.favorites,
            messageManager = fixture.messages,
        )

        viewModel.load(fixture.path.toString())
        advanceUntilIdle()

        assertFalse(viewModel.isLoading)
        assertEquals("content", viewModel.content.text)
    }

    @Test
    fun load_preservesContentWhenFavoritesAccessThrows() = runTest(dispatcher) {
        val fixture = editorFixture()
        fixture.documents.files[fixture.path] = "content"
        val throwing = object : com.bernaferrari.wordkeep.domain.repository.IFavoritesRepository by fixture.favorites {
            override suspend fun recordFileAccess(path: String) = throw IllegalStateException("favorites boom")
        }
        val viewModel = EditorViewModel.createForTesting(
            documentRepository = fixture.documents,
            metadataRepository = fixture.metadata,
            favoritesRepository = throwing,
            messageManager = fixture.messages,
        )

        viewModel.load(fixture.path.toString())
        advanceUntilIdle()

        assertFalse(viewModel.isLoading)
        assertEquals("content", viewModel.content.text)
    }

    @Test
    fun load_dotfileKeepsFullTitle() = runTest(dispatcher) {
        val fixture = editorFixture()
        val dotfile = "/notes/.env".toPath()
        fixture.documents.files[dotfile] = "SECRET=1"

        fixture.viewModel.load(dotfile.toString())
        advanceUntilIdle()

        assertEquals(".env", fixture.viewModel.titleInput)
    }

    @Test
    fun load_sameSessionPreservesUnsavedEdits_newSessionReloadsAndClearsUndo() = runTest(dispatcher) {
        val fixture = editorFixture()
        fixture.documents.files[fixture.path] = "disk v1"
        fixture.metadata.upsertFromPath(fixture.path.toString(), 1)

        fixture.viewModel.load(fixture.path.toString(), sessionId = 1)
        advanceUntilIdle()
        assertEquals("disk v1", fixture.viewModel.content.text)

        // Simulate unsaved user edits.
        fixture.viewModel.updateContent(androidx.compose.ui.text.input.TextFieldValue("unsaved edits"))
        fixture.viewModel.undoRedo.pushImmediate(androidx.compose.ui.text.input.TextFieldValue("disk v1"))

        // Same session reload must preserve edits.
        fixture.viewModel.load(fixture.path.toString(), sessionId = 1)
        advanceUntilIdle()
        assertEquals("unsaved edits", fixture.viewModel.content.text)

        // New session reloads fresh disk content and clears the undo stack.
        fixture.documents.files[fixture.path] = "disk v2"
        fixture.metadata.setColor(fixture.path.toString(), 42)
        fixture.viewModel.load(fixture.path.toString(), sessionId = 2)
        advanceUntilIdle()

        assertEquals("disk v2", fixture.viewModel.content.text)
        assertEquals(0, fixture.viewModel.undoRedo.undoStack.size)
        assertEquals(42, fixture.viewModel.noteColor)
    }

    @Test
    fun resolveConflictLoadExternal_clearsUndoStack() = runTest(dispatcher) {
        val fixture = editorFixture()
        fixture.documents.files[fixture.path] = "original"
        fixture.viewModel.load(fixture.path.toString())
        advanceUntilIdle()
        fixture.viewModel.updateContent(androidx.compose.ui.text.input.TextFieldValue("local edit"))
        fixture.viewModel.undoRedo.pushImmediate(androidx.compose.ui.text.input.TextFieldValue("original"))

        // Create external conflict on disk and save to trigger conflict state.
        fixture.documents.files[fixture.path] = "external edit"
        fixture.viewModel.save()
        advanceUntilIdle()
        assertNotNull(fixture.viewModel.conflictState)

        fixture.viewModel.resolveConflictLoadExternal()
        advanceUntilIdle()

        assertEquals("external edit", fixture.viewModel.content.text)
        assertEquals(0, fixture.viewModel.undoRedo.undoStack.size)
        assertEquals(0, fixture.viewModel.undoRedo.redoStack.size)
    }

    @Test
    fun setArchived_returnsFalseOnFailureAndTrueOnSuccess() = runTest(dispatcher) {
        val fixture = editorFixture()
        fixture.documents.files[fixture.path] = "content"
        fixture.viewModel.load(fixture.path.toString())
        advanceUntilIdle()

        assertEquals(true, fixture.viewModel.setArchived(true))

        val throwing = object : com.bernaferrari.wordkeep.domain.repository.INoteMetadataRepository by fixture.metadata {
            override suspend fun setArchived(path: String, archived: Boolean) = throw IllegalStateException("archive boom")
        }
        val failingViewModel = EditorViewModel.createForTesting(
            documentRepository = fixture.documents,
            metadataRepository = throwing,
            favoritesRepository = fixture.favorites,
            messageManager = fixture.messages,
        )
        failingViewModel.load(fixture.path.toString())
        advanceUntilIdle()

        assertEquals(false, failingViewModel.setArchived(true))
    }

    private fun editorFixture(): EditorFixture {
        val documents = FakeDocumentRepository()
        val metadata = InMemoryNoteMetadataRepository()
        val favorites = InMemoryFavoritesRepository()
        val messages = UserMessageManager()
        val viewModel = EditorViewModel.createForTesting(
            documentRepository = documents,
            metadataRepository = metadata,
            favoritesRepository = favorites,
            messageManager = messages,
        )
        return EditorFixture(viewModel, documents, metadata, favorites, messages)
    }

    private class EditorFixture(
        val viewModel: EditorViewModel,
        val documents: FakeDocumentRepository,
        val metadata: InMemoryNoteMetadataRepository,
        val favorites: InMemoryFavoritesRepository,
        val messages: UserMessageManager,
    ) {
        val path: Path = "/notes/note.md".toPath()
    }

    private class FakeDocumentRepository : IDocumentRepository {
        val files = mutableMapOf<Path, String>()
        var saveCalls = 0
        var failNextSave = false
        var metadataSyncedOnSave = true
        private var nextModified = 1L

        override suspend fun loadDocument(path: Path): Document? {
            val content = files[path] ?: return null
            return Document.fromPath(path).copy(content = content, lastModified = 0L)
        }

        override suspend fun saveDocument(
            document: Document,
            content: String,
            conflictPolicy: ConflictPolicy,
            existingConflictCopyPath: Path?,
        ): DocumentSaveResult {
            saveCalls++
            if (failNextSave) {
                failNextSave = false
                return DocumentSaveResult.Failed(DocumentSaveResult.FailureReason.IO_ERROR)
            }
            val disk = files[document.path] ?: return DocumentSaveResult.Failed(DocumentSaveResult.FailureReason.NOT_FOUND)
            if (conflictPolicy != ConflictPolicy.OVERWRITE && disk != document.content && disk != content) {
                if (conflictPolicy == ConflictPolicy.FAIL_ON_CONFLICT) {
                    return DocumentSaveResult.Conflict(document.copy(content = disk), null)
                }
                val parent = document.path.parent ?: ".".toPath()
                val copyPath = existingConflictCopyPath?.takeIf { it in files }
                    ?: parent / buildConflictCopyName(document.path.name)
                files[copyPath] = content
                return DocumentSaveResult.Conflict(document.copy(content = disk), copyPath)
            }
            files[document.path] = content
            return DocumentSaveResult.Saved(
                document = document.copy(content = content, lastModified = nextModified++),
                metadataSynced = metadataSyncedOnSave,
            )
        }

        override suspend fun createDocument(path: Path, content: String): Document? {
            files[path] = content
            return Document.fromPath(path).copy(content = content)
        }

        override suspend fun deleteDocument(path: Path): Boolean = files.remove(path) != null

        override suspend fun renameDocument(document: Document, newName: String): DocumentRenameResult {
            val parent = document.path.parent ?: return DocumentRenameResult.Failed()
            val newPath = parent / newName
            val content = files.remove(document.path) ?: return DocumentRenameResult.Failed()
            files[newPath] = content
            return DocumentRenameResult.Renamed(newPath)
        }

        override suspend fun documentExists(path: Path): Boolean = path in files
        override suspend fun readContent(path: Path): String? = files[path]
    }
}

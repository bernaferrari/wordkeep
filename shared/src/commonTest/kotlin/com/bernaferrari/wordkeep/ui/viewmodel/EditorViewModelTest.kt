package com.bernaferrari.wordkeep.ui.viewmodel

import androidx.compose.ui.text.input.TextFieldValue
import com.bernaferrari.wordkeep.data.repository.EditorDraft
import com.bernaferrari.wordkeep.data.repository.EditorDraftStore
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.async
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
    fun unchangedTitleNeverRenamesAnExistingFile() = runTest(dispatcher) {
        val fixture = editorFixture()
        for (name in listOf("draft.md.md", " report.md", ".notes")) {
            val path = "/notes/$name".toPath()
            fixture.documents.files[path] = "original"
            fixture.viewModel.load(path.toString())
            advanceUntilIdle()
            assertTrue(fixture.viewModel.save(commitTitle = true))
            assertEquals(path, fixture.viewModel.document?.path)
        }
    }

    @Test
    fun stoppingCommitsTitleOnlyChanges() = runTest(dispatcher) {
        val fixture = loadedFixture(testScheduler)
        fixture.viewModel.titleInput = "new title"
        fixture.viewModel.flushOnStop()
        advanceUntilIdle()
        assertEquals("old", fixture.documents.files["/notes/new title.md".toPath()])
        assertFalse(fixture.viewModel.isTitleDirty)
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
    fun saveWithCommitTitle_renamesDocument() = runTest(dispatcher) {
        val fixture = loadedFixture(testScheduler)
        fixture.viewModel.titleInput = "renamed"

        val result = fixture.viewModel.save(commitTitle = true)

        assertTrue(result)
        val renamedPath = "/notes/renamed.md".toPath()
        assertEquals(renamedPath, fixture.viewModel.document?.path)
        assertEquals("old", fixture.documents.files[renamedPath])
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

        fixture.viewModel.load(fixture.path.toString(), sessionId = "1")
        advanceUntilIdle()
        assertEquals("disk v1", fixture.viewModel.content.text)

        // Simulate unsaved user edits.
        fixture.viewModel.updateContent(androidx.compose.ui.text.input.TextFieldValue("unsaved edits"))
        fixture.viewModel.undoRedo.pushImmediate(androidx.compose.ui.text.input.TextFieldValue("disk v1"))

        // Same session reload must preserve edits.
        fixture.viewModel.load(fixture.path.toString(), sessionId = "1")
        advanceUntilIdle()
        assertEquals("unsaved edits", fixture.viewModel.content.text)

        // New session reloads fresh disk content and clears the undo stack.
        fixture.documents.files[fixture.path] = "disk v2"
        fixture.metadata.setColor(fixture.path.toString(), 42)
        fixture.viewModel.load(fixture.path.toString(), sessionId = "2")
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

    @Test
    fun save_inFlightEditIsNotAcknowledgedAsStaleDraft() = runTest(dispatcher) {
        val fixture = loadedFixture(testScheduler)
        fixture.viewModel.updateContent(TextFieldValue("edit1"))
        val gate = CompletableDeferred<Unit>()
        fixture.documents.saveGate = gate

        val saveJob = async { fixture.viewModel.save() }
        runCurrent()
        // Fresh keystrokes arrive while the manual save is suspended inside the repository.
        fixture.viewModel.updateContent(TextFieldValue("edit2"))
        gate.complete(Unit)
        val firstResult = saveJob.await()

        assertFalse(firstResult, "a save capturing a stale snapshot must not be acknowledged")
        fixture.documents.saveGate = null

        val secondResult = fixture.viewModel.save()
        runCurrent()
        assertTrue(secondResult)
        assertEquals("edit2", fixture.documents.files[fixture.path], "disk must eventually hold the latest text")
    }

    @Test
    fun load_switchBeforeDebounceSavesOutgoingSession() = runTest(dispatcher) {
        val fixture = loadedFixture(testScheduler)
        fixture.viewModel.updateContent(TextFieldValue("dirty"))
        runCurrent()
        assertEquals(0, fixture.documents.saveCalls)

        fixture.viewModel.load("/notes/other.md", sessionId = "other-session")
        advanceUntilIdle()

        assertEquals("dirty", fixture.documents.files[fixture.path], "outgoing dirty session must be saved before switching")
    }

    @Test
    fun load_failedSwitchKeepsDirtySessionAndClearsNothing() = runTest(dispatcher) {
        val fixture = loadedFixture(testScheduler)
        fixture.viewModel.updateContent(TextFieldValue("dirty"))
        fixture.documents.failNextSave = true
        runCurrent()

        fixture.viewModel.load("/notes/other.md", sessionId = "other-session")
        advanceUntilIdle()

        assertEquals("dirty", fixture.viewModel.content.text, "failed outgoing save must keep the old edits")
        assertEquals(fixture.path, fixture.viewModel.document?.path, "must stay on the old document")
    }

    @Test
    fun load_missingTargetDisplaysNoOldText() = runTest(dispatcher) {
        val fixture = loadedFixture(testScheduler)
        fixture.viewModel.load("/notes/missing.md", sessionId = "missing-session")
        advanceUntilIdle()

        assertEquals(null, fixture.viewModel.document)
        assertEquals("", fixture.viewModel.content.text, "a failed open must not display the previous note")
    }

    @Test
    fun resolveConflictOverwrite_newerExternalEditRefreshesConflictInsteadOfOverwriting() = runTest(dispatcher) {
        val fixture = conflictedFixture(testScheduler)
        assertEquals("external", fixture.viewModel.conflictState?.diskDocument?.content)

        // The original changes AGAIN before the user confirms the overwrite.
        fixture.documents.files[fixture.path] = "external v2"
        val firstAttempt = fixture.viewModel.resolveConflictOverwrite()

        assertFalse(firstAttempt, "newer external edit must block the overwrite")
        assertEquals("external v2", fixture.viewModel.conflictState?.diskDocument?.content,
            "conflict snapshot must refresh for re-confirmation")
        assertEquals("external v2", fixture.documents.files[fixture.path], "disk must be untouched")

        // Confirming again — with no further external edit — now succeeds.
        val secondAttempt = fixture.viewModel.resolveConflictOverwrite()
        assertTrue(secondAttempt)
        assertEquals("local", fixture.documents.files[fixture.path])
    }

    @Test
    fun resolveConflictKeepBoth_externallyEditedCopyIsNeverOverwritten() = runTest(dispatcher) {
        val fixture = conflictedFixture(testScheduler)
        val copyPath = assertNotNull(fixture.viewModel.conflictState?.conflictCopyPath)
        // Someone else edits the recovery copy before resolution.
        fixture.documents.files[copyPath] = "copy externally edited"

        val result = fixture.viewModel.resolveConflictKeepBoth()

        assertTrue(result)
        assertEquals("copy externally edited", fixture.documents.files[copyPath],
            "the externally edited copy must be preserved exactly")
        val newPath = fixture.viewModel.document?.path
        assertTrue(newPath != copyPath, "a new unique sibling must be used instead")
        assertEquals("local", fixture.documents.files[newPath], "local edits must survive in the new sibling")
    }

    @Test
    fun resolveConflictKeepBoth_missingCopyCreatesFreshSibling() = runTest(dispatcher) {
        val fixture = conflictedFixture(testScheduler)
        val copyPath = assertNotNull(fixture.viewModel.conflictState?.conflictCopyPath)
        fixture.documents.files.remove(copyPath)

        val result = fixture.viewModel.resolveConflictKeepBoth()

        assertTrue(result)
        assertEquals("local", fixture.documents.files[fixture.viewModel.document?.path])
        assertEquals("external", fixture.documents.files[fixture.path], "original disk bytes must survive")
    }

    @Test
    fun resolveConflictLoadExternal_missingOriginalRetainsConflict() = runTest(dispatcher) {
        val fixture = conflictedFixture(testScheduler)
        fixture.documents.files.remove(fixture.path)

        val result = fixture.viewModel.resolveConflictLoadExternal()

        assertFalse(result, "unreadable original must not discard the conflict")
        assertNotNull(fixture.viewModel.conflictState)
        assertEquals("local", fixture.viewModel.content.text, "local edits must be retained")
    }

    @Test
    fun draftJournal_rebuiltViewModelRestoresExactUnsavedEdit() = runTest(dispatcher) {
        val store = MapEditorDraftStore()
        val fixture = loadedFixtureWithDraftStore(testScheduler, store)
        fixture.viewModel.updateContent(TextFieldValue("edited before refresh"))
        runCurrent()

        // Simulate a same-tab reload: brand new ViewModel over the same repositories,
        // before the autosave debounce ever fired.
        assertEquals("old", fixture.documents.files[fixture.path], "nothing persisted yet")
        val reloaded = EditorViewModel.createForTesting(
            documentRepository = fixture.documents,
            metadataRepository = fixture.metadata,
            favoritesRepository = fixture.favorites,
            messageManager = fixture.messages,
            draftStore = store,
        )
        reloaded.load(fixture.path.toString(), sessionId = "reloaded")
        advanceUntilIdle()

        assertEquals("edited before refresh", reloaded.content.text, "journaled text must be restored exactly")
        advanceUntilIdle()
        assertEquals("edited before refresh", fixture.documents.files[fixture.path],
            "the scheduled ordinary save must persist the recovered text")
    }

    @Test
    fun draftJournal_externalEditBeforeReloadPreservesBothCopies() = runTest(dispatcher) {
        val store = MapEditorDraftStore()
        val fixture = loadedFixtureWithDraftStore(testScheduler, store)
        fixture.viewModel.updateContent(TextFieldValue("edited before refresh"))
        runCurrent()

        // External writer changes the note before the reload happens.
        fixture.documents.files[fixture.path] = "external meanwhile"
        val reloaded = EditorViewModel.createForTesting(
            documentRepository = fixture.documents,
            metadataRepository = fixture.metadata,
            favoritesRepository = fixture.favorites,
            messageManager = fixture.messages,
            draftStore = store,
        )
        reloaded.load(fixture.path.toString(), sessionId = "reloaded")
        advanceUntilIdle()

        assertEquals("external meanwhile", fixture.documents.files[fixture.path],
            "external edit must survive at the original path")
        val conflictCopy = reloaded.conflictState?.conflictCopyPath
        assertNotNull(conflictCopy, "recovered text must land in a conflict copy")
        assertEquals("edited before refresh", fixture.documents.files[conflictCopy])
    }

    @Test
    fun draftJournal_saveFailureKeepsJournal() = runTest(dispatcher) {
        val store = MapEditorDraftStore()
        val fixture = loadedFixtureWithDraftStore(testScheduler, store)
        fixture.viewModel.updateContent(TextFieldValue("edited"))
        fixture.documents.failNextSave = true

        val result = fixture.viewModel.save()
        runCurrent()

        assertFalse(result)
        assertEquals(
            EditorDraft(base = "old", text = "edited"),
            store.get(fixture.path.toString()),
            "journal must survive a failed save",
        )
    }

    @Test
    fun draftJournal_neverAppliesDraftFromDifferentPath() = runTest(dispatcher) {
        val store = MapEditorDraftStore()
        val fixture = loadedFixtureWithDraftStore(testScheduler, store)
        // A draft recorded for a DIFFERENT note must never leak into this one.
        store.put("/notes/other.md", EditorDraft(base = "x", text = "other note text"))
        fixture.viewModel.updateContent(TextFieldValue("this note edit"))
        runCurrent()

        val reloaded = EditorViewModel.createForTesting(
            documentRepository = fixture.documents,
            metadataRepository = fixture.metadata,
            favoritesRepository = fixture.favorites,
            messageManager = fixture.messages,
            draftStore = store,
        )
        reloaded.load(fixture.path.toString(), sessionId = "reloaded")
        advanceUntilIdle()

        assertEquals("this note edit", reloaded.content.text)
    }

    @Test
    fun draftJournal_undoToBaselineThenExternalEditDoesNotResurrectStaleDraft() = runTest(dispatcher) {
        val store = MapEditorDraftStore()
        val fixture = loadedFixtureWithDraftStore(testScheduler, store)
        fixture.viewModel.updateContent(TextFieldValue("typed then undone"))
        runCurrent()
        // Undo back to the exact baseline — the journal must be dropped.
        fixture.viewModel.updateContent(TextFieldValue("old"))
        runCurrent()
        assertEquals(null, store.get(fixture.path.toString()), "baseline text must not keep a journal")

        // External edit lands, then the app reloads: the note must open clean —
        // a stale journal would shadow the external edit.
        fixture.documents.files[fixture.path] = "external"
        val reloaded = EditorViewModel.createForTesting(
            documentRepository = fixture.documents,
            metadataRepository = fixture.metadata,
            favoritesRepository = fixture.favorites,
            messageManager = fixture.messages,
            draftStore = store,
        )
        reloaded.load(fixture.path.toString(), sessionId = "reloaded")
        advanceUntilIdle()

        assertEquals("external", reloaded.content.text, "no stale draft may shadow the external edit")
        assertNull(reloaded.conflictState, "no phantom conflict from a dead journal")
    }

    @Test
    fun save_programmaticTitleNormalizationDoesNotVetoAcknowledgement() = runTest(dispatcher) {
        val fixture = loadedFixture(testScheduler)
        fixture.documents.files["/notes/taken.md".toPath()] = "other"
        fixture.viewModel.titleInput = "taken"
        runCurrent()

        val result = fixture.viewModel.save(commitTitle = true)
        runCurrent()

        assertTrue(result, "rename collision normalization is programmatic, not a fresh edit")
        assertTrue(fixture.viewModel.document?.path?.name?.startsWith("taken") == true,
            "unique title must be committed: ${fixture.viewModel.document?.path}")
    }

    @Test
    fun resolveConflictOverwrite_backendFailureReturnsFalseWithoutThrowing() = runTest(dispatcher) {
        val fixture = conflictedFixture(testScheduler)
        fixture.documents.failNextSave = true

        val result = fixture.viewModel.resolveConflictOverwrite()

        assertFalse(result, "backend failure must surface as false, not an uncaught exception")
        assertNotNull(fixture.viewModel.conflictState, "conflict must be preserved")
        assertEquals("external", fixture.documents.files[fixture.path], "disk must be untouched")
    }

    @Test
    fun save_undoToBaselineDuringSuspendedSaveIsJournaledAsNewlyDirty() = runTest(dispatcher) {
        val store = MapEditorDraftStore()
        val fixture = loadedFixtureWithDraftStore(testScheduler, store)
        val journalPath = fixture.path.toString()
        // Baseline "old" is on disk and in the editor; the user types B over it.
        fixture.viewModel.updateContent(TextFieldValue("B"))
        runCurrent()
        assertEquals(EditorDraft(base = "old", text = "B"), store.get(journalPath))

        val gate = CompletableDeferred<Unit>()
        fixture.documents.saveGate = gate
        val saveJob = async { fixture.viewModel.save() }
        runCurrent()

        // While the save is suspended, the user undoes back to the previous baseline —
        // the journal key is removed because the text momentarily matches the baseline.
        fixture.viewModel.updateContent(TextFieldValue("old"))
        runCurrent()
        assertNull(store.get(journalPath), "undo to baseline removes the journal immediately")

        gate.complete(Unit)
        saveJob.await()
        runCurrent()

        assertEquals("B", fixture.documents.files[fixture.path], "the suspended save persisted B")
        assertEquals(
            EditorDraft(base = "B", text = "old"),
            store.get(journalPath),
            "the undo is newly dirty after the save and must be journaled even without an existing key",
        )

        // A fresh editor (simulating a reload) must restore the journaled undo text.
        val reloaded = EditorViewModel.createForTesting(
            documentRepository = fixture.documents,
            metadataRepository = fixture.metadata,
            favoritesRepository = fixture.favorites,
            messageManager = fixture.messages,
            draftStore = store,
        )
        reloaded.load(fixture.path.toString())
        advanceUntilIdle()

        assertEquals("old", reloaded.content.text, "reload must restore the journaled undo edit")
    }

    @Test
    fun save_newerTitleTypedDuringSuspendedRenameIsRetainedAndCommittedNext() = runTest(dispatcher) {
        val fixture = loadedFixture(testScheduler)
        fixture.viewModel.titleInput = "first"
        runCurrent()

        val gate = CompletableDeferred<Unit>()
        fixture.documents.saveGate = gate
        val saveJob = async { fixture.viewModel.save(commitTitle = true) }
        runCurrent()

        // The rename is suspended inside the fake when the user types a newer title.
        fixture.viewModel.titleInput = "second"
        gate.complete(Unit)

        assertFalse(saveJob.await(), "a title edit during the suspended rename must veto the acknowledgement")
        fixture.documents.saveGate = null
        runCurrent()

        assertTrue(
            fixture.documents.files.keys.any { it.name == "first.md" },
            "the actual filename must come from the first committed title: ${fixture.documents.files.keys}",
        )
        assertEquals("second", fixture.viewModel.titleInput,
            "the newer typed title must not be overwritten by the programmatic normalization")
        assertTrue(fixture.viewModel.isTitleDirty, "the newer title is still uncommitted")

        val secondResult = fixture.viewModel.save(commitTitle = true)
        runCurrent()

        assertTrue(secondResult)
        assertTrue(
            fixture.documents.files.keys.any { it.name == "second.md" },
            "the next save must commit the second filename: ${fixture.documents.files.keys}",
        )
        assertFalse(fixture.viewModel.isTitleDirty)
    }

    private class MapEditorDraftStore : EditorDraftStore {
        private val drafts = mutableMapOf<String, EditorDraft>()
        override fun get(path: String): EditorDraft? = drafts[path]
        override fun put(path: String, draft: EditorDraft) {
            drafts[path] = draft
        }
        override fun remove(path: String) {
            drafts.remove(path)
        }
    }

    private suspend fun loadedFixtureWithDraftStore(
        scheduler: TestCoroutineScheduler,
        store: MapEditorDraftStore,
    ): EditorFixture {
        val fixture = editorFixture()
        val viewModel = EditorViewModel.createForTesting(
            documentRepository = fixture.documents,
            metadataRepository = fixture.metadata,
            favoritesRepository = fixture.favorites,
            messageManager = fixture.messages,
            draftStore = store,
        )
        val withStore = EditorFixture(viewModel, fixture.documents, fixture.metadata, fixture.favorites, fixture.messages)
        withStore.documents.files[withStore.path] = "old"
        viewModel.load(withStore.path.toString())
        scheduler.advanceUntilIdle()
        return withStore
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
            // Isolate the journal per fixture: the default store is shared process-wide,
            // and concurrent tests using the same note path would otherwise recover
            // each other's drafts.
            draftStore = MapEditorDraftStore(),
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

        var saveGate: kotlinx.coroutines.CompletableDeferred<Unit>? = null

        override suspend fun saveDocument(
            document: Document,
            content: String,
            conflictPolicy: ConflictPolicy,
            existingConflictCopyPath: Path?,
        ): DocumentSaveResult {
            saveGate?.await()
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
                    ?: uniquePath(parent / buildConflictCopyName(document.path.name))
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
            val actual = uniquePath(path)
            files[actual] = content
            return Document.fromPath(actual).copy(content = content)
        }

        private fun uniquePath(path: Path): Path {
            if (path !in files) return path
            val parent = path.parent ?: return path
            val dot = path.name.lastIndexOf('.')
            val base = if (dot > 0) path.name.substring(0, dot) else path.name
            val ext = if (dot > 0) path.name.substring(dot) else ""
            var index = 1
            while (true) {
                val candidate = parent / "$base ($index)$ext"
                if (candidate !in files) return candidate
                index++
            }
        }

        override suspend fun deleteDocument(path: Path): Boolean = files.remove(path) != null

        override suspend fun deleteDocumentIfUnchanged(path: Path, expectedContent: String): Boolean {
            if (files[path] != expectedContent) return false
            return files.remove(path) != null
        }

    override suspend fun renameDocument(document: Document, newName: String): DocumentRenameResult {
            // One suspension gate shared with saveDocument — enough to reproduce
            // edits arriving mid-flight for either repository operation.
            saveGate?.await()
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

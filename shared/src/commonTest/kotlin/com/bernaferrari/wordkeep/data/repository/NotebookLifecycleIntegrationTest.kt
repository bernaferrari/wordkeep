package com.bernaferrari.wordkeep.data.repository

import com.bernaferrari.wordkeep.domain.repository.ConflictPolicy
import com.bernaferrari.wordkeep.domain.repository.DocumentSaveResult
import com.bernaferrari.wordkeep.domain.repository.MetadataReconciliationState
import com.bernaferrari.wordkeep.test.InMemoryFavoritesRepository
import com.bernaferrari.wordkeep.test.InMemoryNoteMetadataRepository
import com.bernaferrari.wordkeep.test.InMemorySettingsRepository
import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * End-to-end lifecycle over the real DocumentRepository + FileRepository sharing one fake
 * filesystem: create, external edit, conflict preservation, rename, trash/restore collision,
 * and reopen through a fresh repository — asserting exact bytes of every survivor.
 */
class NotebookLifecycleIntegrationTest {
    @Test
    fun fullLifecyclePreservesEverySurvivorExactly() = runTest {
        val fs = FakeFileSystem()
        fs.createDirectories("/Notebook".toPath())
        val settings = InMemorySettingsRepository()
        val metadata = InMemoryNoteMetadataRepository()
        val reconciliation = MetadataReconciliationState()
        val documents = DocumentRepository.createForTesting(
            settingsRepository = settings,
            noteMetadataRepository = metadata,
            favoritesRepository = InMemoryFavoritesRepository(),
            reconciliationState = reconciliation,
            fileSystem = fs,
        )
        val files = FileRepository.createForTesting(
            settingsRepository = settings,
            fileSystem = fs,
        )

        // Two notes created through the real repositories.
        val first = documents.createDocument("/Notebook/first.md".toPath(), "first v1")
        val second = documents.createDocument("/Notebook/second.md".toPath(), "second v1")
        assertNotNull(first)
        assertNotNull(second)

        // Simulated external edit while our copy of first.md is stale.
        fs.write("/Notebook/first.md".toPath()) { writeUtf8("first v2 external") }
        val conflictResult = documents.saveDocument(first, "first v1 + local edit")
        assertTrue(conflictResult is DocumentSaveResult.Conflict, "stale save must produce a conflict")
        val conflictCopy = conflictResult.conflictCopyPath
        assertNotNull(conflictCopy, "conflict copy must be written")

        // Rename the second note.
        val renameResult = documents.renameDocument(second, "renamed.md")
        val renamedPath = (renameResult as? com.bernaferrari.wordkeep.domain.repository.DocumentRenameResult.Renamed)?.path
        assertNotNull(renamedPath)

        // Trash and restore into an occupied name.
        val trashed = files.moveToTrash(renamedPath)
        assertNotNull(trashed)
        fs.write("/Notebook/renamed.md".toPath()) { writeUtf8("occupier") }
        val restored = files.restoreFromTrash(trashed)
        assertNotNull(restored)

        // Reopen everything through a FRESH repository pair — no in-memory state carried over.
        val freshDocuments = DocumentRepository.createForTesting(
            settingsRepository = settings,
            noteMetadataRepository = metadata,
            favoritesRepository = InMemoryFavoritesRepository(),
            reconciliationState = MetadataReconciliationState(),
            fileSystem = fs,
        )

        assertEquals("first v2 external", freshDocuments.readContent("/Notebook/first.md".toPath()),
            "external edit must be the survivor at the original path")
        assertEquals("first v1 + local edit", freshDocuments.readContent(conflictCopy),
            "conflict copy must preserve the local bytes exactly")
        assertEquals("second v1", freshDocuments.readContent(restored),
            "restored note must preserve its bytes exactly")
        assertEquals("occupier", freshDocuments.readContent("/Notebook/renamed.md".toPath()),
            "occupying note must be preserved exactly")
        assertEquals(null, freshDocuments.readContent("/Notebook/second.md".toPath()),
            "the pre-rename path must be gone")
    }
}

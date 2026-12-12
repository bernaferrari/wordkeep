package com.bernaferrari.wordkeep.data.repository

import com.bernaferrari.wordkeep.domain.model.Document
import com.bernaferrari.wordkeep.domain.repository.ConflictPolicy
import com.bernaferrari.wordkeep.domain.repository.DocumentRenameResult
import com.bernaferrari.wordkeep.domain.repository.DocumentSaveResult
import com.bernaferrari.wordkeep.domain.repository.MetadataReconciliationState
import com.bernaferrari.wordkeep.domain.usecase.IndexNoteMetadataUseCase
import com.bernaferrari.wordkeep.test.InMemoryFavoritesRepository
import com.bernaferrari.wordkeep.test.InMemoryNoteMetadataRepository
import com.bernaferrari.wordkeep.test.InMemorySettingsRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okio.ForwardingFileSystem
import okio.Path
import okio.Sink
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DocumentRepositoryTest {
    @Test
    fun invalidBytesCannotBeOpenedOrOverwritten() = runTest {
        val fixture = documentFixture()
        val path = fixture.root / "example.md"
        for (bytes in listOf(byteArrayOf(-119, 80, 78, 71), byteArrayOf(65, 0, 66))) {
            fixture.fs.write(path) { write(bytes) }
            assertNull(fixture.documents.loadDocument(path))
            assertIs<DocumentSaveResult.Failed>(
                fixture.documents.saveDocument(fixture.document(path, "old"), "edited", ConflictPolicy.OVERWRITE)
            )
            kotlin.test.assertContentEquals(bytes, fixture.fs.read(path) { readByteArray() })
        }
    }

    @Test
    fun saveDocument_updatesFileAndMetadata() = runTest {
        val fixture = documentFixture()
        val path = fixture.writeNote("note.md", "old")
        val document = fixture.document(path, "old")

        val result = fixture.documents.saveDocument(document, "new")

        val saved = assertIs<DocumentSaveResult.Saved>(result)
        assertTrue(saved.metadataSynced)
        assertEquals("new", fixture.read(path))
        assertEquals("new", fixture.metadata.getNoteByPath(path.toString())?.preview)
    }

    @Test
    fun saveDocument_detectsExternalEditAndPreservesBothVersions() = runTest {
        val fixture = documentFixture()
        val path = fixture.writeNote("note.md", "v1")
        val document = fixture.document(path, "v1")
        fixture.writeExisting(path, "external")

        val result = fixture.documents.saveDocument(document, "local")

        val conflict = assertIs<DocumentSaveResult.Conflict>(result)
        assertEquals("external", fixture.read(path))
        val copyPath = assertNotNull(conflict.conflictCopyPath)
        assertEquals("local", fixture.read(copyPath))
        assertEquals("external", conflict.diskDocument.content)
    }

    @Test
    fun saveDocument_sameContentAsDiskDoesNotCreateConflict() = runTest {
        val fixture = documentFixture()
        val path = fixture.writeNote("note.md", "v1")
        val document = fixture.document(path, "v1")
        fixture.writeExisting(path, "same")

        val result = fixture.documents.saveDocument(document, "same")

        assertIs<DocumentSaveResult.Saved>(result)
        assertFalse(fixture.fs.exists("/Notebook/note (conflict).md".toPath()))
    }

    @Test
    fun saveDocument_overwritePolicyReplacesExternalEdits() = runTest {
        val fixture = documentFixture()
        val path = fixture.writeNote("note.md", "v1")
        val document = fixture.document(path, "v1")
        fixture.writeExisting(path, "external")

        val result = fixture.documents.saveDocument(document, "local", conflictPolicy = ConflictPolicy.OVERWRITE)

        assertIs<DocumentSaveResult.Saved>(result)
        assertEquals("local", fixture.read(path))
    }

    @Test
    fun saveDocument_failOnConflictReturnsConflictWithoutWritingCopy() = runTest {
        val fixture = documentFixture()
        val path = fixture.writeNote("note.md", "v1")
        val document = fixture.document(path, "v1")
        fixture.writeExisting(path, "external")

        val result = fixture.documents.saveDocument(document, "local", conflictPolicy = ConflictPolicy.FAIL_ON_CONFLICT)

        val conflict = assertIs<DocumentSaveResult.Conflict>(result)
        assertNull(conflict.conflictCopyPath)
        assertEquals("external", fixture.read(path))
        assertFalse(fixture.fs.exists("/Notebook/note (conflict).md".toPath()))
    }

    @Test
    fun saveDocument_missingFileReturnsNotFound() = runTest {
        val fixture = documentFixture()
        val path = "/Notebook/missing.md".toPath()

        val result = fixture.documents.saveDocument(fixture.document(path, "old"), "new")

        val failed = assertIs<DocumentSaveResult.Failed>(result)
        assertEquals(DocumentSaveResult.FailureReason.NOT_FOUND, failed.reason)
    }

    @Test
    fun saveDocument_metadataFailureStillSavesFileAndReconcilesViaIndexUseCase() = runTest {
        val fixture = documentFixture()
        val path = fixture.writeNote("note.md", "old")
        val useCase = fixture.indexUseCase()
        useCase(fixture.root)
        fixture.metadata.failNextUpsert = true

        val result = fixture.documents.saveDocument(fixture.document(path, "old"), "new")

        val saved = assertIs<DocumentSaveResult.Saved>(result)
        assertFalse(saved.metadataSynced)
        assertEquals("new", fixture.read(path))
        assertTrue(path.toString() in fixture.reconciliation.snapshot().dirtyPaths)

        useCase(fixture.root)

        assertEquals("new", fixture.metadata.getNoteByPath(path.toString())?.preview)
        assertFalse(fixture.reconciliation.snapshot().hasPendingWork)
    }

    @Test
    fun renameDocument_movesFileUpdatesSettingsAndMetadata() = runTest {
        val fixture = documentFixture()
        val quick = fixture.writeNote("quicknote.md", "quick")
        val todo = fixture.writeNote("todo.txt", "todo")
        fixture.metadata.upsertFromPath(quick.toString(), 1)
        fixture.metadata.upsertFromPath(todo.toString(), 2)

        val quickResult = fixture.documents.renameDocument(fixture.document(quick, "quick"), "renamed-quick.md")
        val todoResult = fixture.documents.renameDocument(fixture.document(todo, "todo"), "renamed-todo.txt")

        val quickRenamed = assertIs<DocumentRenameResult.Renamed>(quickResult)
        val todoRenamed = assertIs<DocumentRenameResult.Renamed>(todoResult)
        assertTrue(quickRenamed.fullySynced)
        assertTrue(todoRenamed.fullySynced)
        assertEquals(quickRenamed.path.toString(), fixture.settings.getQuickNoteFilePath.first())
        assertEquals(todoRenamed.path.toString(), fixture.settings.getTodoFilePath.first())
        assertEquals("quick", fixture.read(quickRenamed.path))
        assertEquals("todo", fixture.read(todoRenamed.path))
        assertNotNull(fixture.metadata.getNoteByPath(quickRenamed.path.toString()))
        assertNotNull(fixture.metadata.getNoteByPath(todoRenamed.path.toString()))
    }

    @Test
    fun renameDocument_handlesNameCollisionWithoutOverwriting() = runTest {
        val fixture = documentFixture()
        val source = fixture.writeNote("source.md", "source")
        val target = fixture.writeNote("target.md", "target")

        val result = fixture.documents.renameDocument(fixture.document(source, "source"), "target.md")

        val renamed = assertIs<DocumentRenameResult.Renamed>(result)
        assertEquals("/Notebook/target (1).md", renamed.path.toString())
        assertEquals("target", fixture.read(target))
        assertEquals("source", fixture.read(renamed.path))
    }

    @Test
    fun renameDocument_retriesMetadataAndReferencesAfterRestart() = runTest {
        val fixture = documentFixture()
        val path = fixture.writeNote("quicknote.md", "content")
        fixture.metadata.upsertFromPath(path.toString(), 1)
        fixture.metadata.setColor(path.toString(), 7)
        fixture.metadata.setLabelsForPath(path.toString(), listOf("work"))
        val before = assertNotNull(fixture.metadata.getNoteByPath(path.toString()))
        fixture.favorites.addFavorite(path.toString())
        fixture.metadata.failNextUpdatePath = true
        fixture.settings.failNextWrite = true

        val result = fixture.documents.renameDocument(fixture.document(path, "content"), "renamed.md")
        val renamed = assertIs<DocumentRenameResult.Renamed>(result)
        assertFalse(renamed.metadataSynced)
        assertFalse(renamed.settingsSynced)
        assertEquals("content", fixture.read(renamed.path))

        val recovery = DocumentRenameRecovery.createForTesting(
            fixture.fs, fixture.settings, fixture.metadata, fixture.favorites,
        )
        val files = FileRepository.createForTesting(settingsRepository = fixture.settings, fileSystem = fixture.fs)
        val freshIndex = IndexNoteMetadataUseCase(files, fixture.metadata, MetadataReconciliationState(), recovery)
        freshIndex(fixture.root)
        freshIndex(fixture.root)

        val recovered = assertNotNull(fixture.metadata.getNoteByPath(renamed.path.toString()))
        assertEquals(before.id, recovered.id)
        assertEquals(7, recovered.color)
        assertEquals(listOf("work"), recovered.labels.map { it.name })
        assertNull(fixture.metadata.getNoteByPath(path.toString()))
        assertEquals(renamed.path.toString(), fixture.settings.getQuickNoteFilePath.first())
        assertEquals(setOf(renamed.path.toString()), fixture.favorites.favorites.first())
        assertTrue(fixture.fs.list("/Private/.wordkeep-renames".toPath()).isEmpty())
    }

    @Test
    fun saveDocument_preservesExternalEditMadeDuringStaging() = runTest {
        val fixture = documentFixture()
        val path = fixture.writeNote("note.md", "original")
        val racingFs = object : ForwardingFileSystem(fixture.fs) {
            private var edited = false

            override fun sink(file: Path, mustCreate: Boolean): Sink {
                val sink = super.sink(file, mustCreate)
                if (!edited && file.name.startsWith(".wordkeep-") && file.name.endsWith(".tmp")) {
                    edited = true
                    fixture.writeExisting(path, "external edit during staging")
                }
                return sink
            }
        }
        val documents = DocumentRepository.createForTesting(
            fixture.settings, fixture.metadata, fileSystem = racingFs, favoritesRepository = fixture.favorites,
        )

        val result = documents.saveDocument(fixture.document(path, "original"), "local edit")

        val conflict = assertIs<DocumentSaveResult.Conflict>(result)
        assertEquals("external edit during staging", fixture.read(path))
        assertEquals("local edit", fixture.read(assertNotNull(conflict.conflictCopyPath)))
    }

    @Test
    fun createAndDeleteDocument_surviveMetadataErrors() = runTest {
        val fixture = documentFixture()
        fixture.metadata.failNextUpsert = true
        val path = "/Notebook/created.md".toPath()

        val created = fixture.documents.createDocument(path, "created")

        assertNotNull(created)
        assertEquals("created", fixture.read(path))
        assertTrue(fixture.reconciliation.snapshot().hasPendingWork)

        fixture.metadata.failNextDelete = true
        val deleted = fixture.documents.deleteDocument(path)

        assertTrue(deleted)
        assertFalse(fixture.fs.exists(path))
        assertTrue(fixture.reconciliation.snapshot().fullScanNeeded)
    }

    private fun documentFixture(): DocumentFixture {
        val fs = FakeFileSystem()
        val root = "/Notebook".toPath()
        fs.createDirectories(root)
        val settings = InMemorySettingsRepository()
        val metadata = InMemoryNoteMetadataRepository()
        val favorites = InMemoryFavoritesRepository()
        val reconciliation = MetadataReconciliationState()
        val documents = DocumentRepository.createForTesting(
            settingsRepository = settings,
            noteMetadataRepository = metadata,
            favoritesRepository = favorites,
            reconciliationState = reconciliation,
            fileSystem = fs,
        )
        return DocumentFixture(fs, root, settings, metadata, favorites, reconciliation, documents)
    }

    private class DocumentFixture(
        val fs: FakeFileSystem,
        val root: Path,
        val settings: InMemorySettingsRepository,
        val metadata: InMemoryNoteMetadataRepository,
        val favorites: InMemoryFavoritesRepository,
        val reconciliation: MetadataReconciliationState,
        val documents: DocumentRepository,
    ) {
        fun writeNote(name: String, content: String): Path {
            val path = root / name
            fs.write(path) { writeUtf8(content) }
            return path
        }

        fun writeExisting(path: Path, content: String) {
            fs.write(path) { writeUtf8(content) }
        }

        fun read(path: Path): String = fs.read(path) { readUtf8() }

        fun document(path: Path, content: String): Document =
            Document.fromPath(path).copy(content = content, lastModified = fs.metadataOrNull(path)?.lastModifiedAtMillis ?: 0L)

        fun indexUseCase(): IndexNoteMetadataUseCase {
            val files = FileRepository.createForTesting(settingsRepository = settings, fileSystem = fs)
            return IndexNoteMetadataUseCase(files, metadata, reconciliation)
        }
    }

    @Test
    fun loadDocument_recognizesTodoInsideCustomNotebookDirectory() = runTest {
        val fixture = documentFixture()
        fixture.settings.setNotebookDirectory("/Custom")
        fixture.settings.setTodoFilePath("")
        fixture.fs.createDirectories("/Custom".toPath())
        val path = "/Custom/todo.txt".toPath()
        fixture.fs.write(path) { writeUtf8("task one") }

        val document = fixture.documents.loadDocument(path)

        assertNotNull(document)
        assertEquals(com.bernaferrari.wordkeep.domain.model.DocumentFormat.TODOTXT, document.format)
    }
}

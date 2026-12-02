package com.bernaferrari.wordkeep.util

import com.bernaferrari.wordkeep.data.repository.DocumentRepository
import com.bernaferrari.wordkeep.domain.repository.DocumentSaveResult
import com.bernaferrari.wordkeep.test.InMemoryFavoritesRepository
import com.bernaferrari.wordkeep.test.InMemoryNoteMetadataRepository
import com.bernaferrari.wordkeep.test.InMemorySettingsRepository
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import okio.FileSystem
import okio.IOException
import okio.Path
import okio.Path.Companion.toPath

class KeyValueFileSystemTest {
    @Test
    fun writeReadListAndMetadataRoundTrip() {
        val store = MemoryKeyValueStore()
        val fs = createFileSystem(store)
        val path = "/Notebook/note.md".toPath()

        fs.writeText(path, "hello")

        assertEquals("hello", fs.readText(path))
        assertEquals(listOf(path), fs.list("/Notebook".toPath()))
        val metadata = fs.metadata(path)
        assertTrue(metadata.isRegularFile)
        assertEquals(5L, metadata.size)
    }

    @Test
    fun overwriteCopyOnWriteReplacesBlobReferenceAndDeletesOldBlob() {
        val store = MemoryKeyValueStore()
        val fs = createFileSystem(store)
        val path = "/Notebook/note.md".toPath()
        fs.writeText(path, "one")
        val firstBlobs = store.blobKeys()

        fs.writeText(path, "two")

        val secondBlobs = store.blobKeys()
        assertEquals("two", fs.readText(path))
        assertEquals(1, firstBlobs.size)
        assertEquals(1, secondBlobs.size)
        assertNotEquals(firstBlobs, secondBlobs)
    }

    @Test
    fun documentSavePublishesOneIndexUpdateAndLeavesAttachmentsAlone() = runTest {
        val store = MemoryKeyValueStore()
        val fs = createFileSystem(store)
        val note = "/Notebook/note.md".toPath()
        val attachment = "/Notebook/image.png".toPath()
        fs.writeText(attachment, "image data")
        val attachmentKey = store.blobKeys().single()
        fs.writeText(note, "before")
        val documents = documentRepository(fs)
        val document = assertNotNull(documents.loadDocument(note))
        store.resetTracking()

        val result = documents.saveDocument(document, "after")

        assertTrue(result is DocumentSaveResult.Saved)
        assertEquals(1, store.writeCount(INDEX_KEY))
        assertEquals(0, store.readCount(attachmentKey))
        assertEquals(0, store.writeCount(attachmentKey))
        assertEquals("after", fs.readText(note))
    }

    @Test
    fun separateInstancesSeeCommittedCrossTabWrites() {
        val store = MemoryKeyValueStore()
        val first = createFileSystem(store)
        val second = createFileSystem(store)
        val path = "/Notebook/note.md".toPath()

        first.writeText(path, "first")
        second.writeText(path, "second")

        assertEquals("second", first.readText(path))
    }

    @Test
    fun atomicMoveMovesFileWithoutRewritingBlob() {
        val store = MemoryKeyValueStore()
        val fs = createFileSystem(store)
        val source = "/Notebook/note.md".toPath()
        val target = "/Notebook/archive.md".toPath()
        fs.writeText(source, "content")
        val originalBlobs = store.blobKeys()

        fs.atomicMove(source, target)

        assertFalse(fs.exists(source))
        assertTrue(fs.exists(target))
        assertEquals("content", fs.readText(target))
        assertEquals(originalBlobs, store.blobKeys())
    }

    @Test
    fun directoryMoveRemapsChildrenWithoutRewritingBlobs() {
        val store = MemoryKeyValueStore()
        val fs = createFileSystem(store)
        fs.createDirectory("/Notebook/folder".toPath())
        val source = "/Notebook/folder/note.md".toPath()
        fs.writeText(source, "content")
        val originalBlobs = store.blobKeys()

        fs.atomicMove("/Notebook/folder".toPath(), "/Notebook/archive".toPath())

        assertFalse(fs.exists("/Notebook/folder".toPath()))
        assertEquals("content", fs.readText("/Notebook/archive/note.md".toPath()))
        assertEquals(originalBlobs, store.blobKeys())
    }

    @Test
    fun sinkMustCreateAndNonEmptyDirectoryDeleteFail() {
        val fs = createFileSystem(MemoryKeyValueStore())
        val path = "/Notebook/note.md".toPath()
        fs.writeText(path, "content")

        assertFailsWith<IOException> {
            fs.write(path, mustCreate = true) { writeUtf8("replacement") }
        }
        assertFailsWith<IOException> {
            fs.delete("/Notebook".toPath(), mustExist = true)
        }
    }


    @Test
    fun savingSmallNoteDoesNotReadOrRewriteUnrelatedLargeAttachment() = runTest {
        val store = MemoryKeyValueStore()
        val fs = createFileSystem(store)
        val pngPath = "/Notebook/image.png".toPath()
        val pngBytes = ByteArray(32 * 1024) { (it % 251).toByte() }
        fs.write(pngPath) { write(pngBytes) }
        val pngBlobKey = store.blobKeys().single()
        val notePath = "/Notebook/note.md".toPath()
        val repository = documentRepository(fs)
        repository.createDocument(notePath, "old")
        val loaded = repository.loadDocument(notePath)!!
        store.resetTracking()

        val result = repository.saveDocument(loaded, "new")

        assertTrue(result is DocumentSaveResult.Saved)
        assertEquals("new", fs.readText(notePath))
        assertEquals(0, store.readCount(pngBlobKey))
        assertEquals(0, store.writeCount(pngBlobKey))
        assertContentEquals(pngBytes, fs.read(pngPath) { readByteArray() })
    }

    @Test
    fun twoTabsEditingDifferentFilesDoNotOverwriteEachOther() = runTest {
        val store = MemoryKeyValueStore()
        val firstRepository = documentRepository(createFileSystem(store))
        val secondRepository = documentRepository(createFileSystem(store))
        val firstPath = "/Notebook/first.md".toPath()
        val secondPath = "/Notebook/second.md".toPath()
        val firstInitial = firstRepository.createDocument(firstPath, "first v1")!!
        val secondInitial = secondRepository.createDocument(secondPath, "second v1")!!
        val firstLoaded = firstRepository.loadDocument(firstPath)!!
        val secondLoaded = secondRepository.loadDocument(secondPath)!!

        secondRepository.saveDocument(secondLoaded, "second v2")
        firstRepository.saveDocument(firstLoaded, "first v2")

        assertEquals("first v2", firstRepository.readContent(firstPath))
        assertEquals("second v2", secondRepository.readContent(secondPath))
        assertEquals("first v1", firstInitial.content)
        assertEquals("second v1", secondInitial.content)
    }

    @Test
    fun twoTabsEditingSameFileTriggerConflictDetectionAndPreserveBoth() = runTest {
        val store = MemoryKeyValueStore()
        val firstRepository = documentRepository(createFileSystem(store))
        val secondRepository = documentRepository(createFileSystem(store))
        val path = "/Notebook/shared.md".toPath()
        firstRepository.createDocument(path, "v1")
        val firstLoaded = firstRepository.loadDocument(path)!!
        val secondLoaded = secondRepository.loadDocument(path)!!

        val secondSave = secondRepository.saveDocument(secondLoaded, "v2")
        assertTrue(secondSave is DocumentSaveResult.Saved)
        val firstSave = firstRepository.saveDocument(firstLoaded, "v1 + A")

        assertTrue(firstSave is DocumentSaveResult.Conflict)
        val conflict = firstSave
        assertEquals("v2", firstRepository.readContent(path))
        assertEquals("v1 + A", firstRepository.readContent(conflict.conflictCopyPath!!))
    }

    @Test
    fun migratesLegacyV1SnapshotIncludingBinaryAttachmentAndRemovesLegacyKey() {
        val store = MemoryKeyValueStore()
        store.setString(
            LEGACY_V1_KEY,
            """{"directories":["/Notebook"],"files":{"/Notebook/attachment.bin":[0,1,2,127],"/Notebook/note.md":[104,105]}}""",
        )

        val fs = createFileSystem(store)

        assertNull(store.getString(LEGACY_V1_KEY))
        assertEquals("hi", fs.readText("/Notebook/note.md".toPath()))
        assertContentEquals(byteArrayOf(0, 1, 2, 127), fs.read("/Notebook/attachment.bin".toPath()) { readByteArray() })
        assertTrue(fs.exists("/Notebook".toPath()))
    }

    @Test
    fun storageWriteFailureLeavesExistingFileAndIndexIntact() {
        val store = MemoryKeyValueStore()
        val fs = createFileSystem(store)
        val path = "/Notebook/note.md".toPath()
        fs.writeText(path, "old")
        val indexBefore = store.getString(INDEX_KEY)
        val blobsBefore = store.blobKeys()
        store.failWrites = true

        assertFailsWith<IOException> {
            fs.writeText(path, "new")
        }

        store.failWrites = false
        assertEquals("old", fs.readText(path))
        assertEquals(indexBefore, store.getString(INDEX_KEY))
        assertEquals(blobsBefore, store.blobKeys())
    }

    @Test
    fun readWriteFileHandlePersistsOnFlush() {
        val fs = createFileSystem(MemoryKeyValueStore())
        val path = "/Notebook/note.md".toPath()
        fs.writeText(path, "old")
        val bytes = "changed".encodeToByteArray()

        val handle = fs.openReadWrite(path, mustCreate = false, mustExist = true)
        try {
            handle.write(0, bytes, 0, bytes.size)
            handle.flush()
        } finally {
            handle.close()
        }

        assertEquals("changed", fs.readText(path))
    }

    @Test
    fun openReadWrite_mustCreatePersistsEmptyFileOnClose() {
        val fs = createFileSystem(MemoryKeyValueStore())
        val path = "/Notebook/empty.md".toPath()

        val handle = fs.openReadWrite(path, mustCreate = true, mustExist = false)
        handle.close()

        assertTrue(fs.exists(path))
        assertEquals(0L, fs.metadata(path).size)
        assertFailsWith<IOException> {
            fs.openReadWrite(path, mustCreate = true, mustExist = false)
        }
    }

    @Test
    fun init_survivesRestrictedStorageAndBootsWithSeedDirectories() {
        val store = MemoryKeyValueStore()
        store.failWrites = true
        store.failReads = true

        val fs = createFileSystem(store)

        // Boot must not throw; seed directory is visible via the in-memory fallback index.
        assertTrue(fs.exists("/Notebook".toPath()) || fs.list("/".toPath()).any { it.name == "Notebook" })
    }

    @Test
    fun corruptIndexIsNeverOverwrittenByMutation() {
        val store = MemoryKeyValueStore()
        createFileSystem(store) // seeds a valid index
        store.setRaw(INDEX_KEY, "!!!not-json!!!")
        val fs = createFileSystem(store)
        fs.invalidateCache()

        assertFailsWith<IOException> {
            fs.write("/Notebook/note.md".toPath()) { writeUtf8("data") }
        }
        assertFailsWith<IOException> { fs.listAuthoritative("/".toPath()) }
        assertEquals("!!!not-json!!!", store.getString(INDEX_KEY), "corrupt index must never be overwritten")
    }

    @Test
    fun unreadableIndexMutationThrowsIOExceptionNotSilentFallback() {
        val store = MemoryKeyValueStore()
        val fs = createFileSystem(store)
        fs.writeText("/Notebook/note.md".toPath(), "precious")
        store.failingReadKeys += INDEX_KEY
        fs.invalidateCache()

        assertFailsWith<IOException> {
            fs.writeText("/Notebook/other.md".toPath(), "data")
        }
        store.failingReadKeys.clear()
        fs.invalidateCache()
        assertEquals("precious", fs.readText("/Notebook/note.md".toPath()), "existing bytes must survive")
    }

    @Test
    fun malformedLegacySnapshotFailsBootInsteadOfEmptyInitialization() {
        val store = MemoryKeyValueStore()
        store.setRaw(LEGACY_V1_KEY, "{not valid json")

        val fs = createFileSystem(store)
        // Mutations must fail rather than initialize empty storage over the corrupt legacy data.
        assertFailsWith<IOException> {
            fs.writeText("/Notebook/note.md".toPath(), "data")
        }
        assertEquals("{not valid json", store.getString(LEGACY_V1_KEY), "corrupt legacy must be preserved")
    }

    @Test
    fun failedMigrationLeavesLegacyIntactAndRetrySucceeds() {
        val store = MemoryKeyValueStore()
        store.setRaw(
            LEGACY_V1_KEY,
            """{"directories":["/Notebook"],"files":{"/Notebook/note.md":[104,105]}}""",
        )
        // Sabotage blob writes so the first migration attempt fails mid-way.
        val originalStore = store
        val saboteur = object : KeyValueStore {
            var blobWritesSeen = 0
            override fun getString(key: String): String? = originalStore.getString(key)
            override fun setString(key: String, value: String) {
                if (key.startsWith(BLOB_KEY_PREFIX) && blobWritesSeen == 0) {
                    blobWritesSeen++
                    throw IllegalStateException("Simulated migration write failure")
                }
                originalStore.setString(key, value)
            }
            override fun remove(key: String) = originalStore.remove(key)
        }

        // Boot never throws (in-memory fallback); the failed migration must leave the legacy
        // snapshot intact and roll back any uncommitted blobs.
        val fs = createFileSystem(saboteur)
        assertTrue(store.getString(LEGACY_V1_KEY) != null, "legacy snapshot must survive a failed migration")
        assertTrue(store.blobKeys().isEmpty(), "uncommitted migration blobs must be rolled back")

        // The first mutation retries the boot/migration under lock — with the saboteur no
        // longer failing, migration completes instead of losing data.
        fs.writeText("/Notebook/new.md".toPath(), "new data")
        assertEquals("hi", fs.readText("/Notebook/note.md".toPath()), "migrated legacy bytes must survive")
        assertEquals("new data", fs.readText("/Notebook/new.md".toPath()))
        assertEquals(null, store.getString(LEGACY_V1_KEY), "legacy key removed after commit")
    }

    @Test
    fun foreignUnexpiredLockBlocksMutationAndIsLeftUntouched() {
        val store = MemoryKeyValueStore()
        val first = createFileSystem(store)
        first.writeText("/Notebook/note.md".toPath(), "v1")

        // Simulate another tab holding the lease far into the future.
        store.setRaw(LOCK_KEY, """{"owner":"other-tab","expiresAtMillis":999999999999}""")

        assertFailsWith<IOException> {
            first.writeText("/Notebook/note.md".toPath(), "v2")
        }
        assertEquals(
            """{"owner":"other-tab","expiresAtMillis":999999999999}""",
            store.getString(LOCK_KEY),
            "foreign lock record must not be clobbered",
        )
        assertEquals("v1", first.readText("/Notebook/note.md".toPath()), "content must be unchanged")
    }

    @Test
    fun blobCleanupFailureAfterCommitNeverDeletesNewBytes() {
        val store = MemoryKeyValueStore()
        val fs = createFileSystem(store)
        val path = "/Notebook/note.md".toPath()
        fs.writeText(path, "v1")
        val oldBlob = store.blobKeys().single()

        // Make removal of the OLD blob fail — the new committed blob must still survive intact.
        store.failingRemoveKeys += oldBlob
        fs.writeText(path, "v2 exactly")

        assertEquals("v2 exactly", fs.readText(path), "new committed bytes must be readable")

        // Reopen through a fresh instance and verify the exact same bytes.
        val reopened = createFileSystem(store)
        assertEquals("v2 exactly", reopened.readText(path))
    }

    @Test
    fun corruptBase64Blob_throwsIOExceptionNotIllegalArgument() {
        val store = MemoryKeyValueStore()
        val fs = createFileSystem(store)
        val path = "/Notebook/note.md".toPath()
        fs.writeText(path, "hello")

        // Corrupt the blob contents behind the index's back.
        val blobKey = store.blobKeys().single()
        store.setRaw(blobKey, "!!!not-valid-base64!!!")

        assertFailsWith<IOException> {
            fs.readText(path)
        }
    }

    private fun createFileSystem(store: KeyValueStore): KeyValueFileSystem =
        KeyValueFileSystem(store = store, clock = { 1_000L })

    private fun documentRepository(fileSystem: FileSystem): DocumentRepository =
        DocumentRepository.createForTesting(
            settingsRepository = InMemorySettingsRepository(),
            noteMetadataRepository = InMemoryNoteMetadataRepository(),
            favoritesRepository = InMemoryFavoritesRepository(),
            defaultNotebookPath = "/Notebook",
            fileSystem = fileSystem,
        )

    private fun FileSystem.writeText(path: Path, text: String) {
        write(path) { writeUtf8(text) }
    }

    private fun FileSystem.readText(path: Path): String = read(path) { readUtf8() }
    @Test
    fun blankOrWrongShapeIndexIsNeverOverwrittenByBoot() {
        val store = MemoryKeyValueStore()
        // Wrong-shape v2 payload: valid JSON object, missing required index keys.
        store.setString("markor.web.fs.v2.index", "{}")
        val fs = KeyValueFileSystem(store)

        val readResult = runCatching { fs.metadataAuthoritative("/Notebook".toPath()) }

        assertTrue(readResult.isFailure, "wrong-shape index must fail authoritative reads")
        assertEquals("{}", store.getString("markor.web.fs.v2.index"),
            "a corrupted index must never be overwritten by boot")

        // Blank payload is corruption too, not absence.
        store.setString("markor.web.fs.v2.index", "")
        val fs2 = KeyValueFileSystem(store)
        val blankRead = runCatching { fs2.metadataAuthoritative("/Notebook".toPath()) }
        assertTrue(blankRead.isFailure, "blank index must fail authoritative reads")
        assertEquals("", store.getString("markor.web.fs.v2.index"), "blank index must survive untouched")
    }

    @Test
    fun authoritativeMetadataFailsOnUnreadableIndexInsteadOfConfirmingAbsent() {
        val store = MemoryKeyValueStore()
        store.setString("markor.web.fs.v2.index", "not json at all")
        val fs = KeyValueFileSystem(store)

        val result = runCatching { fs.metadataAuthoritative("/Notebook/note.md".toPath()) }

        assertTrue(result.isFailure,
            "destructive decisions must see a failure, never a confirmed-absent answer")
    }

    @Test
    fun validIndexStillReadsAndWritesNormally() {
        val store = MemoryKeyValueStore()
        val fs = KeyValueFileSystem(store)
        fs.createDirectories("/Notebook".toPath())
        fs.write("/Notebook/note.md".toPath()) { writeUtf8("content") }

        val metadata = fs.metadataAuthoritative("/Notebook/note.md".toPath())

        assertNotNull(metadata)
        assertTrue(metadata.isRegularFile)
        assertEquals("content", fs.read("/Notebook/note.md".toPath()) { readUtf8() })
    }

}

private class RestrictedStorageException : Exception("Simulated restricted storage")

private class MemoryKeyValueStore : KeyValueStore {
    private val values = mutableMapOf<String, String>()
    private val reads = mutableMapOf<String, Int>()
    private val writes = mutableMapOf<String, Int>()
    var failWrites = false
    var failReads = false
    val failingReadKeys = mutableSetOf<String>()
    val failingWriteKeys = mutableSetOf<String>()
    val failingRemoveKeys = mutableSetOf<String>()

    override fun getString(key: String): String? {
        if (failReads || key in failingReadKeys) throw RestrictedStorageException()
        reads[key] = (reads[key] ?: 0) + 1
        return values[key]
    }

    override fun setString(key: String, value: String) {
        if (failWrites || key in failingWriteKeys) throw IllegalStateException("Simulated storage quota failure")
        writes[key] = (writes[key] ?: 0) + 1
        values[key] = value
    }

    override fun remove(key: String) {
        if (key in failingRemoveKeys) throw IllegalStateException("Simulated remove failure")
        values.remove(key)
    }

    fun setRaw(key: String, value: String) {
        values[key] = value
    }

    fun resetTracking() {
        reads.clear()
        writes.clear()
    }

    fun readCount(key: String): Int = reads[key] ?: 0
    fun writeCount(key: String): Int = writes[key] ?: 0

    fun blobKeys(): Set<String> = values.keys.filter { it.startsWith(BLOB_KEY_PREFIX) }.toSet()


}
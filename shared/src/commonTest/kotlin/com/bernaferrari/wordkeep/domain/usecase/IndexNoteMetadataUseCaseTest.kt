package com.bernaferrari.wordkeep.domain.usecase

import com.bernaferrari.wordkeep.domain.model.NoteLabel
import com.bernaferrari.wordkeep.domain.model.NoteMetadata
import com.bernaferrari.wordkeep.domain.repository.FileInfo
import com.bernaferrari.wordkeep.domain.repository.IFileRepository
import com.bernaferrari.wordkeep.domain.repository.INoteMetadataRepository
import com.bernaferrari.wordkeep.domain.repository.MetadataReconciliationState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import okio.Path
import okio.Path.Companion.toPath

class IndexNoteMetadataUseCaseTest {
    @Test
    fun invoke_unavailableRootKeepsAllMetadata() = runTest {
        val files = FakeFileRepository(rootAvailable = false)
        val metadata = FakeMetadataRepository(
            indexed = mutableListOf(),
            notes = listOf(
                note("/notes/readme.md", updatedAt = 1),
                note("/notes/deleted.md", updatedAt = 1),
            ),
        )
        IndexNoteMetadataUseCase(files, metadata, MetadataReconciliationState())("/notes".toPath())

        assertEquals(emptyList(), metadata.deleted, "an unreadable root must never prune metadata")
        assertEquals(emptyList(), metadata.indexed, "nothing should be indexed against a missing root")
        assertEquals(emptyList(), files.reads, "no file reads should happen without a confirmed root")
    }

    @Test
    fun invoke_availableRootStillPrunesReallyDeletedChild() = runTest {
        val files = FakeFileRepository()
        val metadata = FakeMetadataRepository(
            indexed = mutableListOf(),
            notes = listOf(
                note("/notes/readme.md", updatedAt = 0),
                note("/notes/deleted.md", updatedAt = 1),
            ),
        )
        IndexNoteMetadataUseCase(files, metadata, MetadataReconciliationState())("/notes".toPath())

        assertEquals(listOf("/notes/deleted.md"), metadata.deleted,
            "a confirmed-deleted child of an available root must still be pruned")
    }

    @Test
    fun invoke_indexesOnlySupportedExtensions() = runTest {
        val indexed = mutableListOf<String>()
        val useCase = IndexNoteMetadataUseCase(
            fileRepository = FakeFileRepository(),
            metadataRepository = FakeMetadataRepository(indexed),
            reconciliationState = MetadataReconciliationState(),
        )

        useCase("/notes".toPath())

        assertEquals(listOf("/notes/readme.md", "/notes/todo.txt"), indexed)
    }

    @Test
    fun invoke_preservesUnreadableNotesAndPrunesDeletedNotes() = runTest {
        val files = FakeFileRepository(unreadable = setOf("readme.md"))
        val metadata = FakeMetadataRepository(
            indexed = mutableListOf(),
            notes = listOf(
                note("/notes/readme.md", updatedAt = 1),
                note("/notes/todo.txt", updatedAt = 0),
                note("/notes/deleted.md", updatedAt = 1),
                note("/other/deleted.md", updatedAt = 1),
            ),
        )
        IndexNoteMetadataUseCase(files, metadata, MetadataReconciliationState())("/notes".toPath())

        assertEquals(listOf("readme.md"), files.reads)
        assertEquals(emptyList(), metadata.indexed)
        assertEquals(listOf("/notes/deleted.md"), metadata.deleted)
    }

    private fun note(path: String, updatedAt: Long) = NoteMetadata(
        id = 1, path = path, title = "Note", pinned = false, isArchived = false,
        color = null, preview = "Previously indexed", labels = emptyList(), updatedAt = updatedAt,
    )


    @Test
    fun invoke_failedUpsertMarksDirtyAndRetriesImmediately() = runTest {
        val base = FakeMetadataRepository(indexed = mutableListOf())
        var failUpsert = true
        var upsertAttempts = 0
        val metadata = object : INoteMetadataRepository by base {
            override suspend fun upsertFromContent(path: String, content: String, nowMillis: Long) {
                upsertAttempts++
                if (failUpsert) throw IllegalStateException("upsert boom")
                base.upsertFromContent(path, content, nowMillis)
            }
        }
        val reconciliation = MetadataReconciliationState()
        val useCase = IndexNoteMetadataUseCase(
            fileRepository = FakeFileRepository(),
            metadataRepository = metadata,
            reconciliationState = reconciliation,
        )

        useCase("/notes".toPath())
        assertEquals(emptyList(), base.indexed)
        val attemptsAfterFailure = upsertAttempts

        // Immediately retrying (well under the 10s throttle) must reprocess the file.
        failUpsert = false
        useCase("/notes".toPath())

        assertEquals(listOf("/notes/readme.md", "/notes/todo.txt"), base.indexed)
        kotlin.test.assertTrue(upsertAttempts > attemptsAfterFailure, "failed file must be retried despite throttle")
    }
}

private class FakeFileRepository(
    private val unreadable: Set<String> = emptySet(),
    private val rootAvailable: Boolean = true,
) : IFileRepository {
    val reads = mutableListOf<String>()

    override suspend fun listFilesRecursively(directory: Path, includePreview: Boolean): List<FileInfo> = listOf(
        file("readme.md"),
        file("photo.jpg"),
        file("todo.txt"),
    )

    override suspend fun readText(path: Path): String? {
        reads += path.name
        return if (path.name in unreadable) null else "content:${path.name}"
    }

    private fun file(name: String) = FileInfo(
        path = "/notes/$name".toPath(),
        name = name,
        isDirectory = false,
        size = 1,
        lastModified = 0,
        extension = name.substringAfterLast('.', ""),
    )

    override suspend fun listFiles(directory: Path): List<FileInfo> = emptyList()
    override suspend fun searchFiles(directory: Path, query: String, recursive: Boolean): List<FileInfo> = emptyList()
    override suspend fun getFileInfo(path: Path): FileInfo? = null
    override suspend fun createFile(parent: Path, name: String): Path? = null
    override suspend fun createFileWithContent(parent: Path, name: String, content: String): Path? = null
    override suspend fun createDirectory(parent: Path, name: String): Path? = null
    override suspend fun deleteTrashEntry(path: Path): Boolean = false
    override suspend fun moveToTrash(path: Path): Path? = null
    override suspend fun restoreFromTrash(path: Path): Path? = null
    override suspend fun emptyTrash() = com.bernaferrari.wordkeep.domain.repository.EmptyTrashResult(emptyList(), 0)
    override suspend fun listTrash(): List<FileInfo> = emptyList()
    override suspend fun getTrashPath(): Path = "/trash".toPath()
    override suspend fun renameFile(path: Path, newName: String): Path? = null
    override suspend fun copyFile(source: Path, destination: Path): Boolean = false
    override suspend fun moveFile(source: Path, destination: Path): Boolean = false
    override suspend fun isDirectory(path: Path): Boolean = rootAvailable && path == "/notes".toPath()
    override suspend fun isMissing(path: Path): Boolean = !isFile(path) && !isDirectory(path)
    override suspend fun isFile(path: Path): Boolean = path.name in setOf("readme.md", "todo.txt", "photo.jpg")
}

private class FakeMetadataRepository(
    val indexed: MutableList<String>,
    private val notes: List<NoteMetadata> = emptyList(),
) : INoteMetadataRepository {
    val deleted = mutableListOf<String>()
    override suspend fun upsertFromContent(path: String, content: String, nowMillis: Long) {
        indexed += path
    }

    override fun observeNotes(): Flow<List<NoteMetadata>> = flowOf(notes)
    override fun observeLabels(): Flow<List<NoteLabel>> = flowOf(emptyList())
    override suspend fun upsertFromPath(path: String, nowMillis: Long) = Unit
    override suspend fun getNoteByPath(path: String) = null
    override suspend fun updatePath(oldPath: String, newPath: String, nowMillis: Long) = Unit
    override suspend fun deleteByPath(path: String) { deleted += path }
    override suspend fun deleteByPathRecursively(path: String) = Unit
    override suspend fun setLabelsForPath(path: String, labels: List<String>) = Unit
    override suspend fun setColor(path: String, color: Int?) = Unit
    override suspend fun setArchived(path: String, archived: Boolean) = Unit
    override suspend fun togglePinned(path: String, nowMillis: Long) = Unit
}

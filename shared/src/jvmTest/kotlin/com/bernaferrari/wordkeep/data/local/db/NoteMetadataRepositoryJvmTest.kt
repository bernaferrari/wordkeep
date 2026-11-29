package com.bernaferrari.wordkeep.data.local.db

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NoteMetadataRepositoryJvmTest {
    @Test
    fun setLabelsForPath_sharedLabelPreservesExistingNoteLabelCrossRefs() = runTest {
        withRepository { repository ->
            repository.upsertFromPath("/notes/a.md", nowMillis = 100L)
            repository.upsertFromPath("/notes/b.md", nowMillis = 100L)

            repository.setLabelsForPath("/notes/a.md", listOf("work", "urgent"))
            repository.setLabelsForPath("/notes/b.md", listOf("work"))

            val noteA = assertNotNull(repository.getNoteByPath("/notes/a.md"))
            val noteB = assertNotNull(repository.getNoteByPath("/notes/b.md"))
            assertEquals(setOf("work", "urgent"), noteA.labels.map { it.name }.toSet())
            assertEquals(setOf("work"), noteB.labels.map { it.name }.toSet())
        }
    }

    @Test
    fun updatePath_overwritesStaleDestinationRowWithoutUniqueConstraintCrash() = runTest {
        withRepository { repository ->
            repository.upsertFromPath("/notes/old.md", nowMillis = 100L)
            repository.togglePinned("/notes/old.md", nowMillis = 150L)
            repository.setColor("/notes/old.md", 3)
            repository.upsertFromPath("/notes/new.md", nowMillis = 100L)

            repository.updatePath("/notes/old.md", "/notes/new.md", nowMillis = 200L)

            assertNull(repository.getNoteByPath("/notes/old.md"))
            val moved = assertNotNull(repository.getNoteByPath("/notes/new.md"))
            assertTrue(moved.pinned)
            assertEquals(3, moved.color)
        }
    }

    @Test
    fun setLabelsForPath_createsNoteRowWhenMissing() = runTest {
        withRepository { repository ->
            assertNull(repository.getNoteByPath("/notes/ghost.md"))

            repository.setLabelsForPath("/notes/ghost.md", listOf("work"))

            val note = assertNotNull(repository.getNoteByPath("/notes/ghost.md"))
            assertEquals(setOf("work"), note.labels.map { it.name }.toSet())
        }
    }

    @Test
    fun updatePath_updatesNoteTypeTitleAndTimestamp() = runTest {
        withRepository { repository ->
            repository.upsertFromPath("/notes/todo.txt", nowMillis = 100L)
            val before = assertNotNull(repository.getNoteByPath("/notes/todo.txt"))

            repository.updatePath("/notes/todo.txt", "/notes/todo.md", nowMillis = 500L)

            val moved = assertNotNull(repository.getNoteByPath("/notes/todo.md"))
            assertEquals(500L, moved.updatedAt)
            assertEquals("todo", moved.title)
            assertEquals(before.id, moved.id)
        }
    }

    @Test
    fun updatePath_preservesExplicitHeadingDerivedTitle() = runTest {
        withRepository { repository ->
            repository.upsertFromContent("/notes/note.md", "# My Custom Title\nbody", nowMillis = 100L)
            val before = assertNotNull(repository.getNoteByPath("/notes/note.md"))
            assertEquals("My Custom Title", before.title)

            repository.updatePath("/notes/note.md", "/notes/renamed.md", nowMillis = 200L)

            val moved = assertNotNull(repository.getNoteByPath("/notes/renamed.md"))
            assertEquals("My Custom Title", moved.title)
        }
    }

    @Test
    fun concurrentFirstWrites_preservePinColorArchiveLabelsAndContent() = runTest {
        withRepository { repository ->
            val path = "/notes/raced.md"
            // Race first writes that each read-modify-write the same not-yet-existing row.
            coroutineScope {
                listOf(
                    async { repository.togglePinned(path, nowMillis = 100) },
                    async { repository.setColor(path, 7) },
                    async { repository.setArchived(path, true) },
                    async { repository.setLabelsForPath(path, listOf("work", "urgent")) },
                    async { repository.upsertFromContent(path, "# Raced\n\nbody", nowMillis = 100) },
                ).forEach { it.await() }
            }

            val note = assertNotNull(repository.getNoteByPath(path))
            assertTrue(note.pinned, "pin must survive concurrent first writes")
            assertEquals(7, note.color, "color must survive concurrent first writes")
            assertTrue(note.isArchived, "archive must survive concurrent first writes")
            assertEquals(listOf("urgent", "work"), note.labels.map { it.name }.sorted(),
                "labels must survive concurrent first writes")
        }
    }

    private suspend fun withRepository(block: suspend (NoteMetadataRepository) -> Unit) {
        val database = Room.inMemoryDatabaseBuilder<NoteMetadataDatabase>()
            .setDriver(BundledSQLiteDriver())
            .build()
        try {
            block(NoteMetadataRepository(database.noteMetadataDao()))
        } finally {
            database.close()
        }
    }
}

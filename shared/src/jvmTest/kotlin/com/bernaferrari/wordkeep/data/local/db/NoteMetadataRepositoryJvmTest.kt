package com.bernaferrari.wordkeep.data.local.db

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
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

package com.bernaferrari.wordkeep.data.local.db

import kotlin.test.Test
import kotlin.test.assertEquals

class NoteMetadataMapperTest {
    @Test
    fun inferNoteType_usesOnlyFilenameExtension() {
        assertEquals("text", NoteMetadataMapper.inferNoteType("/Notebook/v1.0/README"))
        assertEquals("markdown", NoteMetadataMapper.inferNoteType("/Notebook/v1.0/note.md"))
    }

    @Test
    fun buildNoteEntityFromPath_preservesDotfileTitleAndTreatsItAsText() {
        val entity = NoteMetadataMapper.buildNoteEntityFromPath(
            path = "/Notebook/.env",
            existing = null,
            nowMillis = 1L,
        )

        assertEquals(".env", entity.title)
        assertEquals("text", entity.noteType)
    }

    @Test
    fun buildNoteEntityFromPath_stripsRealMarkdownExtension() {
        val entity = NoteMetadataMapper.buildNoteEntityFromPath(
            path = "/Notebook/note.md",
            existing = null,
            nowMillis = 1L,
        )

        assertEquals("note", entity.title)
        assertEquals("markdown", entity.noteType)
    }
}

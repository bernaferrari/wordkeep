package com.bernaferrari.wordkeep.domain.model

import kotlin.test.Test
import kotlin.test.assertEquals
import okio.Path.Companion.toPath

class DocumentFormatTest {
    @Test
    fun testFromExtension() {
        assertEquals(DocumentFormat.MARKDOWN, DocumentFormat.fromExtension(".md"))
        assertEquals(DocumentFormat.MARKDOWN, DocumentFormat.fromExtension("md"))
        assertEquals(DocumentFormat.MARKDOWN, DocumentFormat.fromExtension("MD"))
        assertEquals(DocumentFormat.PLAINTEXT, DocumentFormat.fromExtension(".txt"))
        assertEquals(DocumentFormat.PLAINTEXT, DocumentFormat.fromExtension(".unknown"))
    }

    @Test
    fun dotfileHasEmptyExtensionAndKeepsFullTitle() {
        val document = Document.fromPath("/Notebook/.env".toPath())
        assertEquals("", document.extension)
        assertEquals(".env", document.title)
    }

    @Test
    fun hiddenExtensionlessNamesAreNotNoteFiles() {
        assertEquals(false, isNoteFileName(".md"))
        assertEquals(true, isNoteFileName(".env.md"))
        assertEquals(true, isNoteFileName("note.md"))
    }
}

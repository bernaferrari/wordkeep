package com.bernaferrari.wordkeep.util

import okio.Path.Companion.toPath
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LocalImageUrlTest {
    private val markdownPath = "/Notebook/sub/note.md".toPath()

    @Test
    fun blankOrWhitespaceUrlsReturnNull() {
        assertNull(resolveImageUrl("", markdownPath))
        assertNull(resolveImageUrl("   ", markdownPath))
    }

    @Test
    fun whitespaceIsTrimmed() {
        assertEquals("https://example.com/a.png", resolveImageUrl("  https://example.com/a.png  ", markdownPath))
    }

    @Test
    fun fileAndContentUrisPassThrough() {
        assertEquals("file:///tmp/a.png", resolveImageUrl("file:///tmp/a.png", markdownPath))
        assertEquals("content://media/1", resolveImageUrl("content://media/1", markdownPath))
    }

    @Test
    fun relativePathsResolveAgainstParentDirectory() {
        assertEquals("/Notebook/sub/img.png", resolveImageUrl("img.png", markdownPath))
    }
}

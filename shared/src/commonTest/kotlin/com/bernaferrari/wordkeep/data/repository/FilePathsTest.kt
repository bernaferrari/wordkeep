package com.bernaferrari.wordkeep.data.repository

import kotlin.test.Test
import kotlin.test.assertEquals

class FilePathsTest {
    @Test
    fun zipArchiveNameFor_regularMarkdownUsesBaseName() {
        assertEquals("notes.zip", zipArchiveNameFor("notes.md"))
    }

    @Test
    fun zipArchiveNameFor_dotfileRetainsDotfileBase() {
        assertEquals(".env.zip", zipArchiveNameFor(".env"))
    }

    @Test
    fun zipArchiveNameFor_extensionlessUsesWholeName() {
        assertEquals("README.zip", zipArchiveNameFor("README"))
    }

    @Test
    fun zipArchiveNameFor_sanitizesTraversalBeforeDerivingName() {
        assertEquals(".._secret.zip", zipArchiveNameFor("../secret.md"))
    }
}

package com.bernaferrari.wordkeep.ui.screens.main

import androidx.compose.ui.graphics.Color
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SearchSnippetsTest {
    private val note = """
        # Lisbon in May

        Four slow days. **Book the tram early**, walk everything else.

        ## Day one
        - [x] Coffee at the miradouro
        - [ ] Tram 28 before 9 am
    """.trimIndent()

    @Test
    fun matchingLinesAreReturnedWithoutMarkdownMarkers() {
        assertEquals(
            listOf("Four slow days. Book the tram early, walk everything else.", "Tram 28 before 9 am"),
            searchSnippets(note, "TRAM"),
        )
    }

    @Test
    fun noContentMatchFallsBackToTheFirstLines() {
        assertEquals(listOf("Lisbon in May", "Four slow days. Book the tram early, walk everything else."), searchSnippets(note, "lisbon trip"))
    }

    @Test
    fun everyOccurrenceIsHighlighted() {
        val text = highlightMatches("Tram, then tram again", "tram", Color.Yellow, Color.Black)
        assertEquals(listOf(0 to 4, 11 to 15), text.spanStyles.map { it.start to it.end })
    }

    @Test
    fun literalMarkdownQueryKeepsRawLineSoHighlightWorks() {
        // The cleaned line strips the asterisks; a query for the literal markdown syntax
        // must fall back to the raw line or the highlight would have nothing to mark.
        val note = "Four slow days. **Book the tram early**, walk everything else."
        val snippets = searchSnippets(note, "**book")

        assertEquals(1, snippets.size)
        assertTrue(snippets.single().contains("**Book"), "raw literal must be preserved: ${snippets.single()}")
    }

    @Test
    fun purePunctuationLineMatchesRawLiteral() {
        // Cleaning strips every marker from `***`, but a literal query must still find it.
        val note = "Some intro line\n***\nmore text"

        val snippets = searchSnippets(note, "***")

        assertEquals(listOf("***"), snippets)
    }

    @Test
    fun longLinesStartNearTheMatch() {
        val line = "There is a particular quiet before seven, when the kettle is the loudest thing in the house."
        assertEquals(listOf("…when the kettle is the loudest thing in the house."), searchSnippets(line, "loudest"))
    }
}

package com.bernaferrari.wordkeep.ui.components

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MarkdownPreviewRendererTest {
    private val colorScheme = lightColorScheme()

    @Test
    fun inlineStyles_multipleSpansOnOneLineKeepCorrectOffsets() {
        val rendered = renderCleanMarkdown("**a** and **b**", colorScheme)

        assertEquals("a and b", rendered.text)
        assertTrue(rendered.spanStyles.all { it.start >= 0 && it.start < it.end && it.end <= rendered.text.length })
        assertEquals(2, rendered.spanStyles.count { it.item.fontWeight == FontWeight.Bold })
        assertTrue(rendered.spanStyles.any { it.start == 0 && it.end == 1 })
        assertTrue(rendered.spanStyles.any { it.start == 6 && it.end == 7 })
    }

    @Test
    fun inlineStyles_mixedBoldStrikeItalicAndCodeAreAllInBounds() {
        val rendered = renderCleanMarkdown("**bold** ~~strike~~ *italic* `code`", colorScheme)

        assertEquals("bold strike italic code", rendered.text)
        assertTrue(rendered.spanStyles.all { it.start >= 0 && it.start < it.end && it.end <= rendered.text.length })
        assertTrue(rendered.spanStyles.any { it.item.fontWeight == FontWeight.Bold })
        assertTrue(rendered.spanStyles.any { it.item.textDecoration == TextDecoration.LineThrough })
        assertTrue(rendered.spanStyles.any { it.item.fontStyle == FontStyle.Italic })
        assertTrue(rendered.spanStyles.any { it.item.fontFamily == FontFamily.Monospace })
    }

    @Test
    fun inlineStyles_underscoresInsideInlineCodeAreNotParsed() {
        val rendered = renderCleanMarkdown("`foo_bar_baz`", colorScheme)

        assertEquals("foo_bar_baz", rendered.text)
        assertTrue(rendered.spanStyles.any { it.item.fontFamily == FontFamily.Monospace })
        assertTrue(rendered.spanStyles.none { it.item.fontStyle == FontStyle.Italic })
    }

    @Test
    fun inlineStyles_snakeCaseOutsideCodeIsNotItalicized() {
        val rendered = renderCleanMarkdown("snake_case_var", colorScheme)

        assertEquals("snake_case_var", rendered.text)
        assertTrue(rendered.spanStyles.none { it.item.fontStyle == FontStyle.Italic })
    }

    @Test
    fun fencedCodeBlock_isPreservedVerbatimAndNotParsedAsMarkdown() {
        val rendered = renderCleanMarkdown(
            "# Real\n```\n# comment\n**not bold**\n```\n## After",
            colorScheme,
        )

        assertEquals("Real\n```\n# comment\n**not bold**\n```\nAfter", rendered.text)
        assertTrue(rendered.spanStyles.all { it.start >= 0 && it.start < it.end && it.end <= rendered.text.length })
        assertTrue(rendered.spanStyles.any { it.item.fontFamily == FontFamily.Monospace })
    }

    @Test
    fun parseOutline_ignoresHeadingsInsideFencesAndKeepsExactOffsets() {
        val source = "# Top\n```\n# fake\n```\n## After"
        val items = parseOutline(source)

        assertEquals(listOf("Top", "After"), items.map { it.text })
        assertEquals(listOf(0, 21), items.map { it.charOffset })
    }
    @Test
    fun singleLineFenceDoesNotSwallowFollowingHeading() {
        val source = "```inline```\n# Heading"
        val rendered = renderCleanMarkdown(source, colorScheme)

        assertTrue(rendered.text.endsWith("\nHeading"))
        assertFalse(rendered.text.contains("# Heading"))
        assertEquals(listOf("Heading"), parseOutline(source).map { it.text })
    }

    @Test
    fun fenceWithInfoStringInsideOpenFenceDoesNotCloseIt() {
        val source = "```\n# first\n```kotlin\n# still code\n```\n# After"
        val rendered = renderCleanMarkdown(source, colorScheme)

        assertTrue(rendered.text.contains("# still code"))
        assertTrue(rendered.text.endsWith("\nAfter"))
        assertEquals(listOf("After"), parseOutline(source).map { it.text })
    }

}

package com.bernaferrari.wordkeep.ui.components

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MarkdownVisualTransformationTest {
    private val scheme = lightColorScheme()

    private fun render(text: String, focusMode: Boolean = false, currentLine: Int = 0): AnnotatedString =
        markdownToAnnotatedString(
            text = text,
            colorScheme = scheme,
            isFocusMode = focusMode,
            currentLineIndex = currentLine,
        )

    private fun AnnotatedString.monospaceCovering(index: Int): Boolean =
        spanStyles.any { it.item.fontFamily == FontFamily.Monospace && index in it.start until it.end }

    private fun AnnotatedString.italicSpans() =
        spanStyles.filter { it.item.fontStyle == FontStyle.Italic }

    @Test
    fun proseBetweenTwoFencedBlocksIsNotStyledAsCode() {
        val text = "```\ncode\n```\nplain prose\n```\nmore\n```"
        val result = render(text)
        val proseIndex = text.indexOf("plain") + 2

        assertFalse(result.monospaceCovering(proseIndex), "prose between fences must not be monospace")
    }

    @Test
    fun headingInsideFenceIsNotStyledAsHeading() {
        val text = "```\n# comment\n```"
        val result = render(text)
        val commentIndex = text.indexOf("# comment") + 2

        assertTrue(result.monospaceCovering(commentIndex), "fenced content must be monospace")
        assertFalse(
            result.spanStyles.any { span ->
                span.item.brush != null && commentIndex in span.start until span.end &&
                    span.item.fontFamily != FontFamily.Monospace
            },
            "fenced heading-like text must not get heading styling",
        )
    }

    @Test
    fun snakeCaseIsNotItalicized() {
        val result = render("foo_bar_baz")
        assertTrue(result.italicSpans().isEmpty(), "snake_case identifiers must not be italicized")
    }

    @Test
    fun underscoreItalicIsStillItalicized() {
        val result = render("_italic_")
        assertTrue(result.italicSpans().isNotEmpty(), "_italic_ should be italicized")
    }

    @Test
    fun inlineCodeContentIsNotItalicized() {
        val result = render("`foo_bar`")
        assertTrue(result.italicSpans().isEmpty(), "inline code must not be italicized")
    }

    @Test
    fun focusModeDimsNonCurrentLinesWithTranslucentBrush() {
        val text = "# Title\n\nfar away line"
        val result = render(text, focusMode = true, currentLine = 2)

        val dimmed = result.spanStyles.filter { span ->
            val brushAlpha = (span.item.brush as? SolidColor)?.value?.alpha
            (brushAlpha != null && brushAlpha < 1f) ||
                (span.item.brush == null && span.item.color.alpha < 1f)
        }
        assertTrue(dimmed.isNotEmpty(), "focus mode should dim lines with translucent styling")
        val headingIndex = text.indexOf("Title")
        assertTrue(
            dimmed.any { headingIndex in it.start until it.end },
            "heading line must be dimmed in focus mode",
        )
    }

    @Test
    fun singleLineInlineFenceDoesNotOpenFence() {
        val text = "```inline```\nplain"
        val result = render(text)
        val plainIndex = text.indexOf("plain") + 1

        assertFalse(result.monospaceCovering(plainIndex), "```inline``` must not open a fence")
    }

    @Test
    fun infoStringInsideOpenFenceDoesNotCloseIt() {
        val text = "```\n```kotlin\nstill inside\n```\nafter"
        val result = render(text)
        val insideIndex = text.indexOf("still inside") + 2

        assertTrue(result.monospaceCovering(insideIndex), "```kotlin inside an open fence must not close it")
    }
}

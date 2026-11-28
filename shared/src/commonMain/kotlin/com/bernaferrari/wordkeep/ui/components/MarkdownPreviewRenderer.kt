package com.bernaferrari.wordkeep.ui.components

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.sp

/**
 * Render markdown for Grid/List preview.
 * Uses the same rendering as view mode for consistency.
 */
fun renderGridMarkdown(
    text: String,
    colorScheme: ColorScheme,
    backgroundColor: Color = colorScheme.surface,
    accentColorOverride: Color? = null
): AnnotatedString {
    return renderMarkdown(
        text = text,
        colorScheme = colorScheme,
        isGridPreview = true,
        backgroundColor = backgroundColor,
        accentColorOverride = accentColorOverride
    )
}

/**
 * Render clean markdown for View Mode (editor preview).
 */
fun renderCleanMarkdown(
    text: String,
    colorScheme: ColorScheme,
    backgroundColor: Color = colorScheme.surface,
    accentColorOverride: Color? = null
): AnnotatedString {
    return renderMarkdown(
        text = text,
        colorScheme = colorScheme,
        isGridPreview = false,
        backgroundColor = backgroundColor,
        accentColorOverride = accentColorOverride
    )
}

/**
 * Unified markdown renderer that properly strips markers.
 */
private fun renderMarkdown(
    text: String,
    colorScheme: ColorScheme,
    isGridPreview: Boolean,
    backgroundColor: Color,
    accentColorOverride: Color? = null
): AnnotatedString {
    val builder = AnnotatedString.Builder()
    val lines = text.split("\n")
    val palette = resolveMarkdownColorPalette(
        colorScheme = colorScheme,
        backgroundColor = backgroundColor,
        accentColorOverride = accentColorOverride
    )

    var insideFence = false
    var fenceChar = '`'
    var fenceLength = 0

    lines.forEachIndexed { index, line ->
        if (index > 0) builder.append("\n")

        val marker = markdownFenceMarker(line)
        val openingMarker = if (!insideFence) marker?.takeIf { it.canOpen } else null
        val isFenceContent = insideFence || openingMarker != null

        if (isFenceContent) {
            if (line.isNotEmpty()) {
                val start = builder.length
                builder.append(line)
                builder.addStyle(
                    SpanStyle(
                        fontFamily = FontFamily.Monospace,
                        background = palette.codeBackground,
                        brush = SolidColor(palette.codeText),
                    ),
                    start,
                    builder.length,
                )
            }

            if (openingMarker != null) {
                insideFence = true
                fenceChar = openingMarker.char
                fenceLength = openingMarker.length
            } else if (
                insideFence && marker != null && marker.canClose &&
                marker.char == fenceChar && marker.length >= fenceLength
            ) {
                insideFence = false
            }
            return@forEachIndexed
        }

        var content = line
        var lineStyle: SpanStyle? = null

        // Headers - strip # and apply sizing
        val headerMatch = Regex("^(#{1,6})[ \\t]+(.+)$").find(content)
        if (headerMatch != null) {
            val level = headerMatch.groupValues[1].length
            content = headerMatch.groupValues[2]
            val fontSize = when (level) {
                1 -> if (isGridPreview) 14.sp else 24.sp
                2 -> if (isGridPreview) 13.sp else 22.sp
                3 -> if (isGridPreview) 12.sp else 20.sp
                else -> if (isGridPreview) 11.sp else 18.sp
            }
            lineStyle = SpanStyle(
                fontWeight = FontWeight.Bold,
                fontSize = fontSize,
                brush = SolidColor(palette.accent),
            )
        }

        // Blockquotes - strip >
        val quoteMatch = Regex("^>\\s*(.*)$").find(content)
        if (quoteMatch != null) {
            content = quoteMatch.groupValues[1]
            lineStyle = SpanStyle(
                fontStyle = FontStyle.Italic,
                brush = SolidColor(palette.subtle),
            )
        }

        // Checkboxes - must run before bullets, which would otherwise turn "- [ ]" into "• [ ]"
        val taskMatch = Regex("^(?:[-*+]\\s+)?\\[([ xX])\\]\\s+(.+)$").find(content)
        if (taskMatch != null) {
            val isChecked = taskMatch.groupValues[1].lowercase() == "x"
            val checkbox = if (isChecked) "☑ " else "☐ "
            content = checkbox + taskMatch.groupValues[2]
        }

        // Lists - replace markers with bullet
        val listMatch = if (taskMatch == null) Regex("^[-*+]\\s+(.+)$").find(content) else null
        if (listMatch != null) {
            content = "• " + listMatch.groupValues[1]
        }

        // Numbered lists
        val numberedMatch = Regex("^(\\d+)\\.\\s+(.+)$").find(content)
        if (numberedMatch != null) {
            content = numberedMatch.groupValues[1] + ". " + numberedMatch.groupValues[2]
        }


        // Skip empty lines
        if (content.isEmpty()) return@forEachIndexed

        // Process inline styles and build clean string
        val cleanResult = processInlineStyles(content, palette)

        val start = builder.length
        builder.append(cleanResult.text)

        // Apply line-level style first
        if (lineStyle != null) {
            builder.addStyle(lineStyle, start, builder.length)
        }

        // Apply inline styles with adjusted offsets
        cleanResult.styles.forEach { (style, range) ->
            builder.addStyle(style, start + range.first, start + range.last + 1)
        }
    }

    return builder.toAnnotatedString()
}

private data class InlineResult(
    val text: String,
    val styles: List<Pair<SpanStyle, IntRange>>
)

/**
 * Process inline markdown and return clean text with style ranges.
 * This properly removes markers instead of making them transparent.
 */
private fun processInlineStyles(text: String, palette: MarkdownColorPalette): InlineResult {
    val output = StringBuilder()
    val styles = mutableListOf<Pair<SpanStyle, IntRange>>()
    parseInlineSegment(text, 0, text.length, output, styles, palette)
    val result = output.toString()
    return InlineResult(
        text = result,
        styles = styles.filter { (_, range) ->
            range.first >= 0 && range.first <= range.last && range.last < result.length
        }
    )
}

private fun parseInlineSegment(
    text: String,
    start: Int,
    end: Int,
    output: StringBuilder,
    styles: MutableList<Pair<SpanStyle, IntRange>>,
    palette: MarkdownColorPalette,
) {
    var i = start
    while (i < end) {
        when {
            text[i] == '`' -> {
                val close = findClosingChar(text, '`', i + 1, end)
                if (close > i + 1) {
                    val outStart = output.length
                    output.append(text.substring(i + 1, close))
                    val outEnd = output.length
                    if (outEnd > outStart) {
                        styles.add(
                            SpanStyle(
                                fontFamily = FontFamily.Monospace,
                                background = palette.codeBackground,
                                brush = SolidColor(palette.codeText),
                            ) to (outStart until outEnd)
                        )
                    }
                    i = close + 1
                } else {
                    output.append(text[i])
                    i++
                }
            }

            text.startsWith("~~", i) -> {
                val close = findClosingString(text, "~~", i + 2, end)
                if (close > i + 2) {
                    val outStart = output.length
                    parseInlineSegment(text, i + 2, close, output, styles, palette)
                    val outEnd = output.length
                    if (outEnd > outStart) {
                        styles.add(SpanStyle(textDecoration = TextDecoration.LineThrough) to (outStart until outEnd))
                    }
                    i = close + 2
                } else {
                    output.append(text[i])
                    i++
                }
            }

            text.startsWith("**", i) || text.startsWith("__", i) -> {
                val delimiter = text.substring(i, i + 2)
                val close = findClosingString(text, delimiter, i + 2, end)
                if (close > i + 2) {
                    val outStart = output.length
                    parseInlineSegment(text, i + 2, close, output, styles, palette)
                    val outEnd = output.length
                    if (outEnd > outStart) {
                        styles.add(SpanStyle(fontWeight = FontWeight.Bold) to (outStart until outEnd))
                    }
                    i = close + 2
                } else {
                    output.append(text[i])
                    i++
                }
            }

            canOpenItalic(text, i, end) -> {
                val delimiter = text[i]
                val close = findItalicClose(text, i + 1, end, delimiter)
                if (close > i + 1) {
                    val outStart = output.length
                    parseInlineSegment(text, i + 1, close, output, styles, palette)
                    val outEnd = output.length
                    if (outEnd > outStart) {
                        styles.add(SpanStyle(fontStyle = FontStyle.Italic) to (outStart until outEnd))
                    }
                    i = close + 1
                } else {
                    output.append(text[i])
                    i++
                }
            }

            else -> {
                output.append(text[i])
                i++
            }
        }
    }
}

private fun findClosingChar(text: String, delimiter: Char, from: Int, end: Int): Int {
    var index = from
    while (index < end) {
        if (text[index] == delimiter) return index
        index++
    }
    return -1
}

private fun findClosingString(text: String, delimiter: String, from: Int, end: Int): Int {
    val index = text.indexOf(delimiter, from)
    return if (index != -1 && index + delimiter.length <= end) index else -1
}

private fun canOpenItalic(text: String, index: Int, end: Int): Boolean {
    if (index >= end) return false
    return when (text[index]) {
        '*' -> index + 1 < end && text[index + 1] != '*'
        '_' -> {
            val previousIsWord = index > 0 && text[index - 1].isLetterOrDigit()
            index + 1 < end && text[index + 1] != '_' && !previousIsWord
        }
        else -> false
    }
}

private fun findItalicClose(text: String, from: Int, end: Int, delimiter: Char): Int {
    var index = from
    while (index < end) {
        if (text[index] == delimiter) {
            val touchesDoubleDelimiter =
                (index > 0 && text[index - 1] == delimiter) ||
                    (index + 1 < end && text[index + 1] == delimiter)
            if (!touchesDoubleDelimiter) {
                val content = text.substring(from, index)
                val hasValidContent = content.isNotEmpty() &&
                    !content.first().isWhitespace() &&
                    !content.last().isWhitespace()
                val validUnderscoreBoundary = delimiter != '_' ||
                    index + 1 >= end ||
                    !text[index + 1].isLetterOrDigit()
                if (hasValidContent && validUnderscoreBoundary) return index
            }
        }
        index++
    }
    return -1
}

internal data class FenceMarker(
    val char: Char,
    val length: Int,
    val canOpen: Boolean,
    val canClose: Boolean,
)

internal fun markdownFenceMarker(line: String): FenceMarker? {
    val trimmed = line.trimStart()
    val fenceChar = trimmed.firstOrNull() ?: return null
    if (fenceChar != '`' && fenceChar != '~') return null
    val length = trimmed.takeWhile { it == fenceChar }.length
    if (length < 3) return null
    val rest = trimmed.substring(length)
    return FenceMarker(
        char = fenceChar,
        length = length,
        canOpen = fenceChar == '~' || '`' !in rest,
        canClose = rest.isBlank(),
    )
}

/**
 * Drops a leading `# Heading` that just repeats the file name (e.g. `quicknote.md` starting
 * with `# Quick Note`), since cards and rows already show the name as their title.
 */
fun stripRedundantTitle(preview: String, fileBaseName: String): String {
    val lines = preview.lines()
    val first = lines.indexOfFirst { it.isNotBlank() }
    if (first < 0) return preview
    val heading = Regex("^#[ \\t]+(.+)$").find(lines[first].trim())?.groupValues?.get(1) ?: return preview
    fun normalize(value: String) = value.lowercase().filter { it.isLetterOrDigit() }
    if (normalize(heading) != normalize(fileBaseName)) return preview
    return lines.drop(first + 1).dropWhile { it.isBlank() }.joinToString("\n")
}

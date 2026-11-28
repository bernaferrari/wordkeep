package com.bernaferrari.wordkeep.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.ParagraphStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.sp

class MarkdownVisualTransformation(
    private val colorScheme: androidx.compose.material3.ColorScheme,
    private val backgroundColor: Color = colorScheme.surface,
    private val editorFontSize: Int = 16,
    private val editorLineHeightMultiplier: Float = 1.45f,
    private val accentColorOverride: Color? = null,
    private val isFocusMode: Boolean = false,
    private val currentLineIndex: Int = 0,
) : VisualTransformation {

    override fun filter(text: AnnotatedString): TransformedText {
        return TransformedText(
            markdownToAnnotatedString(
                text = text.text,
                colorScheme = colorScheme,
                backgroundColor = backgroundColor,
                editorFontSize = editorFontSize,
                editorLineHeightMultiplier = editorLineHeightMultiplier,
                accentColorOverride = accentColorOverride,
                isFocusMode = isFocusMode,
                currentLineIndex = currentLineIndex,
            ),
            OffsetMapping.Identity
        )
    }
}

fun markdownToAnnotatedString(
    text: String,
    colorScheme: androidx.compose.material3.ColorScheme,
    backgroundColor: Color = colorScheme.surface,
    editorFontSize: Int = 16,
    editorLineHeightMultiplier: Float = 1.45f,
    accentColorOverride: Color? = null,
    isFocusMode: Boolean = false,
    currentLineIndex: Int = 0,
): AnnotatedString {
    val builder = AnnotatedString.Builder(text)
    val palette = resolveMarkdownColorPalette(
        colorScheme = colorScheme,
        backgroundColor = backgroundColor,
        accentColorOverride = accentColorOverride
    )

    val boldRegex = Regex("(\\*\\*|__)(.+?)\\1")
    val italicRegex = Regex(
        "(?<!\\*)(\\*)(?![\\*\\s])(.+?)(?<![\\*\\s])(\\*)(?!\\*)" +
            "|(?<![A-Za-z0-9_])(_)(?![_\\s])(.+?)(?<![_\\s])(_)(?![A-Za-z0-9_])"
    )
    val headerRegex = Regex("^(#{1,6})[ \\t]+(.+)$")
    val linkRegex = Regex("\\[([^\\[\\]]+)\\]\\(([^\\)]+)\\)")
    val codeRegex = Regex("(?<!`)`(?!`)([^`\\n]+?)(?<!`)`(?!`)")
    val quoteRegex = Regex("^>\\s+(.+)$")
    val strikeRegex = Regex("~~(.+?)~~")

    var insideFence = false
    var fenceChar = '`'
    var fenceLength = 0
    var lineStart = 0

    val lines = text.split('\n')
    lines.forEach { line ->
        val lineEnd = lineStart + line.length
        val marker = markdownFenceMarker(line)
        val openingMarker = if (!insideFence) marker?.takeIf { it.canOpen } else null
        val isFenceLine = insideFence || openingMarker != null

        if (isFenceLine) {
            if (lineEnd > lineStart) {
                builder.addStyle(
                    style = SpanStyle(
                        fontFamily = FontFamily.Monospace,
                        background = palette.codeBackground,
                    ),
                    start = lineStart,
                    end = lineEnd,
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
        } else if (line.isNotEmpty()) {
            // Inline code spans on this line — bold/italic/strike must not apply inside them.
            val codeSpans = codeRegex.findAll(line).map { it.range }.toList()

            fun overlapsCode(range: IntRange): Boolean =
                codeSpans.any { span -> range.first <= span.last && span.first <= range.last }

            headerRegex.find(line)?.let { match ->
                val headingLevel = match.groupValues[1].length
                val headingScale = when (headingLevel) {
                    1 -> 1.75f
                    2 -> 1.55f
                    3 -> 1.35f
                    4 -> 1.2f
                    5 -> 1.1f
                    6 -> 1.05f
                    else -> 1f
                }
                val headingFontSize = kotlin.math.max(1, editorFontSize).sp * headingScale
                val start = lineStart + match.range.first
                val end = lineStart + match.range.last + 1
                builder.addStyle(
                    style = SpanStyle(
                        fontWeight = FontWeight.Bold,
                        fontSize = headingFontSize,
                        brush = SolidColor(palette.accent),
                    ),
                    start = start,
                    end = end,
                )
                builder.addStyle(
                    style = ParagraphStyle(
                        lineHeight = headingFontSize * editorLineHeightMultiplier
                    ),
                    start = start,
                    end = end,
                )
            }

            quoteRegex.find(line)?.let { match ->
                builder.addStyle(
                    style = SpanStyle(fontStyle = FontStyle.Italic),
                    start = lineStart + match.range.first,
                    end = lineStart + match.range.last + 1,
                )
            }

            linkRegex.findAll(line).forEach { match ->
                builder.addStyle(
                    style = SpanStyle(textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline),
                    start = lineStart + match.range.first,
                    end = lineStart + match.range.last + 1,
                )
            }

            boldRegex.findAll(line).forEach { match ->
                if (!overlapsCode(match.range)) {
                    builder.addStyle(
                        style = SpanStyle(fontWeight = FontWeight.Bold),
                        start = lineStart + match.range.first,
                        end = lineStart + match.range.last + 1,
                    )
                }
            }

            italicRegex.findAll(line).forEach { match ->
                if (!overlapsCode(match.range)) {
                    builder.addStyle(
                        style = SpanStyle(fontStyle = FontStyle.Italic),
                        start = lineStart + match.range.first,
                        end = lineStart + match.range.last + 1,
                    )
                }
            }

            strikeRegex.findAll(line).forEach { match ->
                if (!overlapsCode(match.range)) {
                    builder.addStyle(
                        style = SpanStyle(textDecoration = androidx.compose.ui.text.style.TextDecoration.LineThrough),
                        start = lineStart + match.range.first,
                        end = lineStart + match.range.last + 1,
                    )
                }
            }

            codeSpans.forEach { span ->
                builder.addStyle(
                    style = SpanStyle(
                        fontFamily = FontFamily.Monospace,
                        background = palette.codeBackground,
                    ),
                    start = lineStart + span.first,
                    end = lineStart + span.last + 1,
                )
            }
        }

        lineStart = lineEnd + 1
    }

    if (isFocusMode) {
        applyFocusModeLineDimming(
            builder = builder,
            text = text,
            baseColor = palette.body,
            currentLineIndex = currentLineIndex,
        )
    }

    return builder.toAnnotatedString()
}

private fun applyFocusModeLineDimming(
    builder: AnnotatedString.Builder,
    text: String,
    baseColor: Color,
    currentLineIndex: Int,
) {
    if (text.isEmpty()) return

    var lineStart = 0
    var lineIndex = 0
    text.forEachIndexed { index, char ->
        if (char == '\n') {
            applyLineDimming(builder, lineStart, index + 1, lineIndex, currentLineIndex, baseColor)
            lineStart = index + 1
            lineIndex++
        }
    }
    if (lineStart < text.length) {
        applyLineDimming(builder, lineStart, text.length, lineIndex, currentLineIndex, baseColor)
    }
}

private fun applyLineDimming(
    builder: AnnotatedString.Builder,
    start: Int,
    end: Int,
    lineIndex: Int,
    currentLineIndex: Int,
    baseColor: Color,
) {
    val alpha = calculateParagraphAlpha(lineIndex, currentLineIndex, isFocusMode = true)
    if (alpha < 1f) {
        builder.addStyle(
            style = SpanStyle(brush = SolidColor(baseColor.copy(alpha = alpha))),
            start = start,
            end = end,
        )
    }
}

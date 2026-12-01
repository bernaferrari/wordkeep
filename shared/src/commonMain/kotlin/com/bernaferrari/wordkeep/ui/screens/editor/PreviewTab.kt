package com.bernaferrari.wordkeep.ui.screens.editor

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import com.bernaferrari.wordkeep.ui.components.SharedElementContainer
import com.bernaferrari.wordkeep.ui.components.SharedTransitionKeys
import com.bernaferrari.wordkeep.ui.components.markdownFenceMarker
import com.bernaferrari.wordkeep.ui.components.renderCleanMarkdown
import com.bernaferrari.wordkeep.ui.components.resolveMarkdownColorPalette
import com.bernaferrari.wordkeep.ui.theme.MarkorTheme
import com.bernaferrari.wordkeep.util.resolveImageUrl
import markor.shared.generated.resources.Res
import markor.shared.generated.resources.nothing_to_preview
import markor.shared.generated.resources.task
import okio.Path.Companion.toPath
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun PreviewTab(
    filePath: String,
    title: String,
    content: String,
    backgroundColor: Color,
    noteAccentColor: Color?,
    scrollState: ScrollState,
    enableSharedElements: Boolean = true,
    canToggleTasks: Boolean,
    onToggleTask: (PreviewBlock.Task) -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    val markdownPalette = remember(colorScheme, backgroundColor, noteAccentColor) {
        resolveMarkdownColorPalette(
            colorScheme = colorScheme,
            backgroundColor = backgroundColor,
            accentColorOverride = noteAccentColor
        )
    }
    val previewBlocks = remember(content, filePath) {
        buildPreviewBlocks(content, filePath)
    }
    val plainBlocks = if (previewBlocks.isEmpty()) {
        listOf(PreviewBlock.Text(stringResource(Res.string.nothing_to_preview)))
    } else {
        previewBlocks
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(horizontal = MarkorTheme.spacing.large, vertical = MarkorTheme.spacing.medium)
    ) {
        if (title.isNotBlank()) {
            SharedElementContainer(
                key = SharedTransitionKeys.fileTitle(filePath),
                isSource = false,
                enabled = enableSharedElements,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                    color = markdownPalette.body
                )
            }
            Spacer(modifier = Modifier.height(16.dp))
        }

        plainBlocks.forEach { block ->
            if (block is PreviewBlock.Task) {
                val taskDescription = if (block.label.isEmpty()) stringResource(Res.string.task) else null
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .toggleable(
                            value = block.checked,
                            enabled = canToggleTasks,
                            role = Role.Checkbox,
                            onValueChange = { onToggleTask(block) },
                        )
                        .then(
                            if (taskDescription != null) Modifier.semantics { contentDescription = taskDescription }
                            else Modifier,
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = block.checked,
                        onCheckedChange = null,
                        enabled = canToggleTasks,
                        colors = CheckboxDefaults.colors(checkedColor = markdownPalette.accent),
                    )
                    Column(Modifier.weight(1f).padding(start = 10.dp)) {
                        block.label.forEach { labelBlock ->
                            PreviewContentBlock(
                                labelBlock, backgroundColor, noteAccentColor,
                                markdownPalette.body, markdownPalette.accent,
                            )
                        }
                    }
                }
            } else {
                PreviewContentBlock(
                    block, backgroundColor, noteAccentColor,
                    if (content.isEmpty()) markdownPalette.subtle else markdownPalette.body,
                    markdownPalette.accent,
                )
            }
        }
    }
}

@Composable
private fun PreviewContentBlock(
    block: PreviewBlock,
    backgroundColor: Color,
    noteAccentColor: Color?,
    textColor: Color,
    accentColor: Color,
) {
    when (block) {
        is PreviewBlock.Text -> {
            val colorScheme = MaterialTheme.colorScheme
            val styledText = remember(block.content, colorScheme, backgroundColor, noteAccentColor) {
                renderCleanMarkdown(block.content, colorScheme, backgroundColor, noteAccentColor)
            }
            Text(
                text = styledText,
                style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 32.sp, color = textColor),
            )
        }
        is PreviewBlock.Image -> {
            val context = LocalPlatformContext.current
            AsyncImage(
                model = ImageRequest.Builder(context).data(block.source).build(),
                contentDescription = block.altText,
                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 120.dp, max = 320.dp)
                    .clip(MaterialTheme.shapes.large),
            )
            Spacer(modifier = Modifier.height(10.dp))
        }
        is PreviewBlock.HorizontalRule -> HorizontalDivider(
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            color = accentColor.copy(alpha = 0.42f),
        )
        is PreviewBlock.Task -> error("A task is a top-level preview block")
    }
}

internal sealed interface PreviewBlock {
    data class Text(val content: String) : PreviewBlock
    data class Image(val source: String, val altText: String?) : PreviewBlock
    data object HorizontalRule : PreviewBlock
    data class Task(val markerOffset: Int, val checked: Boolean, val label: List<PreviewBlock>) : PreviewBlock {
        fun toggleIn(text: String): String =
            text.replaceRange(markerOffset, markerOffset + 1, if (checked) " " else "x")
    }
}

internal val markdownImageRegex = Regex("!\\[([^\\]]*)\\]\\(([^)]+)\\)")
internal val markdownHorizontalRuleRegex =
    Regex("^[ \\t]{0,3}(?:(?:\\*[ \\t]*){3,}|(?:-[ \\t]*){3,}|(?:_[ \\t]*){3,})$")

private val markdownTaskRegex = Regex("""^(?:[ \t]*[-*+][ \t]+)?\[([ xX])\](?:[ \t]+(.*))?$""")

internal fun buildPreviewBlocks(content: String, filePath: String): List<PreviewBlock> {
    if (content.isEmpty()) return emptyList()

    val blocks = mutableListOf<PreviewBlock>()
    val textLines = mutableListOf<String>()
    var insideFence = false
    var fenceChar = '`'
    var fenceLength = 0

    fun flushText() {
        if (textLines.isNotEmpty()) {
            blocks.add(PreviewBlock.Text(textLines.joinToString("\n")))
            textLines.clear()
        }
    }

    var nextLineOffset = 0
    content.lineSequence().forEach { line ->
        val lineOffset = nextLineOffset
        val lineEnd = lineOffset + line.length
        nextLineOffset = lineEnd + if (content.getOrNull(lineEnd) == '\r' &&
            content.getOrNull(lineEnd + 1) == '\n'
        ) 2 else 1

        val marker = markdownFenceMarker(line)
        val wasInsideFence = insideFence
        val openingMarker = if (!insideFence) marker?.takeIf { it.canOpen } else null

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

        if (wasInsideFence || openingMarker != null) {
            textLines.add(line)
            return@forEach
        }

        val task = markdownTaskRegex.matchEntire(line)
        if (task != null) {
            flushText()
            val markerGroup = task.groups[1]!!
            val label = task.groupValues[2]
            blocks.add(
                PreviewBlock.Task(
                    markerOffset = lineOffset + markerGroup.range.first,
                    checked = markerGroup.value != " ",
                    label = buildList { appendImageLine(label, markdownImageRegex.findAll(label).toList(), filePath) },
                ),
            )
            return@forEach
        }

        if (markdownHorizontalRuleRegex.matches(line)) {
            flushText()
            blocks.add(PreviewBlock.HorizontalRule)
            return@forEach
        }

        val matches = markdownImageRegex.findAll(line).toList()
        if (matches.isEmpty()) {
            textLines.add(line)
            return@forEach
        }

        flushText()
        blocks.appendImageLine(line, matches, filePath)
    }
    flushText()
    return blocks
}

private fun MutableList<PreviewBlock>.appendImageLine(
    line: String,
    matches: List<MatchResult>,
    filePath: String,
) {
    var cursor = 0
    matches.forEach { match ->
        val before = line.substring(cursor, match.range.first)
        if (before.isNotEmpty()) add(PreviewBlock.Text(before))

        val altText = match.groupValues[1].ifBlank { null }
        val resolvedPath = resolvePreviewImageSource(match.groupValues[2], filePath)
        if (resolvedPath != null) add(PreviewBlock.Image(source = resolvedPath, altText = altText))
        cursor = match.range.last + 1
    }

    val after = line.substring(cursor)
    if (after.isNotEmpty()) add(PreviewBlock.Text(after))
}

internal fun resolvePreviewImageSource(imagePath: String, filePath: String): String? {
    val source =
        imagePath.trim().removeSurrounding("<", ">").takeIf { it.isNotEmpty() } ?: return null
    if (
        source.startsWith("http://") ||
        source.startsWith("https://") ||
        source.startsWith("file://") ||
        source.startsWith("content://") ||
        source.startsWith("/")
    ) {
        return source
    }

    return runCatching {
        resolveImageUrl(source, filePath.toPath())
    }.getOrNull() ?: source
}

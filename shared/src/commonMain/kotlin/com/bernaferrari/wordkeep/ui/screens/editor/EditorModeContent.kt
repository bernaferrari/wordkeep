package com.bernaferrari.wordkeep.ui.screens.editor

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first
import com.bernaferrari.wordkeep.ui.components.SharedElementContainer
import com.bernaferrari.wordkeep.ui.components.SharedTransitionKeys
import com.bernaferrari.wordkeep.ui.theme.MarkorTheme
import kotlin.math.roundToInt

@Composable
internal fun EditorModeContent(
    isPreviewMode: Boolean,
    activeFilePath: String,
    titleInput: String,
    content: TextFieldValue,
    showLineNumbers: Boolean,
    editorFontSize: Int,
    wordWrap: Boolean,
    autoFormat: Boolean,
    editable: Boolean,
    surfaceColor: Color,
    noteAccentColor: Color?,
    isFocusMode: Boolean,
    canToggleTasks: Boolean,
    /**
     * When false (Keep overlay), skip nested shared-element wrappers so the overlay
     * surface is the only sharedBounds target for the card key.
     */
    enableSharedElements: Boolean = true,
    autoFocusOnStart: Boolean,
    onAutoFocusConsumed: () -> Unit,
    onTitleChange: (String) -> Unit,
    onTitleCommit: () -> Unit,
    onContentChange: (TextFieldValue) -> Unit,
    onToggleTask: (PreviewBlock.Task) -> Unit,
) {
    val editorScroll = rememberScrollState()
    val previewScroll = rememberScrollState()
    val reduceMotion = rememberCoroutineScope().coroutineContext[MotionDurationScale]?.scaleFactor == 0f
    val transition = updateTransition(isPreviewMode, label = "Note preview")
    val previewAmount by transition.animateFloat(
        transitionSpec = { if (reduceMotion) snap() else tween(260, easing = FastOutSlowInEasing) },
        label = "Crossfade",
    ) { preview -> if (preview) 1f else 0f }
    val isChangingMode = !reduceMotion && (transition.isRunning || transition.currentState != transition.targetState)

    LaunchedEffect(isPreviewMode) {
        val previous = if (isPreviewMode) editorScroll else previewScroll
        val current = if (isPreviewMode) previewScroll else editorScroll
        if (previous.maxValue == Int.MAX_VALUE) return@LaunchedEffect

        // Source and rendered Markdown wrap differently. Match their relative
        // reading position after the incoming view has measured.
        val position = previous.value.toDouble() / previous.maxValue.coerceAtLeast(1)
        withFrameNanos { }
        val range = snapshotFlow { current.maxValue }.first { it != Int.MAX_VALUE }
        current.scrollTo((range * position).roundToInt())
    }

    val modes = if (isChangingMode) listOf(!isPreviewMode, isPreviewMode) else listOf(isPreviewMode)
    SharedElementContainer(
        key = SharedTransitionKeys.fileCard(activeFilePath),
        isSource = false,
        useSharedBounds = true,
        enabled = enableSharedElements,
    ) {
        Box(
            Modifier.fillMaxSize()
                .padding(
                    start = MarkorTheme.spacing.large,
                    end = MarkorTheme.spacing.large,
                    bottom = MarkorTheme.spacing.large,
                )
                .background(surfaceColor, MaterialTheme.shapes.large),
        ) {
            for (preview in modes) {
                key(preview) {
                    val incoming = preview == isPreviewMode
                    val layer = when {
                        !isChangingMode -> Modifier
                        incoming -> Modifier.softDiagonalFade {
                            val progress = if (preview) previewAmount else 1f - previewAmount
                            ((progress - 0.38f) / 0.62f).coerceIn(0f, 1f)
                        }
                        else -> Modifier
                            .clearAndSetSemantics { }
                            .graphicsLayer {
                                val remaining = if (preview) previewAmount else 1f - previewAmount
                                // Swap the text near the midpoint, where both layers
                                // are faint enough to avoid a double image.
                                alpha = ((remaining - 0.52f) / 0.48f).coerceIn(0f, 1f)
                            }
                    }
                    Box(Modifier.fillMaxSize().then(layer)) {
                        if (preview) {
                            PreviewTab(
                                filePath = activeFilePath,
                                title = titleInput,
                                content = content.text,
                                backgroundColor = surfaceColor,
                                noteAccentColor = noteAccentColor,
                                scrollState = previewScroll,
                                enableSharedElements = enableSharedElements && incoming,
                                canToggleTasks = canToggleTasks && incoming,
                                onToggleTask = onToggleTask,
                            )
                        } else {
                            EditorTab(
                                filePath = activeFilePath,
                                title = titleInput,
                                content = content,
                                showLineNumbers = showLineNumbers,
                                editorFontSize = editorFontSize,
                                wordWrap = wordWrap,
                                autoFormat = autoFormat,
                                editable = editable && incoming,
                                surfaceColor = surfaceColor,
                                noteAccentColor = noteAccentColor,
                                scrollState = editorScroll,
                                isFocusMode = isFocusMode,
                                enableSharedElements = enableSharedElements && incoming,
                                autoFocusOnStart = autoFocusOnStart && incoming,
                                onAutoFocusConsumed = onAutoFocusConsumed,
                                onTitleChange = onTitleChange,
                                onTitleCommit = onTitleCommit,
                                onContentChange = onContentChange,
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun Modifier.softDiagonalFade(progress: () -> Float): Modifier =
    graphicsLayer {
        compositingStrategy = CompositingStrategy.Offscreen
        val remaining = 1f - progress()
        translationX = 2.dp.toPx() * remaining
        translationY = 3.dp.toPx() * remaining
    }.drawWithContent {
            drawContent()
            val amount = progress().coerceIn(0f, 1f)
            if (amount >= 1f || size.width <= 0f || size.height <= 0f) return@drawWithContent
            // Keep most of the change a crossfade. The broad diagonal gradient
            // biases the leading corner without reading as a moving edge.
            val base = amount * amount
            val variation = amount * (1f - amount) * 0.55f
            drawRect(
                brush = Brush.linearGradient(
                    0f to Color.White.copy(alpha = (amount + variation).coerceAtMost(1f)),
                    0.55f to Color.White.copy(alpha = (amount - variation * 0.1f).coerceAtLeast(base)),
                    1f to Color.White.copy(alpha = (amount - variation).coerceAtLeast(base)),
                    start = Offset.Zero,
                    end = Offset(size.width, size.height),
                ),
                blendMode = BlendMode.DstIn,
            )
        }

package com.bernaferrari.wordkeep.ui.components

import com.bernaferrari.wordkeep.ui.icons.MaterialSymbols

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.bernaferrari.wordkeep.domain.service.ShareService
import com.bernaferrari.wordkeep.ui.components.UserMessageManager
import kotlinx.coroutines.launch
import markor.shared.generated.resources.Res
import markor.shared.generated.resources.export
import markor.shared.generated.resources.cancel
import markor.shared.generated.resources.copy_to_clipboard
import markor.shared.generated.resources.copy_to_clipboard_description
import markor.shared.generated.resources.share_as_markdown
import markor.shared.generated.resources.share_as_markdown_description
import markor.shared.generated.resources.share_as_text
import markor.shared.generated.resources.share_as_text_description
import markor.shared.generated.resources.share_text_label
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject


data class ExportOption(
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val onClick: () -> Unit
)

@Composable
fun ExportDialog(
    filePath: String,
    fileName: String,
    markdownContent: String,
    onDismiss: () -> Unit,
    onShareHtml: () -> Unit = {},
    onPrint: () -> Unit = {},
    onShareMarkdown: () -> Unit = {},
    shareService: ShareService = koinInject(),
    userMessageManager: UserMessageManager = koinInject()
) {
    var isExporting by remember { mutableStateOf(false) }
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    val currentOnShareMarkdown by rememberUpdatedState(onShareMarkdown)
    val scope = rememberCoroutineScope()
    val clipboardManager = LocalClipboardManager.current
    val shareMarkdownTitle = stringResource(Res.string.share_as_markdown)
    val shareMarkdownDescription = stringResource(Res.string.share_as_markdown_description)
    val shareTextTitle = stringResource(Res.string.share_as_text)
    val shareTextDescription = stringResource(Res.string.share_as_text_description)
    val shareTextLabel = stringResource(Res.string.share_text_label)
    val copyTitle = stringResource(Res.string.copy_to_clipboard)
    val copyDescription = stringResource(Res.string.copy_to_clipboard_description)

    val exportOptions = remember(
        fileName,
        markdownContent,
        clipboardManager,
        shareService,
        userMessageManager,
        shareMarkdownTitle,
        shareMarkdownDescription,
        shareTextTitle,
        shareTextDescription,
        shareTextLabel,
        copyTitle,
        copyDescription,
    ) {
        listOf(
            ExportOption(
                title = shareMarkdownTitle,
                subtitle = shareMarkdownDescription,
                icon = MaterialSymbols.Filled.Description,
                onClick = {
                    if (isExporting) return@ExportOption
                    // Set synchronously before launching: a true double-click must not
                    // enqueue a second export before the first coroutine even starts.
                    isExporting = true
                    scope.launch {
                        try {
                            shareService.shareFile(
                                fileName = fileName,
                                content = markdownContent.encodeToByteArray(),
                                title = shareMarkdownTitle,
                                mimeType = "text/markdown"
                            )
                            currentOnShareMarkdown()
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            userMessageManager.error("Export failed: ${e.message}")
                        } finally {
                            isExporting = false
                        }
                    }
                }
            ),
            ExportOption(
                title = shareTextTitle,
                subtitle = shareTextDescription,
                icon = MaterialSymbols.AutoMirrored.Filled.TextSnippet,
                onClick = {
                    if (isExporting) return@ExportOption
                    // Set synchronously before launching: a true double-click must not
                    // enqueue a second export before the first coroutine even starts.
                    isExporting = true
                    scope.launch {
                        try {
                            shareService.shareText(markdownContent, shareTextLabel)
                            currentOnDismiss()
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            userMessageManager.error("Export failed: ${e.message}")
                        } finally {
                            isExporting = false
                        }
                    }
                }
            ),
            ExportOption(
                title = copyTitle,
                subtitle = copyDescription,
                icon = MaterialSymbols.Filled.ContentCopy,
                onClick = {
                    if (isExporting) return@ExportOption
                    // Set synchronously before launching: a true double-click must not
                    // enqueue a second export before the first coroutine even starts.
                    isExporting = true
                    scope.launch {
                        try {
                            clipboardManager.setText(AnnotatedString(markdownContent))
                            userMessageManager.success(copyTitle)
                            currentOnDismiss()
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            userMessageManager.error("Export failed: ${e.message}")
                        } finally {
                            isExporting = false
                        }
                    }
                }
            )
        )
    }

    Dialog(onDismissRequest = onDismiss) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.extraLarge,
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
            ),
            elevation = CardDefaults.cardElevation(6.dp)
        ) {
            Column(
                modifier = Modifier.padding(24.dp)
            ) {
                // Header
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = MaterialSymbols.Filled.FileDownload,
                        contentDescription = stringResource(Res.string.export),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = stringResource(Res.string.export),
                        style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold)
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                Text(
                    text = fileName,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(modifier = Modifier.height(20.dp))

                // Export options
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(exportOptions) { option ->
                        ExportOptionItem(
                            option = option,
                            isExporting = isExporting
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                // Cancel button
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(Res.string.cancel))
                }
            }
        }
    }
}

@Composable
private fun ExportOptionItem(
    option: ExportOption,
    isExporting: Boolean
) {
    Card(
        onClick = { if (!isExporting) option.onClick() },
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = option.icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(24.dp)
            )
            Spacer(modifier = Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = option.title,
                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium)
                )
                Text(
                    text = option.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (isExporting) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.dp
                )
            }
        }
    }
}

/**
 * Generate a simple HTML document from markdown content.
 * Multiplatform-compatible version.
 */
fun generateSimpleHtml(title: String, markdown: String): String {
    val safeTitle = escapeHtml(title)
    val processedHtml = escapeHtml(markdown)
        .replace(Regex("\\*\\*(.+?)\\*\\*")) { "<b>${it.groupValues[1]}</b>" }
        .replace(Regex("\\*(.+?)\\*")) { "<i>${it.groupValues[1]}</i>" }
        .replace(Regex("```\\n([\\s\\S]+?)```")) { "<pre>${it.groupValues[1]}</pre>" }
        .replace(Regex("`(.+?)`")) { "<code>${it.groupValues[1]}</code>" }
        .replace(
            Regex(
                "^(#{1})\\s+(.+)$",
                RegexOption.MULTILINE
            )
        ) { "<h1>${it.groupValues[2]}</h1>" }
        .replace(
            Regex(
                "^(#{2})\\s+(.+)$",
                RegexOption.MULTILINE
            )
        ) { "<h2>${it.groupValues[2]}</h2>" }
        .replace(
            Regex(
                "^(#{3})\\s+(.+)$",
                RegexOption.MULTILINE
            )
        ) { "<h3>${it.groupValues[2]}</h3>" }
        .replace(
            Regex(
                "^&gt;\\s+(.+)$",
                RegexOption.MULTILINE
            )
        ) { "<blockquote>${it.groupValues[1]}</blockquote>" }
        .replace(Regex("\\[([^\\]]+)\\]\\(([^\\)]+)\\)")) { match ->
            val label = match.groupValues[1]
            val url = match.groupValues[2].trim()
            val hasScheme = ':' in url.substringBefore('/').substringBefore('?').substringBefore('#')
            val scheme = if (hasScheme) url.substringBefore(':').lowercase() else ""
            val isSafeUrl = !hasScheme || scheme in setOf("http", "https", "mailto")
            if (!isSafeUrl) label else "<a href=\"$url\">$label</a>"
        }
        .replace("\n", "<br/>")

    return """
<!DOCTYPE html>
<html>
<head>
    <meta charset="UTF-8">
    <title>$safeTitle</title>
    <style>
        body { font-family: sans-serif; line-height: 1.6; padding: 20px; max-width: 800px; margin: 0 auto; }
        h1 { color: #333; border-bottom: 1px solid #ddd; }
        h2 { color: #444; }
        h3 { color: #555; }
        code { background: #f4f4f4; padding: 2px 6px; border-radius: 3px; }
        pre { background: #f4f4f4; padding: 15px; overflow-x: auto; }
        blockquote { border-left: 3px solid #667eea; margin: 0; padding-left: 15px; color: #666; }
    </style>
</head>
<body>
    <h1>$safeTitle</h1>
    $processedHtml
</body>
</html>
"""
}

private fun escapeHtml(value: String): String = buildString(value.length) {
    value.forEach { char ->
        when (char) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\'' -> append("&#39;")
            else -> append(char)
        }
    }
}

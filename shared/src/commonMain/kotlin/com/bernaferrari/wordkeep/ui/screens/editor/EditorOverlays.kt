package com.bernaferrari.wordkeep.ui.screens.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.bernaferrari.wordkeep.domain.model.Document
import com.bernaferrari.wordkeep.domain.service.ShareService
import com.bernaferrari.wordkeep.ui.components.AdvancedSearchReplaceDialog
import com.bernaferrari.wordkeep.ui.components.ColorSelectionSheet
import com.bernaferrari.wordkeep.ui.components.ExportDialog
import com.bernaferrari.wordkeep.ui.components.OutlineItem
import com.bernaferrari.wordkeep.ui.components.OutlinePanel
import com.bernaferrari.wordkeep.ui.components.SlashCommandMenu
import com.bernaferrari.wordkeep.ui.components.applySlashCommand
import com.bernaferrari.wordkeep.ui.viewmodel.EditorConflictState
import markor.shared.generated.resources.Res
import markor.shared.generated.resources.characters_no_spaces_with_arg
import markor.shared.generated.resources.characters_with_arg
import markor.shared.generated.resources.close
import markor.shared.generated.resources.conflict_detected_message
import markor.shared.generated.resources.conflict_detected_message_with_copy
import markor.shared.generated.resources.conflict_detected_title
import markor.shared.generated.resources.conflict_keep_both
import markor.shared.generated.resources.conflict_load_external
import markor.shared.generated.resources.conflict_overwrite
import markor.shared.generated.resources.document_info
import markor.shared.generated.resources.headings_with_arg
import markor.shared.generated.resources.lines_with_arg
import markor.shared.generated.resources.size_utf8_with_arg
import markor.shared.generated.resources.words_with_arg
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun EditorOverlays(
    showSearchDialog: Boolean,
    showExportDialog: Boolean,
    showOutlinePanel: Boolean,
    showDocumentInfoDialog: Boolean,
    showColorSheet: Boolean,
    showSlashMenu: Boolean,
    isPreviewMode: Boolean,
    slashQuery: String,
    slashStartIndex: Int,
    content: TextFieldValue,
    document: Document?,
    activeFilePath: String,
    noteColor: Int?,
    outlineItems: List<OutlineItem>,
    documentInfoStats: DocumentInfoStats,
    undoRedo: EditorUndoRedoState,
    shareService: ShareService,
    conflictState: EditorConflictState?,
    onContentChange: (TextFieldValue) -> Unit,
    onDismissSearch: () -> Unit,
    onDismissExport: () -> Unit,
    onDismissOutline: () -> Unit,
    onDismissDocumentInfo: () -> Unit,
    onDismissColorSheet: () -> Unit,
    onColorSelected: (Int?) -> Unit,
    onResolveConflictKeepBoth: () -> Unit,
    onResolveConflictLoadExternal: () -> Unit,
    onResolveConflictOverwrite: () -> Unit,
) {
    if (conflictState != null) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(Res.string.conflict_detected_title)) },
            text = {
                val copyName = conflictState.conflictCopyPath?.name
                Text(
                    if (copyName != null) {
                        stringResource(Res.string.conflict_detected_message_with_copy, copyName)
                    } else {
                        stringResource(Res.string.conflict_detected_message)
                    },
                )
            },
            confirmButton = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Button(
                        onClick = onResolveConflictKeepBoth,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(Res.string.conflict_keep_both))
                    }
                    TextButton(
                        onClick = onResolveConflictLoadExternal,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(Res.string.conflict_load_external))
                    }
                    TextButton(
                        onClick = onResolveConflictOverwrite,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(Res.string.conflict_overwrite))
                    }
                }
            },
        )
    }
    if (showSearchDialog) {
        AdvancedSearchReplaceDialog(
            onDismiss = onDismissSearch,
            onFindNext = { query ->
                if (query.isEmpty()) return@AdvancedSearchReplaceDialog
                val text = content.text
                val startIndex = content.selection.max.coerceIn(0, text.length)
                var index = text.indexOf(query, startIndex, ignoreCase = true)
                if (index == -1) {
                    index = text.indexOf(query, 0, ignoreCase = true)
                }
                if (index != -1) {
                    onContentChange(
                        content.copy(selection = TextRange(index, index + query.length)),
                    )
                }
            },
            onReplace = { query, replacement ->
                if (query.isEmpty() || isPreviewMode || conflictState != null) return@AdvancedSearchReplaceDialog
                val text = content.text
                val selection = content.selection
                val selectionMin = selection.min.coerceIn(0, text.length)
                val selectionMax = selection.max.coerceIn(0, text.length)
                val selectedText = if (selectionMin != selectionMax) {
                    text.substring(selectionMin, selectionMax)
                } else {
                    ""
                }

                if (selectedText.equals(query, ignoreCase = true)) {
                    val newText = text.replaceRange(selectionMin, selectionMax, replacement)
                    undoRedo.pushImmediate(content)
                    onContentChange(
                        content.copy(
                            text = newText,
                            selection = TextRange(selectionMin + replacement.length),
                        ),
                    )
                } else {
                    val startIndex = content.selection.max.coerceIn(0, text.length)
                    var index = text.indexOf(query, startIndex, ignoreCase = true)
                    if (index == -1) index = text.indexOf(query, 0, ignoreCase = true)
                    if (index != -1) {
                        onContentChange(
                            content.copy(selection = TextRange(index, index + query.length)),
                        )
                    }
                }
            },
            onReplaceAll = { query, replacement ->
                if (query.isEmpty() || isPreviewMode || conflictState != null) return@AdvancedSearchReplaceDialog
                val newText = content.text.replace(query, replacement, ignoreCase = true)
                if (newText != content.text) {
                    undoRedo.pushImmediate(content)
                    onContentChange(
                        content.copy(
                            text = newText,
                            selection = TextRange(
                                content.selection.start.coerceIn(0, newText.length),
                                content.selection.end.coerceIn(0, newText.length),
                            ),
                        ),
                    )
                }
            },
        )
    }

    SlashCommandMenu(
        visible = showSlashMenu && !isPreviewMode && conflictState == null,
        query = slashQuery,
        onSelect = { command ->
            val newContent = applySlashCommand(content, command, slashStartIndex)
            undoRedo.pushImmediate(content)
            onContentChange(newContent)
        },
        onDismiss = {},
    )

    if (showExportDialog && document != null) {
        val doc = document
        ExportDialog(
            filePath = activeFilePath,
            fileName = doc.name,
            markdownContent = content.text,
            onDismiss = onDismissExport,
            onShareHtml = onDismissExport,
            onPrint = onDismissExport,
            onShareMarkdown = onDismissExport,
            shareService = shareService,
        )
    }

    if (showOutlinePanel) {
        OutlinePanel(
            items = outlineItems,
            currentCharOffset = content.selection.start,
            onItemClick = { item ->
                onContentChange(content.copy(selection = TextRange(item.charOffset.coerceIn(0, content.text.length))))
            },
            onDismiss = onDismissOutline,
        )
    }

    if (showDocumentInfoDialog) {
        EditorDocumentInfoDialog(
            stats = documentInfoStats,
            onDismiss = onDismissDocumentInfo,
        )
    }

    if (showColorSheet) {
        ColorSelectionSheet(
            currentColor = noteColor,
            onColorSelected = { color ->
                onColorSelected(color)
                onDismissColorSheet()
            },
            onDismiss = onDismissColorSheet,
        )
    }
}

@Composable
private fun EditorDocumentInfoDialog(
    stats: DocumentInfoStats,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.document_info)) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    formatIntStringResource(
                        stringResource(Res.string.headings_with_arg),
                        stats.headings,
                    ),
                )
                Text(
                    formatIntStringResource(
                        stringResource(Res.string.lines_with_arg),
                        stats.lines,
                    ),
                )
                Text(
                    formatIntStringResource(
                        stringResource(Res.string.words_with_arg),
                        stats.words,
                    ),
                )
                Text(
                    formatIntStringResource(
                        stringResource(Res.string.characters_with_arg),
                        stats.characters,
                    ),
                )
                Text(
                    formatIntStringResource(
                        stringResource(Res.string.characters_no_spaces_with_arg),
                        stats.charactersNoSpaces,
                    ),
                )
                Text(
                    stringResource(
                        Res.string.size_utf8_with_arg,
                        formatStorageSize(stats.bytes),
                    ),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(Res.string.close))
            }
        },
    )
}

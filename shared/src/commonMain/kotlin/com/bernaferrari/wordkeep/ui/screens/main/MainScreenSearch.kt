package com.bernaferrari.wordkeep.ui.screens.main

import com.bernaferrari.wordkeep.ui.icons.MaterialSymbols

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bernaferrari.wordkeep.ui.components.BackHandler
import com.bernaferrari.wordkeep.ui.components.CreateFileDialog
import com.bernaferrari.wordkeep.ui.components.EmptyState
import com.bernaferrari.wordkeep.ui.components.rememberAdaptiveLayoutInfo
import com.bernaferrari.wordkeep.ui.components.rememberHapticHelper
import com.bernaferrari.wordkeep.ui.components.resolveNoteSurfaceColor
import com.bernaferrari.wordkeep.ui.viewmodel.FileBrowserViewModel
import com.bernaferrari.wordkeep.ui.viewmodel.filebrowser.NotebookSearchUiState
import com.bernaferrari.wordkeep.ui.viewmodel.filebrowser.foldNewlinesForDisplay
import com.bernaferrari.wordkeep.ui.viewmodel.FileFilterMode
import com.bernaferrari.wordkeep.ui.viewmodel.MainViewModel
import markor.shared.generated.resources.Res
import markor.shared.generated.resources.all
import markor.shared.generated.resources.archive
import markor.shared.generated.resources.back
import markor.shared.generated.resources.choose_file_to_view_edit
import markor.shared.generated.resources.clear_query
import markor.shared.generated.resources.clear_selection
import markor.shared.generated.resources.create_note_to_start_searching
import markor.shared.generated.resources.delete
import markor.shared.generated.resources.favorites
import markor.shared.generated.resources.name
import markor.shared.generated.resources.no_matches
import markor.shared.generated.resources.no_notes_yet
import markor.shared.generated.resources.note_color
import markor.shared.generated.resources.notebook
import markor.shared.generated.resources.oldest_first
import markor.shared.generated.resources.recent_first
import markor.shared.generated.resources.check_notebook_location
import markor.shared.generated.resources.couldnt_search_notebook
import markor.shared.generated.resources.results_may_be_missing
import markor.shared.generated.resources.search_notes
import markor.shared.generated.resources.searching_notes
import markor.shared.generated.resources.some_notes_couldnt_be_read
import markor.shared.generated.resources.try_again
import markor.shared.generated.resources.search_notes_label
import markor.shared.generated.resources.select_all
import markor.shared.generated.resources.select_file
import markor.shared.generated.resources.selected
import markor.shared.generated.resources.settings
import markor.shared.generated.resources.sort
import markor.shared.generated.resources.switch_to_grid_view
import markor.shared.generated.resources.switch_to_list_view
import markor.shared.generated.resources.trash
import markor.shared.generated.resources.try_different_search_term
import okio.Path
import okio.Path.Companion.toPath
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel

@Composable
internal fun SearchScreen(
    query: String,
    state: NotebookSearchUiState,
    /** Note colors by path, so each result keeps the color it has in the notebook. */
    noteColors: Map<String, Int?> = emptyMap(),
    onQueryChange: (String) -> Unit,
    onRetry: () -> Unit,
    onClose: () -> Unit,
    onOpenNote: (String) -> Unit
) {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }

    Scaffold(
        contentWindowInsets = WindowInsets.systemBars,
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(
                            MaterialSymbols.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(Res.string.back)
                        )
                    }
                },
                title = {
                    val searchLabel = stringResource(Res.string.search_notes_label)
                    TextField(
                        value = query,
                        onValueChange = onQueryChange,
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focusRequester)
                            .padding(vertical = 4.dp)
                            // The placeholder collapses while typing; the semantic label persists.
                            .semantics { contentDescription = searchLabel },
                        placeholder = { Text(stringResource(Res.string.search_notes)) },
                        singleLine = true,
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                            disabledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                            disabledIndicatorColor = Color.Transparent
                        )
                    )
                },
                actions = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { onQueryChange("") }) {
                            Icon(
                                MaterialSymbols.Filled.Close,
                                contentDescription = stringResource(Res.string.clear_query)
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer
                )
            )
        }
    ) { paddingValues ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues),
        ) {
            when (val current = state) {
                is NotebookSearchUiState.Loading -> {
                    Text(
                        text = stringResource(Res.string.searching_notes),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }

                is NotebookSearchUiState.Failed -> {
                    EmptyState(
                        title = stringResource(Res.string.couldnt_search_notebook),
                        subtitle = stringResource(Res.string.check_notebook_location),
                        icon = MaterialSymbols.Filled.SearchOff,
                        actionLabel = stringResource(Res.string.try_again),
                        onAction = onRetry,
                    )
                }

                is NotebookSearchUiState.Ready -> {
                    val result = current.result
                    if (result.files.isEmpty()) {
                        if (result.incomplete) {
                            // A partial scan with no hits is never labeled "no matches":
                            // unreadable notes may still hold the needle.
                            EmptyState(
                                title = stringResource(Res.string.some_notes_couldnt_be_read),
                                subtitle = stringResource(Res.string.results_may_be_missing),
                                icon = MaterialSymbols.Filled.SearchOff,
                                actionLabel = stringResource(Res.string.try_again),
                                onAction = onRetry,
                            )
                        } else {
                            EmptyState(
                                title = if (query.isBlank()) stringResource(Res.string.no_notes_yet) else stringResource(
                                    Res.string.no_matches
                                ),
                                subtitle = if (query.isBlank()) stringResource(Res.string.create_note_to_start_searching) else stringResource(
                                    Res.string.try_different_search_term
                                ),
                                icon = MaterialSymbols.Filled.SearchOff
                            )
                        }
                    } else {
                        Column(modifier = Modifier.fillMaxSize()) {
                            if (result.incomplete) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 4.dp),
                                ) {
                                    Text(
                                        text = stringResource(Res.string.some_notes_couldnt_be_read),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.weight(1f),
                                    )
                                    TextButton(onClick = onRetry) {
                                        Text(stringResource(Res.string.try_again))
                                    }
                                }
                            }
                            LazyColumn(
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                items(
                                    items = result.files,
                                    key = { it.path.toString() }
                                ) { file ->
                                    val highlight = MaterialTheme.colorScheme.tertiaryContainer
                                    val onHighlight = MaterialTheme.colorScheme.onTertiaryContainer
                                    val title = remember(file.path, query, highlight, onHighlight) {
                                        highlightMatches(
                                            com.bernaferrari.wordkeep.data.local.db.titleFromPath(file.path.toString()),
                                            query,
                                            highlight,
                                            onHighlight,
                                        )
                                    }
                                    val snippets = remember(file.preview, query, highlight, onHighlight) {
                                        searchSnippets(file.preview.orEmpty(), query)
                                            .map { highlightMatches(it, query, highlight, onHighlight) }
                                    }
                                    val noteColor = noteColors[file.path.toString()]
                                    ListItem(
                                        colors = ListItemDefaults.colors(
                                            containerColor = resolveNoteSurfaceColor(noteColor, MaterialTheme.colorScheme)
                                        ),
                                        headlineContent = {
                                            Text(
                                                text = title,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        },
                                        supportingContent = {
                                            if (snippets.isNotEmpty()) {
                                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                    snippets.forEach { line ->
                                                        Text(
                                                            text = line,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                                        )
                                                    }
                                                }
                                            }
                                        },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(20.dp))
                                            .clickable { onOpenNote(file.path.toString()) }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Strips list, task, heading and quote markers so a matching line reads as plain text. */
internal fun plainSearchLine(line: String): String =
    line.trim()
        .replace(Regex("^#{1,6}\\s+"), "")
        .replace(Regex("^>\\s*"), "")
        .replace(Regex("^(?:[-*+]|\\d+\\.)\\s+"), "")
        .replace(Regex("^\\[[ xX]]\\s+"), "")
        .replace("*", "")
        .replace("`", "")
        .trim()

/**
 * Up to [maxLines] lines of [text] that contain [query] (case-insensitive), cleaned of Markdown
 * markers. With no match in the text (a name-only match, or no query), the first lines instead.
 */
internal fun searchSnippets(text: String, query: String, maxLines: Int = 2): List<String> {
    // Keep raw lines even when cleaning erases them entirely (e.g. `***`): a literal
    // punctuation query must still find them. The nonempty filter applies only to the
    // cleaned lines used as fallback content.
    val pairs = text.lines().map { it to plainSearchLine(it) }
    val cleaned = pairs.map { it.second }.filter { it.isNotEmpty() }
    val needle = query.trim().foldNewlinesForDisplay()
    if (needle.isEmpty()) return cleaned.take(maxLines)
    val matches = pairs.filter { (raw, clean) ->
        clean.contains(needle, ignoreCase = true) || raw.contains(needle, ignoreCase = true)
    }
    if (matches.isEmpty()) return cleaned.take(maxLines)
    return matches.take(maxLines).map { (raw, clean) ->
        // When the marker stripping would remove the literal query (e.g. a Markdown syntax
        // search), display the raw line instead so the highlight still has something to mark.
        val display = if (clean.contains(needle, ignoreCase = true)) clean else raw.trim()
        aroundMatch(display, needle)
    }
}

/** Starts a long line a few words before the match, so the match stays visible on one line. */
private fun aroundMatch(line: String, needle: String, lead: Int = 24): String {
    val at = line.indexOf(needle, ignoreCase = true)
    if (at <= lead) return line
    val cut = line.lastIndexOf(' ', at - lead) + 1
    return if (cut <= 0) line else "…" + line.substring(cut)
}

/** [text] with every case-insensitive occurrence of [query] marked like a highlighter. */
internal fun highlightMatches(text: String, query: String, background: Color, foreground: Color): AnnotatedString {
    val needle = query.trim().foldNewlinesForDisplay()
    return buildAnnotatedString {
        append(text)
        if (needle.isEmpty()) return@buildAnnotatedString
        var start = text.indexOf(needle, ignoreCase = true)
        while (start >= 0) {
            addStyle(
                SpanStyle(background = background, color = foreground, fontWeight = FontWeight.SemiBold),
                start,
                start + needle.length
            )
            start = text.indexOf(needle, start + needle.length, ignoreCase = true)
        }
    }
}

@Composable
internal fun EmptyStateMessage(title: String, subtitle: String) {
    EmptyState(
        title = title,
        subtitle = subtitle,
        icon = MaterialSymbols.Filled.Info
    )
}

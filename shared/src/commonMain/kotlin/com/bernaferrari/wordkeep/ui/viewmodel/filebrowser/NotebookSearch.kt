package com.bernaferrari.wordkeep.ui.viewmodel.filebrowser

import com.bernaferrari.wordkeep.domain.model.isNoteFileName
import com.bernaferrari.wordkeep.domain.repository.FileInfo
import com.bernaferrari.wordkeep.domain.repository.IFileRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.yield
import okio.IOException
import okio.Path

internal data class NotebookSearchResult(
    val files: List<FileInfo>,
    val incomplete: Boolean = false,
)

internal sealed interface NotebookSearchUiState {
    data object Loading : NotebookSearchUiState
    data class Ready(val result: NotebookSearchResult) : NotebookSearchUiState
    data object Failed : NotebookSearchUiState
}

/**
 * Typed, cancellable search pipeline shared by the composable and the tests: debounce while
 * typing, then exactly one load. Cancellation never publishes a stale Ready/Failed.
 */
internal fun notebookSearchStates(
    needle: String,
    load: suspend () -> NotebookSearchResult,
): Flow<NotebookSearchUiState> = flow {
    emit(NotebookSearchUiState.Loading)
    if (needle.isNotEmpty()) delay(180)
    val result = load()
    currentCoroutineContext().ensureActive()
    emit(NotebookSearchUiState.Ready(result))
}.catch { error ->
    if (error is CancellationException) throw error else emit(NotebookSearchUiState.Failed)
}

/** One search surface. A longer query cannot match an unchanged file that missed its prefix. */
internal class SearchRefinement {
    private var previous = ""
    private var misses: Set<FileInfo> = emptySet()

    fun unchangedMisses(query: String): Set<FileInfo> =
        if (previous.isNotEmpty() && query.length > previous.length && query.startsWith(previous, ignoreCase = true))
            misses else emptySet()

    fun completed(query: String, files: Set<FileInfo>) {
        previous = query
        misses = files
    }
}

/** Keep only short match previews. Never retain full note bodies between searches. */
internal suspend fun searchNotebook(
    repo: IFileRepository,
    root: Path,
    rawQuery: String,
    refinement: SearchRefinement = SearchRefinement(),
): NotebookSearchResult {
    // An unavailable root is an error, never a successfully empty notebook.
    if (!repo.isDirectory(root)) throw IOException("Notebook root unavailable: $root")
    val needle = rawQuery.trim()
    // Listing failures propagate: a notebook that cannot be scanned is not an empty one.
    val listed = repo.listFilesRecursively(root, includePreview = false)
    val candidates = listed.filter { info ->
        if (info.isDirectory || !isNoteFileName(info.name)) return@filter false
        val relative = runCatching { info.path.relativeTo(root) }.getOrNull() ?: return@filter false
        relative.segments.none { it.startsWith(".") || it == ".." }
    }.sortedWith(compareByDescending<FileInfo> { it.lastModified }.thenBy { it.path.toString() })

    if (needle.isEmpty()) {
        refinement.completed("", emptySet())
        // Blank query: newest notes by metadata; load ONLY their card previews, never bodies.
        var incomplete = false
        val files = candidates.take(40).mapNotNull { info ->
            yield()
            val withPreview = try {
                repo.getFileInfo(info.path)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                null
            }
            when {
                // Read failure (or the note vanished): the scan is partial.
                withPreview == null -> {
                    incomplete = true
                    info
                }
                // Never serve a stale entry for a path that became a directory mid-scan.
                withPreview.isDirectory -> null
                // A regular empty note has an empty preview; a null preview means the
                // preview read itself failed, which makes the scan partial.
                withPreview.preview == null -> {
                    incomplete = true
                    withPreview
                }
                else -> withPreview
            }
        }
        return NotebookSearchResult(files, incomplete)
    }

    // Tier 0: name starts with the needle; tier 1: other name matches; tier 2: body-only
    // candidates. The list is already newest-first, and the stable tier sort keeps that
    // order inside each tier.
    val ordered = candidates.map { info ->
        val tier = when {
            info.name.startsWith(needle, ignoreCase = true) -> 0
            info.name.contains(needle, ignoreCase = true) -> 1
            else -> 2
        }
        tier to info
    }.sortedBy { it.first }

    val previousMisses = refinement.unchangedMisses(needle)
    val misses = mutableSetOf<FileInfo>()
    val results = mutableListOf<FileInfo>()
    var incomplete = false
    for ((tier, info) in ordered) {
        if (tier == 2 && info in previousMisses) {
            misses += info
            continue
        }
        // One file at a time, cooperating with cancellation (including single-threaded wasm).
        yield()
        val body = try {
            repo.readText(info.path)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        }
        if (body == null) {
            // An unreadable body means the search is partial — never report a definitive
            // no-match. A name hit is still listed, just without a content preview.
            incomplete = true
            if (tier < 2) results.add(info)
            continue
        }
        val hasMatch = body.contains(needle, ignoreCase = true)
        if (tier < 2 || hasMatch) {
            results.add(
                info.copy(preview = if (hasMatch) bodyMatchPreview(body, needle) else unicodeSafeHead(body, 400))
            )
        } else if (info.lastModified > 0L) {
            misses += info
        }
    }
    currentCoroutineContext().ensureActive()
    refinement.completed(needle, misses)
    return NotebookSearchResult(results, incomplete)
}

/**
 * Up to two matching lines of [body] in their original text, each cropped so the match stays
 * visible: ~32 chars of lead-in plus ~100 trailing chars. A needle spanning a line boundary
 * falls back to cropping the flattened body around the first match — the hit is never missed.
 */
internal fun bodyMatchPreview(body: String, needle: String): String {
    val matchingLines = body.lineSequence()
        .filter { it.contains(needle, ignoreCase = true) }
        .take(2)
        .map { cropAroundMatch(it, needle) }
        .toList()
    if (matchingLines.isNotEmpty()) return matchingLines.joinToString("\n")
    // Boundary-spanning needle: crop the ORIGINAL body around the original needle first
    // (the raw match is guaranteed present), then fold newlines for display — cropping the
    // flattened text instead would lose the match whenever it contains a newline.
    return cropAroundMatch(body, needle).foldNewlinesForDisplay()
}

/** Folds CR/LF/CRLF runs into single spaces for single-line display. */
internal fun String.foldNewlinesForDisplay(): String = replace(Regex("\r\n|\r|\n"), " ")

/** Crops [text] around the first case-insensitive match of [needle] without splitting surrogates. */
internal fun cropAroundMatch(text: String, needle: String, lead: Int = 32, trail: Int = 100): String {
    val at = text.indexOf(needle, ignoreCase = true)
    if (at < 0) return unicodeSafeHead(text, lead + trail)
    var start = (at - lead).coerceAtLeast(0)
    var end = (at + needle.length + trail).coerceAtMost(text.length)
    if (start in 1 until text.length && text[start].isLowSurrogate()) start++
    if (end in 1 until text.length && text[end - 1].isHighSurrogate()) end--
    val prefix = if (start > 0) "…" else ""
    val suffix = if (end < text.length) "…" else ""
    return prefix + text.substring(start, end) + suffix
}

/** First [max] chars of [text], never splitting a surrogate pair at the cut. */
internal fun unicodeSafeHead(text: String, max: Int): String {
    if (text.length <= max) return text
    var end = max
    if (text[end - 1].isHighSurrogate()) end--
    return text.substring(0, end)
}

package com.bernaferrari.wordkeep.ui.viewmodel.filebrowser

import com.bernaferrari.wordkeep.data.repository.FileRepository
import com.bernaferrari.wordkeep.domain.repository.IFileRepository
import com.bernaferrari.wordkeep.test.InMemorySettingsRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlin.time.Clock
import kotlin.time.Instant
import okio.Path
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NotebookSearchTest {

    private class Fixture {
        var time = 1_000L
        val clock = object : Clock {
            override fun now(): Instant = Instant.fromEpochMilliseconds(time)
        }
        val fs = FakeFileSystem(clock)
        val root = "/Notebook".toPath()
        val repo = FileRepository.createForTesting(
            settingsRepository = InMemorySettingsRepository(),
            fileSystem = fs,
        )

        init {
            fs.createDirectories(root)
        }

        fun write(relative: String, content: String): Path {
            time += 1_000
            val path = root / relative
            path.parent?.let { fs.createDirectories(it) }
            fs.write(path) { writeUtf8(content) }
            return path
        }
    }

    @Test
    fun nonblankQueryFindsLateMatchInLongSingleLineBeyondCardPreview() = runTest {
        val fixture = Fixture()
        // A single-line body far beyond the old 1500-byte card preview, match near the end.
        val body = "x".repeat(2000) + "NeedleWord" + "y".repeat(500)
        fixture.write("long/note.md", body)

        val result = searchNotebook(fixture.repo, fixture.root, "needleword")

        assertFalse(result.incomplete)
        assertEquals(1, result.files.size)
        val preview = assertNotNull(result.files.single().preview)
        assertTrue(preview.contains("NeedleWord"), "match must stay visible in the cropped preview: $preview")
        assertTrue(preview.length < body.length, "full bodies must never be retained in results")
    }

    @Test
    fun hiddenTrashAndNonNoteFilesAreExcluded() = runTest {
        val fixture = Fixture()
        fixture.write("visible.md", "needle here")
        fixture.write(".hidden/secret.md", "needle hidden")
        fixture.write(".trash/trashed.md", "needle trashed")
        fixture.write("image.png", "needle binary")
        fixture.write("noextension", "needle plain")

        val result = searchNotebook(fixture.repo, fixture.root, "needle")

        assertEquals(listOf("visible.md"), result.files.map { it.name })
    }

    @Test
    fun rankingOrdersNamePrefixThenNameContainsThenBodyNewestFirst() = runTest {
        val fixture = Fixture()
        // Body-only hit, very recent — must still rank below every name match.
        fixture.write("zzzrecent.md", "a body mention of needle")
        // Tier 1 older.
        fixture.write("another-needle.md", "nothing")
        // Tier 0: name starts with the needle, older.
        fixture.write("needle-old.md", "nothing")
        // Tier 0 newest.
        fixture.write("needle-new.md", "nothing")
        // Tier 1: needle inside the name, newest of the tier.
        fixture.write("my-needle-thoughts.md", "nothing")

        val result = searchNotebook(fixture.repo, fixture.root, "needle")

        assertEquals(
            listOf("needle-new.md", "needle-old.md", "my-needle-thoughts.md", "another-needle.md", "zzzrecent.md"),
            result.files.map { it.name },
        )
        // The body hit keeps a body-match preview; name hits keep the head of the body.
        assertTrue(result.files.last().preview.orEmpty().contains("needle"))
    }

    @Test
    fun blankQueryReturnsNewestWithoutReadingBodies() = runTest {
        val fixture = Fixture()
        repeat(3) { fixture.write("note$it.md", "body$it") }
        var bodyReads = 0
        val counting = object : IFileRepository by fixture.repo {
            override suspend fun readText(path: Path): String? {
                bodyReads++
                return fixture.repo.readText(path)
            }
        }

        val result = searchNotebook(counting, fixture.root, "  ")

        assertEquals(3, result.files.size)
        assertEquals(0, bodyReads, "blank query must never read full note bodies")
        assertEquals("note2.md", result.files.first().name, "newest note first")
        assertNotNull(result.files.first().preview, "blank query loads only the card preview")
    }

    @Test
    fun emptyNewNotebookExposesNoPriorData() = runTest {
        val fixture = Fixture()

        val blank = searchNotebook(fixture.repo, fixture.root, "")
        val needle = searchNotebook(fixture.repo, fixture.root, "anything")

        assertTrue(blank.files.isEmpty())
        assertFalse(blank.incomplete)
        assertTrue(needle.files.isEmpty())
        assertFalse(needle.incomplete)
    }

    @Test
    fun unavailableRootThrowsInsteadOfReportingEmpty() = runTest {
        val fixture = Fixture()

        assertFailsWith<okio.IOException> {
            searchNotebook(fixture.repo, "/missing".toPath(), "x")
        }
    }

    @Test
    fun unreadableBodyMarksIncompleteAndNameHitStillListed() = runTest {
        val fixture = Fixture()
        val named = fixture.write("needle-named.md", "whatever")
        fixture.write("body-only.md", "needle hidden in body")
        val failing = object : IFileRepository by fixture.repo {
            override suspend fun readText(path: Path): String? = null
        }

        val result = searchNotebook(failing, fixture.root, "needle")

        assertTrue(result.incomplete, "unreadable bodies must mark the scan partial")
        assertEquals(listOf(named), result.files.map { it.path },
            "a name hit is still listed even when its body cannot be read")
        assertNull(result.files.single().preview, "no fabricated preview for unreadable notes")
    }

    @Test
    fun readExceptionIsPartialFailureNotCrash() = runTest {
        val fixture = Fixture()
        fixture.write("note.md", "needle")
        val throwing = object : IFileRepository by fixture.repo {
            override suspend fun readText(path: Path): String? = throw okio.IOException("boom")
        }

        val result = searchNotebook(throwing, fixture.root, "needle")

        assertTrue(result.incomplete)
        assertTrue(result.files.isEmpty(), "body-only candidates with unreadable bodies are excluded")
    }

    @Test
    fun cancelledScanPublishesNoResult() = runTest {
        val fixture = Fixture()
        fixture.write("note.md", "needle")
        val gate = CompletableDeferred<Unit>()
        val suspending = object : IFileRepository by fixture.repo {
            override suspend fun readText(path: Path): String? {
                gate.await()
                return fixture.repo.readText(path)
            }
        }

        val job = launch {
            searchNotebook(suspending, fixture.root, "needle")
        }
        // Let the scan reach the suspended body read, then cancel before it can finish.
        kotlinx.coroutines.yield()
        job.cancelAndJoin()

        assertTrue(job.isCancelled)
        assertFalse(gate.isCompleted, "the gate is never released — nothing was ever emitted")
    }

    @Test
    fun flowEmitsLoadingThenReadyAndNeverStaleAfterCancellation() = runTest {
        val gate = CompletableDeferred<NotebookSearchResult>()
        val emissions = mutableListOf<NotebookSearchUiState>()
        val job = launch {
            notebookSearchStates("needle") { gate.await() }.toList(emissions)
        }
        // Past the debounce into the suspended load.
        val scheduler = testScheduler
        scheduler.advanceTimeBy(500)
        kotlinx.coroutines.yield()
        job.cancelAndJoin()

        assertEquals(listOf<NotebookSearchUiState>(NotebookSearchUiState.Loading), emissions,
            "a cancelled query must never publish Ready or Failed")
    }

    @Test
    fun flowFailureBecomesFailedState() = runTest {
        val emissions = mutableListOf<NotebookSearchUiState>()
        val failing: suspend () -> NotebookSearchResult = { throw okio.IOException("root gone") }
        notebookSearchStates("", failing).toList(emissions)

        assertEquals(
            listOf<NotebookSearchUiState>(NotebookSearchUiState.Loading, NotebookSearchUiState.Failed),
            emissions,
        )
    }

    @Test
    fun matchSpanningLineBoundaryIsNotMissed() = runTest {
        val fixture = Fixture()
        // Well beyond the old 1500-byte card preview, with the spanning match near the end.
        val body = "padding ".repeat(200) + "first line alpha\nbeta second line" + "tail".repeat(100)
        fixture.write("note.md", body)

        val result = searchNotebook(fixture.repo, fixture.root, "alpha\nbeta")

        assertEquals(1, result.files.size, "a boundary-spanning needle must not be silently missed")
        val preview = assertNotNull(result.files.single().preview)
        assertTrue(preview.contains("alpha"), "the first half must survive cropping: $preview")
        assertTrue(preview.contains("beta"), "the second half must survive cropping: $preview")
        assertTrue(preview.length < body.length, "full bodies must never be retained")
    }

    @Test
    fun filenameHitWithLateBodyMatchUsesBodyMatchPreview() = runTest {
        val fixture = Fixture()
        // The filename matches, AND the body has a match past the 400-char head excerpt:
        // the preview must be the matching excerpt, not the body head.
        val body = "x".repeat(1000) + "needle deep inside"
        fixture.write("needle-note.md", body)

        val result = searchNotebook(fixture.repo, fixture.root, "needle")

        assertEquals(1, result.files.size)
        val preview = assertNotNull(result.files.single().preview)
        assertTrue(preview.contains("needle deep"), "name hit must surface the body match: $preview")
    }

    @Test
    fun refiningSkipsOnlyUnchangedMissesAndRechecksNewOrModifiedNotes() = runTest {
        val fixture = Fixture()
        fixture.write("one.md", "nothing")
        fixture.write("two.md", "other")
        fixture.write("three.md", "needle")
        val reads = mutableListOf<String>()
        val repo = object : IFileRepository by fixture.repo {
            override suspend fun readText(path: Path): String? {
                reads.add(path.name)
                return fixture.repo.readText(path)
            }
        }
        val refinement = SearchRefinement()
        searchNotebook(repo, fixture.root, "nee", refinement)
        reads.clear()
        fixture.write("two.md", "needle")
        fixture.write("four.md", "needle")
        val result = searchNotebook(repo, fixture.root, "needle", refinement)
        assertEquals(3, result.files.size)
        assertEquals(setOf("two.md", "three.md", "four.md"), reads.toSet())
        assertEquals("one.md", searchNotebook(repo, fixture.root, "nothing", refinement).files.single().name)
    }

    @Test
    fun allMatchesAreReturnedInRankOrder() = runTest {
        val fixture = Fixture()
        repeat(85) { fixture.write("body$it.md", "needle in body") }
        fixture.write("needle-prefix.md", "nothing")

        val result = searchNotebook(fixture.repo, fixture.root, "needle")

        assertEquals(86, result.files.size)
        assertEquals("needle-prefix.md", result.files.first().name,
            "filename hits lead")
        assertEquals("body0.md", result.files.last().name)
        assertEquals("body84.md", result.files[1].name, "newer body hits lead their tier")
    }

    @Test
    fun blankQueryCapsAtFortyNewest() = runTest {
        val fixture = Fixture()
        repeat(45) { fixture.write("note$it.md", "body") }

        val result = searchNotebook(fixture.repo, fixture.root, "")

        assertEquals(40, result.files.size)
        assertEquals("note44.md", result.files.first().name, "newest first")
        assertTrue(result.files.none { it.name == "note0.md" }, "oldest beyond the cap are excluded")
    }

    @Test
    fun cropAroundMatchKeepsLateMatchVisibleWithoutSplittingSurrogates() {
        val emoji = "\uD83D\uDE00"
        val line = "a".repeat(500) + emoji + "needle" + "b".repeat(300)
        val cropped = cropAroundMatch(line, "needle")

        assertTrue(cropped.contains("needle"))
        assertTrue(cropped.length < line.length)
        assertFalse(cropped.contains('\uFFFD'))
        // No half surrogate pair at the crop edges.
        assertTrue(cropped.removePrefix("…").first().let { !it.isLowSurrogate() })
    }
}

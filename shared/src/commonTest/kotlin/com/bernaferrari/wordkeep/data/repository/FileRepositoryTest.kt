package com.bernaferrari.wordkeep.data.repository

import com.bernaferrari.wordkeep.test.InMemorySettingsRepository
import kotlinx.coroutines.test.runTest
import okio.Path
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class FileRepositoryTest {
    @Test
    fun listingIsMetadataOnlyAndPreviewIsLoadedOnDemand() = runTest {
        val fixture = fileFixture()
        val path = fixture.write("note.md", "preview")
        assertEquals(null, fixture.files.listFiles(path.parent!!).single().preview)
        assertEquals("preview", fixture.files.getFileInfo(path)?.preview)
    }

    @Test
    fun directoryListingDistinguishesMissingFromEmpty() = runTest {
        val fixture = fileFixture()
        assertTrue(fixture.files.listFiles("/Notebook".toPath()).isEmpty())
        assertFailsWith<okio.IOException> { fixture.files.listFiles("/Notebook/missing".toPath()) }
    }

    @Test
    fun moveToTrashAndRestore_restoresOriginalFile() = runTest {
        val fixture = fileFixture()
        val path = fixture.write("note.md", "content")

        val trashed = fixture.files.moveToTrash(path)

        assertNotNull(trashed)
        assertFalse(fixture.fs.exists(path))
        assertEquals("content", fixture.read(trashed))

        val restored = fixture.files.restoreFromTrash(trashed)

        assertEquals(path, restored)
        assertEquals("content", fixture.read(path))
    }

    @Test
    fun restoreFromTrash_handlesCollisionWithoutOverwritingNewFile() = runTest {
        val fixture = fileFixture()
        val original = fixture.write("note.md", "old")
        val trashed = fixture.files.moveToTrash(original)
        assertNotNull(trashed)
        val replacement = fixture.write("note.md", "new")

        val restored = fixture.files.restoreFromTrash(trashed)

        assertEquals("/Notebook/note (1).md", restored?.toString())
        assertEquals("new", fixture.read(replacement))
        assertEquals("old", fixture.read(assertNotNull(restored)))
    }

    @Test
    fun moveToTrashAndRestore_preservesFolderSubtree() = runTest {
        val fixture = fileFixture()
        val folder = "/Notebook/folder".toPath()
        fixture.fs.createDirectories(folder / "child")
        fixture.fs.write(folder / "child" / "note.md") { writeUtf8("nested") }

        val trashed = fixture.files.moveToTrash(folder)

        assertNotNull(trashed)
        assertFalse(fixture.fs.exists(folder))
        assertEquals("nested", fixture.read(trashed / "child" / "note.md"))

        val restored = fixture.files.restoreFromTrash(trashed)

        assertEquals(folder, restored)
        assertEquals("nested", fixture.read(folder / "child" / "note.md"))
    }

    @Test
    fun deleteTrashedEntryAndEmptyTrash_permanentlyRemovesFiles() = runTest {
        val fixture = fileFixture()
        val first = fixture.write("first.md", "first")
        val second = fixture.write("second.md", "second")
        val firstTrash = fixture.files.moveToTrash(first)
        val secondTrash = fixture.files.moveToTrash(second)
        assertNotNull(firstTrash)
        assertNotNull(secondTrash)

        assertTrue(fixture.files.deleteTrashEntry(firstTrash))
        assertFalse(fixture.fs.exists(firstTrash))
        assertTrue(fixture.fs.exists(secondTrash))

        assertEquals(listOf(secondTrash), fixture.files.emptyTrash().deletedPaths)
        assertEquals(emptyList(), fixture.files.listTrash())
        assertFalse(fixture.fs.exists(secondTrash))
    }

    @Test
    fun emptyTrash_deletesOnlyVerifiedEntriesAndReportsSkippedOnes() = runTest {
        val fixture = fileFixture()
        val valid = assertNotNull(fixture.files.moveToTrash(fixture.write("valid.md", "valid")))
        val malformed = assertNotNull(fixture.files.moveToTrash(fixture.write("malformed.md", "keep")))
        val extra = assertNotNull(malformed.parent?.parent) / "extra.md"
        val unrelated = fixture.files.getTrashPath() / "external.md"
        fixture.fs.write(extra) { writeUtf8("extra") }
        fixture.fs.write(unrelated) { writeUtf8("external") }

        assertEquals(listOf(valid), fixture.files.listTrash().map { it.path })
        val result = fixture.files.emptyTrash()

        assertEquals(listOf(valid), result.deletedPaths)
        assertEquals(2, result.skipped)
        assertFalse(fixture.fs.exists(valid))
        assertEquals("keep", fixture.read(malformed))
        assertEquals("extra", fixture.read(extra))
        assertEquals("external", fixture.read(unrelated))
    }

    @Test
    fun listFilesRecursively_missingDirectoryReturnsEmptyList() = runTest {
        val fixture = fileFixture()

        val result = fixture.files.listFilesRecursively("/Notebook/missing".toPath())

        assertEquals(emptyList(), result)
    }

    @Test
    fun createAndRename_sanitizePathTraversalSegments() = runTest {
        val fixture = fileFixture()
        val parent = "/Notebook".toPath()

        val outside = fixture.files.createFile(parent, "../outside.md")
        val nested = fixture.files.createFile(parent, "sub/dir.md")
        val dotDot = fixture.files.createFile(parent, "..")

        assertNotNull(outside)
        assertNotNull(nested)
        assertNotNull(dotDot)
        assertEquals(parent, outside.parent)
        assertEquals(parent, nested.parent)
        assertEquals(parent, dotDot.parent)
        assertEquals(".._outside.md", outside.name)
        assertEquals("sub_dir.md", nested.name)
        assertEquals("Untitled", dotDot.name)
        assertFalse(fixture.fs.exists("/outside.md".toPath()))

        val renamed = fixture.files.renameFile(outside, "../renamed.md")

        assertNotNull(renamed)
        assertEquals(parent, renamed.parent)
        assertEquals(".._renamed.md", renamed.name)
        assertFalse(fixture.fs.exists("/renamed.md".toPath()))
        assertTrue(fixture.fs.exists(renamed))
    }

    @Test
    fun deleteTrashEntry_neverDeletesLiveFileOrFolder() = runTest {
        val fixture = fileFixture()
        val liveFile = fixture.write("live.md", "live content")
        val folder = "/Notebook/folder".toPath()
        fixture.fs.createDirectories(folder)
        fixture.fs.write(folder / "nested.md") { writeUtf8("nested") }

        assertFalse(fixture.files.deleteTrashEntry(liveFile), "live file must not be deletable")
        assertFalse(fixture.files.deleteTrashEntry(folder), "live folder must not be deletable")
        assertEquals("live content", fixture.read(liveFile))
        assertEquals("nested", fixture.read(folder / "nested.md"))
        // The trash root itself is not an entry either.
        assertFalse(fixture.files.deleteTrashEntry(fixture.files.getTrashPath()))
    }

    @Test
    fun deleteTrashEntry_refusesMalformedOrMultiItemWrapper() = runTest {
        val fixture = fileFixture()
        val victim = fixture.write("victim.md", "victim")
        val trashed = fixture.files.moveToTrash(victim)
        assertNotNull(trashed)
        val entry = trashed.parent!!.parent!!

        // Multi-item wrapper: sneaking a sibling into the entry must block deletion of the entry.
        fixture.fs.write(entry / "item" / "sibling.md") { writeUtf8("sibling") }
        assertFalse(fixture.files.deleteTrashEntry(trashed), "multi-item wrapper must not be wiped")
        assertEquals("sibling", fixture.read(entry / "item" / "sibling.md"))
        assertEquals("victim", fixture.read(trashed))

        // Malformed wrapper: missing original-path recording must block deletion.
        fixture.fs.delete(entry / "item" / "sibling.md")
        fixture.fs.delete(entry / "original-path")
        assertFalse(fixture.files.deleteTrashEntry(trashed), "malformed wrapper must not be deletable")
        assertEquals("victim", fixture.read(trashed))
    }

    @Test
    fun restoreFromTrash_rejectsTraversalAndTrashOriginals() = runTest {
        val fixture = fileFixture()
        val victim = fixture.write("victim.md", "victim")
        val trashed = fixture.files.moveToTrash(victim)
        assertNotNull(trashed)
        val entry = trashed.parent!!.parent!!

        // Rewrite the recording with a traversal path.
        fixture.fs.write(entry / "original-path") { writeUtf8("/Notebook/../escape/victim.md") }
        assertEquals(null, fixture.files.restoreFromTrash(trashed), "traversal original must be rejected")
        assertEquals("victim", fixture.read(trashed), "item must stay in trash")

        // Rewrite the recording with a target inside the trash itself.
        fixture.fs.write(entry / "original-path") { writeUtf8("/Notebook/.trash/other/victim.md") }
        assertEquals(null, fixture.files.restoreFromTrash(trashed), "trash-internal original must be rejected")
        assertEquals("victim", fixture.read(trashed))

        // Relative original is rejected as well.
        fixture.fs.write(entry / "original-path") { writeUtf8("Notebook/victim.md") }
        assertEquals(null, fixture.files.restoreFromTrash(trashed), "relative original must be rejected")
    }

    @Test
    fun restoreFromTrash_refusesMultiItemWrapperAndPreservesSiblings() = runTest {
        val fixture = fileFixture()
        val victim = fixture.write("victim.md", "victim")
        val trashed = fixture.files.moveToTrash(victim)
        assertNotNull(trashed)
        val entry = trashed.parent!!.parent!!
        fixture.fs.write(entry / "item" / "sibling.md") { writeUtf8("sibling") }

        assertEquals(null, fixture.files.restoreFromTrash(trashed), "multi-item wrapper must not be restored destructively")
        assertEquals("victim", fixture.read(trashed))
        assertEquals("sibling", fixture.read(entry / "item" / "sibling.md"))
    }

    @Test
    fun moveToTrash_rejectsRootNotebookAndTrashAncestors() = runTest {
        val fixture = fileFixture()

        assertEquals(null, fixture.files.moveToTrash("/".toPath()), "filesystem root must not be trashable")
        assertEquals(null, fixture.files.moveToTrash("/Notebook".toPath()), "notebook root must not be trashable")
        assertEquals(null, fixture.files.moveToTrash(fixture.files.getTrashPath()), "trash root must not be trashable")
        assertTrue(fixture.fs.exists("/Notebook".toPath()), "notebook must survive")
    }

    @Test
    fun copyAndMove_failOnExistingDestinationAndSelf() = runTest {
        val fixture = fileFixture()
        val source = fixture.write("source.md", "source bytes")
        val existing = fixture.write("existing.md", "existing bytes")

        assertFalse(fixture.files.copyFile(source, existing), "copy onto existing must fail")
        assertFalse(fixture.files.moveFile(source, existing), "move onto existing must fail")
        assertFalse(fixture.files.copyFile(source, source), "self-copy must fail")
        assertFalse(fixture.files.moveFile(source, source), "self-move must fail")
        assertEquals("existing bytes", fixture.read(existing), "destination bytes must be preserved")
        assertEquals("source bytes", fixture.read(source), "source bytes must be preserved")

        val free = "/Notebook/free.md".toPath()
        assertTrue(fixture.files.copyFile(source, free), "copy to free destination must succeed")
        assertEquals("source bytes", fixture.read(free))
        assertEquals("source bytes", fixture.read(source), "copy must keep the source")
    }

    private fun fileFixture(): FileFixture {
        val fs = FakeFileSystem()
        fs.createDirectories("/Notebook".toPath())
        val settings = InMemorySettingsRepository()
        return FileFixture(fs, FileRepository.createForTesting(settingsRepository = settings, fileSystem = fs))
    }

    private class FileFixture(
        val fs: FakeFileSystem,
        val files: FileRepository,
    ) {
        fun write(name: String, content: String): Path {
            val path = "/Notebook".toPath() / name
            fs.write(path) { writeUtf8(content) }
            return path
        }

        fun read(path: Path): String = fs.read(path) { readUtf8() }
    }

    @Test
    fun decodeUtf8Preview_trimsIncompleteTrailingSequence() {
        val emoji = "\uD83D\uDE00" // 4-byte UTF-8
        val bytes = ("a".repeat(1498) + emoji).encodeToByteArray()
        val truncated = bytes.copyOf(1500) // cuts the emoji mid-sequence

        val decoded = decodeUtf8Preview(truncated, truncated = true)

        assertFalse(decoded.contains('\uFFFD'), "preview must not contain replacement characters")
        assertTrue(decoded.endsWith("a"))
    }

    @Test
    fun decodeUtf8Preview_untruncatedDecodesEverything() {
        val text = "hello \u4E16\u754C"
        assertEquals(text, decodeUtf8Preview(text.encodeToByteArray(), truncated = false))
    }

    @Test
    fun getFileInfo_multibyteAcrossPreviewBoundaryHasNoReplacementChar() = runTest {
        val fixture = fileFixture()
        val emoji = "\uD83D\uDE00"
        val content = "x".repeat(1498) + emoji + "y".repeat(50)
        val path = fixture.write("big.md", content)

        val info = fixture.files.getFileInfo(path)

        assertNotNull(info)
        val preview = assertNotNull(info.preview)
        assertFalse(preview.contains('\uFFFD'), "file preview must not contain replacement characters")
    }

    @Test
    fun getFileInfo_dotfileHasNoExtension() = runTest {
        val fixture = fileFixture()
        val path = fixture.write(".env", "SECRET=1")

        val info = fixture.files.getFileInfo(path)

        assertNotNull(info)
        assertEquals("", info.extension)
    }

    @Test
    fun copyFile_missingSourceCreatesNoDestination() = runTest {
        val fixture = fileFixture()
        val source = "/Notebook/ghost.md".toPath()
        val destination = "/Notebook/copy.md".toPath()

        val result = fixture.files.copyFile(source, destination)

        assertFalse(result, "copying a missing source must fail")
        assertFalse(fixture.fs.exists(destination), "no empty destination may appear")
    }

    @Test
    fun deleteTrashEntry_malformedWrapperWithExtraSiblingIsRejected() = runTest {
        val fixture = fileFixture()
        val path = fixture.write("note.md", "content")
        val trashed = fixture.files.moveToTrash(path)
        assertNotNull(trashed)
        val entry = trashed.parent!!.parent!!  // trash/<uuid>
        // Crash leftover/attacker file at the wrapper root — anything unverified must
        // reject destructive cleanup rather than be recursively wiped.
        fixture.fs.write(entry / "precious.txt") { writeUtf8("do not delete") }

        val result = fixture.files.deleteTrashEntry(trashed)

        assertFalse(result, "malformed wrapper must reject deletion")
        assertTrue(fixture.fs.exists(entry / "precious.txt"), "unverified sibling must survive")
        assertTrue(fixture.fs.exists(trashed), "trashed note must survive")
    }

}
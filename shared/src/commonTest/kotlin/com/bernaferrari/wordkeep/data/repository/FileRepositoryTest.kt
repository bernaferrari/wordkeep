package com.bernaferrari.wordkeep.data.repository

import com.bernaferrari.wordkeep.test.InMemorySettingsRepository
import kotlinx.coroutines.test.runTest
import okio.Path
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class FileRepositoryTest {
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

        assertTrue(fixture.files.deleteFile(firstTrash))
        assertFalse(fixture.fs.exists(firstTrash))
        assertTrue(fixture.fs.exists(secondTrash))

        assertTrue(fixture.files.emptyTrash())
        assertEquals(emptyList(), fixture.files.listTrash())
        assertFalse(fixture.fs.exists(secondTrash))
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
}

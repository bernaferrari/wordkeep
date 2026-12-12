package com.bernaferrari.wordkeep.util

import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class NoteArchiveJvmTest {
    private fun unzip(bytes: ByteArray): Map<String, ByteArray> {
        val entries = mutableMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                entries[entry.name] = zip.readBytes()
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
        return entries
    }

    @Test
    fun renamedNoteExportsOldAndNewImagesWithTheirOriginalPaths() {
        val fs = FakeFileSystem()
        val note = "/notes/holiday.md".toPath()
        val current = "/notes/holiday_assets".toPath()
        val former = "/notes/trip (2)_assets".toPath()
        fs.createDirectories(current)
        fs.createDirectories(former)
        fs.write(note) { writeUtf8("![old](./trip (2)_assets/a.png) ![new](./holiday_assets/b.png)") }
        fs.write(former / "a.png") { writeByte(1) }
        fs.write(former / "unrelated.png") { writeByte(3) }
        fs.write(current / "private.txt") { writeByte(4) }
        fs.write(current / "unused.png") { writeByte(5) }
        fs.write(current / "b.png") { writeByte(2) }

        val entries = unzip(noteArchiveBytes(note, fs))
        assertEquals(setOf("holiday.md", "trip (2)_assets/a.png", "holiday_assets/b.png"), entries.keys)
        assertContentEquals(byteArrayOf(1), entries["trip (2)_assets/a.png"])
    }

    @Test
    fun noteArchiveBytes_containsExactNoteAndNestedAssetBytes() {
        val fs = FakeFileSystem()
        fs.createDirectories("/notes/doc_assets/nested".toPath())
        fs.write("/notes/doc.md".toPath()) { writeUtf8("![](doc_assets/img.png) ![](doc_assets/nested/deep.png)") }
        fs.write("/notes/doc_assets/img.png".toPath()) { write(byteArrayOf(1, 2, 3)) }
        fs.write("/notes/doc_assets/nested/deep.png".toPath()) { write(byteArrayOf(4, 5, 6)) }

        val entries = unzip(noteArchiveBytes("/notes/doc.md".toPath(), fs))

        assertEquals("![](doc_assets/img.png) ![](doc_assets/nested/deep.png)", entries["doc.md"]?.decodeToString())
        assertContentEquals(byteArrayOf(1, 2, 3), entries["doc_assets/img.png"])
        assertContentEquals(byteArrayOf(4, 5, 6), entries["doc_assets/nested/deep.png"],
            "nested assets must keep their relative paths")
    }

    @Test
    fun noteArchiveBytes_missingNoteThrows() {
        val fs = FakeFileSystem()
        fs.createDirectories("/notes/doc_assets".toPath())

        val result = runCatching { noteArchiveBytes("/notes/missing.md".toPath(), fs) }

        assertTrue(result.isFailure, "a missing required note must fail the export")
    }

    @Test
    fun uniqueExportDirName_neverRepeatsAcrossCalls() {
        val names = (1..50).map { uniqueExportDirName() }.toSet()
        assertEquals(50, names.size, "every export request must get its own directory")
    }

    @Test
    fun sameNameSnapshotsStayIsolatedAcrossRequests() {
        // Two exports of the same file name at different times produce independent
        // byte snapshots — editing the note in between must not retroactively change
        // the first export's bytes.
        val fs = FakeFileSystem()
        fs.createDirectories("/notes".toPath())
        fs.write("/notes/doc.md".toPath()) { writeUtf8("version one") }

        val first = noteArchiveBytes("/notes/doc.md".toPath(), fs)
        fs.write("/notes/doc.md".toPath()) { writeUtf8("version two") }
        val second = noteArchiveBytes("/notes/doc.md".toPath(), fs)

        assertEquals("version one", unzip(first)["doc.md"]?.decodeToString())
        assertEquals("version two", unzip(second)["doc.md"]?.decodeToString())
        assertNotEquals(first.toList(), second.toList())
    }
}

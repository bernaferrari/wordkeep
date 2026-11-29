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
    fun noteArchiveBytes_containsExactNoteAndNestedAssetBytes() {
        val fs = FakeFileSystem()
        fs.createDirectories("/notes/doc_assets/nested".toPath())
        fs.write("/notes/doc.md".toPath()) { writeUtf8("# hello") }
        fs.write("/notes/doc_assets/img.png".toPath()) { write(byteArrayOf(1, 2, 3)) }
        fs.write("/notes/doc_assets/nested/deep.png".toPath()) { write(byteArrayOf(4, 5, 6)) }

        val entries = unzip(noteArchiveBytes("/notes/doc.md".toPath(), "/notes/doc_assets".toPath(), fs))

        assertEquals("# hello", entries["doc.md"]?.decodeToString())
        assertContentEquals(byteArrayOf(1, 2, 3), entries["doc_assets/img.png"])
        assertContentEquals(byteArrayOf(4, 5, 6), entries["doc_assets/nested/deep.png"],
            "nested assets must keep their relative paths")
    }

    @Test
    fun noteArchiveBytes_missingNoteThrows() {
        val fs = FakeFileSystem()
        fs.createDirectories("/notes/doc_assets".toPath())

        val result = runCatching { noteArchiveBytes("/notes/missing.md".toPath(), "/notes/doc_assets".toPath(), fs) }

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

        val first = noteArchiveBytes("/notes/doc.md".toPath(), "/notes/doc_assets".toPath(), fs)
        fs.write("/notes/doc.md".toPath()) { writeUtf8("version two") }
        val second = noteArchiveBytes("/notes/doc.md".toPath(), "/notes/doc_assets".toPath(), fs)

        assertEquals("version one", unzip(first)["doc.md"]?.decodeToString())
        assertEquals("version two", unzip(second)["doc.md"]?.decodeToString())
        assertNotEquals(first.toList(), second.toList())
    }
}

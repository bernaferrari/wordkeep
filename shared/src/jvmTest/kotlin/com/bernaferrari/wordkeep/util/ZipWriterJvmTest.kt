package com.bernaferrari.wordkeep.util

import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class ZipWriterJvmTest {
    @Test
    fun write_createsValidZipWithExactUtf8EmptyBinaryAndNonAsciiEntries() {
        val fs = FakeFileSystem()
        fs.createDirectories("/zip".toPath())
        val outputPath = "/zip/archive.zip".toPath()
        val noteBytes = "# Título\nhello café\n".encodeToByteArray()
        val emptyBytes = ByteArray(0)
        val pngBytes = ByteArray(16 * 1024) { (it * 31 % 251).toByte() }
        val nonAsciiBytes = "résumé content — café".encodeToByteArray()

        ZipWriter(outputPath, fs).apply {
            addData("notes/note.md", noteBytes, modificationTime = 1_700_000_000_000L)
            addData("empty.txt", emptyBytes, modificationTime = 1_700_000_000_000L)
            addData("attachments/image.png", pngBytes, modificationTime = 1_700_000_000_000L)
            addData("café/résumé.md", nonAsciiBytes, modificationTime = 1_700_000_000_000L)
            write()
        }

        val zipBytes = fs.read(outputPath) { readByteArray() }
        val entries = linkedMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { input ->
            while (true) {
                val entry = input.nextEntry ?: break
                entries[entry.name] = input.readBytes()
                input.closeEntry()
            }
        }

        assertEquals(
            listOf("notes/note.md", "empty.txt", "attachments/image.png", "café/résumé.md"),
            entries.keys.toList(),
        )
        assertContentEquals(noteBytes, entries.getValue("notes/note.md"))
        assertContentEquals(emptyBytes, entries.getValue("empty.txt"))
        assertContentEquals(pngBytes, entries.getValue("attachments/image.png"))
        assertContentEquals(nonAsciiBytes, entries.getValue("café/résumé.md"))
    }
    @Test
    fun toByteArray_createsValidZipInMemoryWithoutWritingToDisk() {
        val fs = FakeFileSystem()
        val markdown = "# In memory".encodeToByteArray()
        val binary = ByteArray(1_024) { (it % 127).toByte() }

        val zipBytes = ZipWriter(outputPath = null, fileSystem = fs).apply {
            addData("note.md", markdown, modificationTime = 1_700_000_000_000L)
            addData("assets/blob.bin", binary, modificationTime = 1_700_000_000_000L)
        }.toByteArray()

        val entries = linkedMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { input ->
            while (true) {
                val entry = input.nextEntry ?: break
                entries[entry.name] = input.readBytes()
                input.closeEntry()
            }
        }

        assertEquals(listOf("note.md", "assets/blob.bin"), entries.keys.toList())
        assertContentEquals(markdown, entries.getValue("note.md"))
        assertContentEquals(binary, entries.getValue("assets/blob.bin"))
        assertFalse(fs.exists("/note.md".toPath()))
        assertFalse(fs.exists("/archive.zip".toPath()))
    }

    @Test
    fun addFile_ignoresDirectoriesGracefully() {
        val fs = FakeFileSystem()
        fs.createDirectories("/data/folder".toPath())
        fs.write("/data/file.txt".toPath()) { writeUtf8("content") }

        val zipBytes = ZipWriter(outputPath = null, fileSystem = fs).apply {
            addFile("folder", "/data/folder".toPath())
            addFile("file.txt", "/data/file.txt".toPath())
        }.toByteArray()

        val names = mutableListOf<String>()
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { input ->
            while (true) {
                val entry = input.nextEntry ?: break
                names += entry.name
                input.closeEntry()
            }
        }
        assertEquals(listOf("file.txt"), names)
    }

    @Test
    fun addDirectory_trailingSlashBasePathProducesCleanEntryNames() {
        val fs = FakeFileSystem()
        fs.createDirectories("/data/assets".toPath())
        fs.write("/data/assets/img.png".toPath()) { write(byteArrayOf(1)) }

        val zipBytes = ZipWriter(outputPath = null, fileSystem = fs).apply {
            addDirectory("note_assets/", "/data/assets".toPath())
        }.toByteArray()

        val names = mutableListOf<String>()
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { input ->
            while (true) {
                val entry = input.nextEntry ?: break
                names += entry.name
                input.closeEntry()
            }
        }
        assertEquals(listOf("note_assets/img.png"), names)
        assertFalse(names.any { "//" in it })
    }
}

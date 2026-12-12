package com.bernaferrari.wordkeep.util

import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipInputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class JdkZipStreamingTest {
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
    fun renamedNoteIncludesOnlyReferencedImagesFromItsFormerFolder() {
        val root = Files.createTempDirectory("renamed-note").toFile()
        try {
            val old = File(root, "trip_assets").apply { mkdirs() }
            File(old, "image.png").writeBytes(byteArrayOf(42))
            File(old, "other.png").writeBytes(byteArrayOf(24))
            val note = File(root, "holiday.md").apply { writeText("![photo](./trip_assets/image.png)") }
            val output = java.io.ByteArrayOutputStream()
            JdkZipStreaming.writeNoteArchive(note, output)
            val entries = unzip(output.toByteArray())
            assertEquals(setOf("holiday.md", "trip_assets/image.png"), entries.keys)
            assertContentEquals(byteArrayOf(42), entries["trip_assets/image.png"])
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun symlinkEscapeAndNestedFiles_exactNamesAndBytesNoOutsideEntries() {
        val root = Files.createTempDirectory("ziptest").toFile()
        try {
            val notes = File(root, "notes").apply { mkdirs() }
            val assets = File(notes, "doc_assets").apply { mkdirs() }
            val nested = File(assets, "nested").apply { mkdirs() }
            // Private data outside the assets tree, symlinked from inside it.
            val privateDir = File(root, "private-data").apply { mkdirs() }
            File(privateDir, "secret.txt").writeText("must never export")
            val markdown = "![](doc_assets/img.png) ![](doc_assets/nested/deep.png) " +
                "![](doc_assets/linked.png) ![](doc_assets/escape/secret.png)"
            File(notes, "doc.md").writeText(markdown)
            File(assets, "private.txt").writeText("private")
            File(assets, "unused.png").writeText("unused")
            File(privateDir, "secret.png").writeText("private")
            File(nested, "deep.png").writeBytes(byteArrayOf(4, 5, 6))
            File(assets, "img.png").writeBytes(byteArrayOf(1, 2, 3))
            Files.createSymbolicLink(File(assets, "escape").toPath(), privateDir.toPath())
            Files.createSymbolicLink(File(assets, "linked.png").toPath(), File(nested, "deep.png").toPath())

            val out = java.io.ByteArrayOutputStream()
            JdkZipStreaming.writeNoteArchive(File(notes, "doc.md"), out)
            val entries = unzip(out.toByteArray())

            assertEquals(setOf("doc.md", "doc_assets/img.png", "doc_assets/nested/deep.png"), entries.keys)
            assertEquals(markdown, entries["doc.md"]?.decodeToString())
            assertContentEquals(byteArrayOf(1, 2, 3), entries["doc_assets/img.png"])
            assertContentEquals(byteArrayOf(4, 5, 6), entries["doc_assets/nested/deep.png"])
            assertFalse(entries.keys.any { "escape" in it || "secret" in it || "linked" in it },
                "symlinked entries must never leak into the archive: ${entries.keys}")
            assertFalse(entries.keys.any { it.contains("..") || it.startsWith("/") },
                "entry names must be lexical relatives: ${entries.keys}")
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun missingNoteThrows() {
        val root = Files.createTempDirectory("ziptest").toFile()
        try {
            val result = runCatching {
                JdkZipStreaming.writeNoteArchive(
                    File(root, "missing.md"),
                    java.io.ByteArrayOutputStream(),
                )
            }
            assertTrue(result.isFailure)
        } finally {
            root.deleteRecursively()
        }
    }
}

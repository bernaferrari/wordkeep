package com.bernaferrari.wordkeep.domain.service

import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class ImageAssetManagerTest {
    @Test
    fun onlyManagedImageReferencesAreEligibleForSharing() {
        val markdown = """
            ![](./trip_assets/sub/photo%201.jpg)
            ![](trip_assets/../other_assets/leak.jpg)
            ![](trip_assets/%2E%2E/other_assets/leak.jpg)
            ![](trip_assets/private.txt)
            ![](/private_assets/image.png)
            ![](https://example.org/trip_assets/remote.png)
        """.trimIndent()
        assertEquals(setOf("trip_assets/sub/photo 1.jpg".toPath()), referencedAssetPaths(markdown))
    }

    @Test
    fun renamedNoteListsOnlyItsLinkedImagesFromFormerFolders() = runTest {
        val fs = FakeFileSystem()
        val manager = ImageAssetManager.createForTesting(fs)
        val old = "/notes/trip.md".toPath()
        val current = "/notes/holiday.md".toPath()
        val ref = manager.addImage(old, byteArrayOf(42), "photo.png")!!
        manager.addImage(old, byteArrayOf(24), "private.png")
        val content = "![Photo]($ref)"
        fs.write(current) { writeUtf8(content) }
        val photo = (old.parent!! / ref).normalized()
        assertEquals(listOf(photo), manager.listAssets(current, content).map { it.path })
        assertTrue(manager.deleteUnusedAssets(current, setOf(photo)).isEmpty())
        assertTrue(fs.exists(photo))
    }

    @Test
    fun cleanupPreservesImagesSharedByTwoNotes() = runTest {
        val fs = FakeFileSystem()
        val manager = ImageAssetManager.createForTesting(fs)
        val first = "/notes/trip.md".toPath()
        val second = "/notes/trip.markdown".toPath()
        val ref = manager.addImage(first, byteArrayOf(42), "photo.png")!!
        fs.write(first) { writeUtf8("![Photo]($ref)") }
        fs.write(second) { writeUtf8("Another note") }
        val photo = (first.parent!! / ref).normalized()

        assertTrue(manager.findOrphanedAssets(second, "Another note").isEmpty())
        assertTrue(manager.deleteUnusedAssets(second, setOf(photo)).isEmpty())
        assertContentEquals(byteArrayOf(42), fs.read(photo) { readByteArray() })
    }

    @Test
    fun addImage_sameNameCollisionCreatesUniqueFilesWithoutOverwriting() = runTest {
        val fs = FakeFileSystem()
        val manager = ImageAssetManager.createForTesting(fs)
        val notePath = "/notes/note.md".toPath()
        val firstBytes = byteArrayOf(1, 2, 3)
        val secondBytes = byteArrayOf(4, 5, 6)

        val firstReference = manager.addImage(notePath, firstBytes, "same.png")
        val secondReference = manager.addImage(notePath, secondBytes, "same.png")

        assertNotEquals(firstReference, secondReference)
        val assetsPath = manager.getAssetsFolderPath(notePath)
        val firstPath = assetsPath / firstReference!!.substringAfterLast('/')
        val secondPath = assetsPath / secondReference!!.substringAfterLast('/')
        assertContentEquals(firstBytes, fs.read(firstPath) { readByteArray() })
        assertContentEquals(secondBytes, fs.read(secondPath) { readByteArray() })
    }

    @Test
    fun addImage_sanitizesPathTraversalInFilenameAndExtension() = runTest {
        val fs = FakeFileSystem()
        val manager = ImageAssetManager.createForTesting(fs)
        val notePath = "/notes/note.md".toPath()

        val reference = manager.addImage(notePath, byteArrayOf(1), "../../evil.png/..")

        assertTrue(reference!!.startsWith("./note_assets/"))
        val fileName = reference.substringAfterLast('/')
        assertFalse(".." in fileName)
        assertTrue(fileName.endsWith(".jpg"))
        val assetsPath = manager.getAssetsFolderPath(notePath)
        assertTrue(fs.exists(assetsPath / fileName))
        assertFalse(fs.exists("/evil.png".toPath()))
    }

    @Test
    fun findOrphanedAssets_matchesExactFileNameWithoutSubstringFalseNegatives() = runTest {
        val fs = FakeFileSystem()
        val manager = ImageAssetManager.createForTesting(fs)
        val notePath = "/notes/note.md".toPath()
        val assetsPath = manager.getAssetsFolderPath(notePath)
        fs.createDirectories(assetsPath)
        fs.write(assetsPath / "img.png") { write(byteArrayOf(1)) }
        fs.write(assetsPath / "my_img.png") { write(byteArrayOf(2)) }

        val orphaned = manager.findOrphanedAssets(
            notePath,
            "![used](./note_assets/my_img.png?v=1)",
        )

        assertEquals(listOf("img.png"), orphaned.map { it.name })
    }

    @Test
    fun hasAssetsFolder_returnsFalseWhenMissingOrRegularFile() = runTest {
        val fs = FakeFileSystem()
        val manager = ImageAssetManager.createForTesting(fs)
        val notePath = "/notes/note.md".toPath()
        val assetsPath = manager.getAssetsFolderPath(notePath)

        assertFalse(manager.hasAssetsFolder(notePath))

        fs.createDirectories(assetsPath.parent!!)
        fs.write(assetsPath) { writeUtf8("not a directory") }
        assertFalse(manager.hasAssetsFolder(notePath))

        fs.delete(assetsPath)
        fs.createDirectory(assetsPath)
        assertTrue(manager.hasAssetsFolder(notePath))
    }

    @Test
    fun findOrphanedAssets_preservesTitledAngleBracketAndEncodedReferences() = runTest {
        val fs = FakeFileSystem()
        val manager = ImageAssetManager.createForTesting(fs)
        val notePath = "/notes/note.md".toPath()
        val assetsPath = manager.getAssetsFolderPath(notePath)
        fs.createDirectories(assetsPath)
        fs.write(assetsPath / "img.png") { write(byteArrayOf(1)) }
        fs.write(assetsPath / "my photo.png") { write(byteArrayOf(2)) }
        fs.write(assetsPath / "encoded img.png") { write(byteArrayOf(3)) }
        fs.write(assetsPath / "orphan.png") { write(byteArrayOf(4)) }

        val content = """
            ![alt](./note_assets/img.png "Caption")
            ![alt](<./note_assets/my photo.png>)
            ![enc](./note_assets/encoded%20img.png)
        """.trimIndent()

        val orphaned = manager.findOrphanedAssets(notePath, content)

        assertEquals(listOf("orphan.png"), orphaned.map { it.name })
    }

    @Test
    fun listAssetsAndSize_ignoreSubdirectories() = runTest {
        val fs = FakeFileSystem()
        val manager = ImageAssetManager.createForTesting(fs)
        val notePath = "/notes/note.md".toPath()
        val assetsPath = manager.getAssetsFolderPath(notePath)
        fs.createDirectories(assetsPath / "nested.png".toPath().parent!!)
        fs.createDirectories(assetsPath / "weird.jpg")
        fs.write(assetsPath / "real.png") { write(byteArrayOf(1, 2, 3)) }

        val assets = manager.listAssets(notePath)

        assertEquals(listOf("real.png"), assets.map { it.name })
        assertEquals(3L, manager.getAssetsSize(notePath))
    }

    @Test
    fun getAssetsFolderPath_dotfileDoesNotCollideWithNormalFile() {
        val manager = ImageAssetManager()
        val dotfile = manager.getAssetsFolderPath("/notes/.env".toPath())
        val normal = manager.getAssetsFolderPath("/notes/env.md".toPath())

        assertNotEquals(dotfile, normal)
        assertEquals(".env_assets", dotfile.name)
        assertEquals("env_assets", normal.name)
        assertEquals("note_assets", manager.getAssetsFolderPath("/notes/note.md".toPath()).name)
    }

    @Test
    fun extractImageReferences_referenceStyleAndEscapedParentheses() {
        val content = """
            ![alt][hero]
            [hero]: ./doc_assets/ref%20image.png
            ![inline](./doc_assets/img\(1\).png)
        """.trimIndent()
        val refs = extractImageReferences(content)
        assertTrue(refs.any { "ref%20image.png" in it }, "reference-style target must be found: $refs")
        assertTrue(refs.any { "img(1).png" in it }, "escaped parentheses must be unescaped: $refs")
    }

    @Test
    fun exactFilenameToken_distinguishesImgFromMyImg() {
        val manager = ImageAssetManager.createForTesting(FakeFileSystem())
        assertTrue(manager.containsExactFilenameToken("see (img.png) here", "img.png"))
        assertTrue(manager.containsExactFilenameToken("![x](./doc_assets/img.png)", "img.png"))
        assertFalse(manager.containsExactFilenameToken("![x](./doc_assets/my_img.png)", "img.png"))
        assertFalse(manager.containsExactFilenameToken("backup: img.png.bak", "img.png"))
    }

    @Test
    fun findOrphanedAssets_plainTextMentionProtectsAsset() = runTest {
        val fs = FakeFileSystem()
        val manager = ImageAssetManager.createForTesting(fs)
        val mdPath = "/notes/doc.md".toPath()
        fs.createDirectories("/notes/doc_assets".toPath())
        fs.write("/notes/doc_assets/photo.jpg".toPath()) { writeUtf8("img") }
        val content = "this note uses photo.jpg in plain text"

        val orphans = manager.findOrphanedAssets(mdPath, content)

        assertTrue(orphans.isEmpty(), "exact-token mention must protect the asset: $orphans")
    }

    @Test
    fun deleteUnusedAssets_unreadableNoteAbortsDeletion() = runTest {
        val fs = FakeFileSystem()
        val manager = ImageAssetManager.createForTesting(fs)
        val mdPath = "/notes/missing.md".toPath()
        fs.createDirectories("/notes/missing_assets".toPath())
        val assetPath = "/notes/missing_assets/photo.jpg".toPath()
        fs.write(assetPath) { writeUtf8("img") }

        val result = runCatching { manager.deleteUnusedAssets(mdPath, setOf(assetPath)) }

        assertTrue(result.isFailure, "unreadable note must abort the batch")
        assertTrue(fs.exists(assetPath), "nothing may be deleted")
    }

    @Test
    fun deleteUnusedAssets_referenceAddedAfterDiscoveryProtectsSelectedAsset() = runTest {
        val fs = FakeFileSystem()
        val manager = ImageAssetManager.createForTesting(fs)
        val mdPath = "/notes/doc.md".toPath()
        fs.createDirectories("/notes/doc_assets".toPath())
        val assetPath = "/notes/doc_assets/photo.jpg".toPath()
        fs.write(assetPath) { writeUtf8("img") }
        fs.write(mdPath) { writeUtf8("![x](./doc_assets/photo.jpg)") }

        val deleted = manager.deleteUnusedAssets(mdPath, setOf(assetPath))

        assertTrue(deleted.isEmpty(), "now-used selected asset must survive")
        assertTrue(fs.exists(assetPath))
    }

    @Test
    fun deleteUnusedAssets_selectedUnusedRemovedUnselectedUnusedStays() = runTest {
        val fs = FakeFileSystem()
        val manager = ImageAssetManager.createForTesting(fs)
        val mdPath = "/notes/doc.md".toPath()
        fs.createDirectories("/notes/doc_assets".toPath())
        val selected = "/notes/doc_assets/one.jpg".toPath()
        val unselected = "/notes/doc_assets/two.jpg".toPath()
        fs.write(selected) { writeUtf8("1") }
        fs.write(unselected) { writeUtf8("2") }
        fs.write(mdPath) { writeUtf8("no images here") }

        val deleted = manager.deleteUnusedAssets(mdPath, setOf(selected))

        assertEquals(setOf(selected), deleted)
        assertFalse(fs.exists(selected), "selected unused asset must be deleted")
        assertTrue(fs.exists(unselected), "unselected unused asset must never be touched")
    }

    @Test
    fun deleteUnusedAssets_neverTouchesFilesOutsideAssetsDir() = runTest {
        val fs = FakeFileSystem()
        val manager = ImageAssetManager.createForTesting(fs)
        val mdPath = "/notes/doc.md".toPath()
        fs.createDirectories("/notes/doc_assets".toPath())
        val outside = "/notes/other.jpg".toPath()
        fs.write(outside) { writeUtf8("x") }
        fs.write(mdPath) { writeUtf8("nothing") }

        val deleted = manager.deleteUnusedAssets(mdPath, setOf(outside))

        assertTrue(deleted.isEmpty())
        assertTrue(fs.exists(outside), "paths outside the assets dir must be rejected")
    }

    @Test
    fun percentDecodeAndScanSurface_mixedUnicodeLiteralAndEncodedSpaces() {
        // Multi-byte unicode must survive decoding unsplit; literals stay untouched.
        val decoded = percentDecode("./doc_assets/caf%C3%A9 photo.png")
        kotlin.test.assertEquals("./doc_assets/café photo.png", decoded)
        kotlin.test.assertEquals("literal ünïcode %zz intact", percentDecode("literal ünïcode %zz intact"))
    }

    @Test
    fun extractImageReferences_angleBracketAndReferenceDefinitions() {
        val content = """
            ![a](<./doc_assets/my photo.png> "caption")
            ![b][ref]
            [ref]: ./doc_assets/reference.png
        """.trimIndent()
        val refs = extractImageReferences(content)
        assertTrue(refs.any { "my photo.png" in it }, "angle-bracketed target with space: $refs")
        assertTrue(refs.any { "reference.png" in it }, "reference definition target: $refs")
    }
}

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
}

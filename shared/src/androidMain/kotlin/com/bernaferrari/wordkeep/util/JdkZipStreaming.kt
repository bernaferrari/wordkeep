package com.bernaferrari.wordkeep.util

import java.io.File
import com.bernaferrari.wordkeep.domain.service.referencedAssetPaths
import java.io.OutputStream
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path as NioPath
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Pure JDK streaming zip writer for a markdown file plus its assets directory.
 *
 * Never follows symlinks (neither the assets root nor any entry), so no file outside the
 * assets tree can leak into the archive and symlink cycles are impossible. Traversal
 * failures propagate — a partially-readable tree must fail the export, not silently
 * produce an incomplete zip. Entry names are computed lexically via [NioPath.relativize],
 * never canonicalized, so no `../` segments can appear.
 */
internal object JdkZipStreaming {
    fun writeNoteArchive(markdownFile: File, assetsFolder: File, output: OutputStream) {
        require(markdownFile.isFile && !Files.isSymbolicLink(markdownFile.toPath())) {
            "Cannot export missing or non-file note: $markdownFile"
        }
        ZipOutputStream(output.buffered()).use { zipOut ->
            zipOut.putNextEntry(ZipEntry(markdownFile.name))
            val noteBytes = markdownFile.readBytes()
            zipOut.write(noteBytes)
            zipOut.closeEntry()

            for (relative in referencedAssetPaths(noteBytes.decodeToString())) {
                if (relative.segments.first() == assetsFolder.name) continue
                val image = markdownFile.toPath().resolveSibling(relative.toString())
                if (Files.isSymbolicLink(image.parent) || Files.isSymbolicLink(image)) continue
                zipOut.putNextEntry(ZipEntry(relative.toString()))
                Files.newInputStream(image).use { it.copyTo(zipOut) }
                zipOut.closeEntry()
            }

            val root = assetsFolder.toPath()
            // Symlinked or missing assets root contributes nothing — but a root that
            // exists as a non-directory is an error, not an empty export.
            if (Files.isSymbolicLink(root)) return
            if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) return
            require(Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) {
                "Assets path is not a directory: $assetsFolder"
            }

            val assetsDirName = assetsFolder.name
            Files.walkFileTree(root, object : SimpleFileVisitor<NioPath>() {
                override fun visitFile(file: NioPath, attrs: BasicFileAttributes): FileVisitResult {
                    // attrs are read with NOFOLLOW_LINKS by default — symlinked files
                    // report isRegularFile=false and are skipped here.
                    if (!attrs.isRegularFile) return FileVisitResult.CONTINUE
                    val relative = root.relativize(file).joinToString("/")
                    zipOut.putNextEntry(ZipEntry("$assetsDirName/$relative"))
                    Files.newInputStream(file).use { it.copyTo(zipOut) }
                    zipOut.closeEntry()
                    return FileVisitResult.CONTINUE
                }

                override fun preVisitDirectory(dir: NioPath, attrs: BasicFileAttributes): FileVisitResult {
                    // Symlinked directories are never entered (attrs use NOFOLLOW_LINKS).
                    return if (dir == root || attrs.isDirectory) FileVisitResult.CONTINUE else FileVisitResult.SKIP_SUBTREE
                }

                override fun visitFileFailed(file: NioPath, exc: java.io.IOException): FileVisitResult {
                    // An unreadable entry must fail the whole export — never zip around it.
                    throw exc
                }
            })
        }
    }
}

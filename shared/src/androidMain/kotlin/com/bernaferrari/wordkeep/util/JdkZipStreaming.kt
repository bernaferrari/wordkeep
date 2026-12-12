package com.bernaferrari.wordkeep.util

import java.io.File
import com.bernaferrari.wordkeep.domain.service.referencedAssetPaths
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.attribute.BasicFileAttributes
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Stream only referenced images, without following symlinks. */
internal object JdkZipStreaming {
    fun writeNoteArchive(markdownFile: File, output: OutputStream) {
        require(markdownFile.isFile && !Files.isSymbolicLink(markdownFile.toPath())) {
            "Cannot export missing or non-file note: $markdownFile"
        }
        ZipOutputStream(output.buffered()).use { zipOut ->
            zipOut.putNextEntry(ZipEntry(markdownFile.name))
            val noteBytes = markdownFile.readBytes()
            zipOut.write(noteBytes)
            zipOut.closeEntry()

            val parent = requireNotNull(markdownFile.absoluteFile.parentFile).toPath()
            for (relative in referencedAssetPaths(noteBytes.decodeToString())) {
                var directory = parent
                val safe = relative.segments.dropLast(1).all { segment ->
                    directory = directory.resolve(segment)
                    !Files.isSymbolicLink(directory)
                }
                if (!safe) continue
                val image = directory.resolve(relative.name)
                val attrs = Files.readAttributes(image, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
                if (!attrs.isRegularFile) continue
                zipOut.putNextEntry(ZipEntry(relative.toString()))
                Files.newInputStream(image).use { it.copyTo(zipOut) }
                zipOut.closeEntry()
            }
        }
    }
}

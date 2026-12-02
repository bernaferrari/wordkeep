package com.bernaferrari.wordkeep.util

import com.bernaferrari.wordkeep.domain.service.referencedAssetPaths
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import kotlin.random.Random

/**
 * Allocate a unique directory name for one export request so concurrent or repeated
 * shares of the same note never overwrite each other's snapshot bytes.
 */
internal fun uniqueExportDirName(): String {
    val random = Random.nextLong().toULong().toString(16).padStart(16, '0')
    return "export-${nowMillis()}-$random"
}

/**
 * Build the zip bytes for a markdown note plus its assets folder.
 *
 * Strict on purpose: the required note read throws when missing, traversal I/O errors
 * propagate rather than producing an incomplete archive, and symlinks or non-regular
 * files are skipped so no data outside the assets tree leaks into the export.
 */
internal fun noteArchiveBytes(
    markdownPath: Path,
    assetsFolder: Path,
    fs: FileSystem = platformFileSystem,
): ByteArray {
    val writer = ZipWriter(outputPath = null, fileSystem = fs)
    // Required note: must be a regular, non-symlinked file — anything else fails the
    // export rather than degrading to a partial or substituted archive.
    val noteMetadata = fs.metadata(markdownPath)
    require(noteMetadata.isRegularFile && noteMetadata.symlinkTarget == null) {
        "Cannot export missing or non-regular note: $markdownPath"
    }
    val noteBytes = fs.read(markdownPath) { readByteArray() }
    writer.addData(markdownPath.name, noteBytes)

    val rootMetadata = fs.metadataOrNull(assetsFolder)
    if (rootMetadata != null && rootMetadata.symlinkTarget == null) {
        require(rootMetadata.isDirectory) { "Assets path is not a directory: $assetsFolder" }
        val base = assetsFolder.toString().replace('\\', '/').trimEnd('/')
        fs.listRecursively(assetsFolder).forEach { path ->
            // Listed entries use strict metadata: a vanished or unreadable entry is an
            // error, never a silently skipped file in a shipped archive.
            val metadata = fs.metadata(path)
            if (metadata.symlinkTarget != null || !metadata.isRegularFile) return@forEach
            val pathString = path.toString().replace('\\', '/')
            val relative = if (pathString.startsWith("$base/")) pathString.removePrefix("$base/") else path.name
            val entryBytes = fs.read(path) { readByteArray() }
            writer.addData("${assetsFolder.name}/$relative", entryBytes)
        }
    }
    val parent = markdownPath.parent ?: ".".toPath()
    for (relative in referencedAssetPaths(noteBytes.decodeToString())) {
        if (relative.segments.first() == assetsFolder.name) continue
        val image = parent / relative
        val directory = fs.metadata(image.parent!!)
        if (!directory.isDirectory || directory.symlinkTarget != null) continue
        val metadata = fs.metadata(image)
        if (metadata.isRegularFile && metadata.symlinkTarget == null) {
            writer.addData(relative.toString(), fs.read(image) { readByteArray() })
        }
    }
    return writer.toByteArray()
}

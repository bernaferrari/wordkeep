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

/** Include only the managed images referenced by this exact note snapshot. */
internal fun noteArchiveBytes(
    markdownPath: Path,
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

    val parent = markdownPath.parent ?: ".".toPath()
    for (relative in referencedAssetPaths(noteBytes.decodeToString())) {
        val image = resolveManagedImage(fs, parent, relative) ?: continue
        writer.addData(relative.toString(), fs.read(image) { readByteArray() })
    }
    return writer.toByteArray()
}

/** Check each directory before descending, including nested asset folders. */
internal fun resolveManagedImage(fs: FileSystem, parent: Path, relative: Path): Path? {
    var current = parent
    for (segment in relative.segments.dropLast(1)) {
        current = current / segment
        val directory = fs.metadata(current)
        if (!directory.isDirectory || directory.symlinkTarget != null) return null
    }
    val image = current / relative.name
    val metadata = fs.metadata(image)
    return image.takeIf { metadata.isRegularFile && metadata.symlinkTarget == null }
}

package com.bernaferrari.wordkeep.data.repository

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okio.FileSystem
import okio.Path

internal object noteFileMutations {
    private val mutex = Mutex()

    suspend fun <T> withLock(block: suspend () -> T): T = mutex.withLock {
        withPlatformNoteLock(block)
    }
}

internal expect suspend fun <T> withPlatformNoteLock(block: suspend () -> T): T

internal fun sanitizeSingleFileName(requestedName: String): String {
    val sanitized = requestedName
        .replace('/', '_')
        .replace('\\', '_')
        .replace(Regex("[\\u0000-\\u001F]"), "_")
        .trim()
    return if (sanitized.isBlank() || sanitized == "." || sanitized == "..") "Untitled" else sanitized
}

internal fun FileSystem.resolveUniquePath(
    parent: Path,
    requestedName: String,
    excludePath: Path? = null
): Path {
    val normalizedName = sanitizeSingleFileName(requestedName)
    val (baseName, extension) = splitBaseAndExtension(normalizedName)
    var index = 0

    while (true) {
        val candidateName = if (index == 0) {
            normalizedName
        } else {
            "$baseName ($index)$extension"
        }
        val candidatePath = parent / candidateName
        if (excludePath != null && candidatePath == excludePath) return candidatePath
        if (!exists(candidatePath)) return candidatePath
        index++
    }
}

internal fun zipArchiveNameFor(fileName: String): String {
    val sanitized = sanitizeSingleFileName(fileName)
    val (baseName, _) = splitBaseAndExtension(sanitized)
    return "$baseName.zip"
}

internal fun buildConflictCopyName(fileName: String): String {
    val (baseName, extension) = splitBaseAndExtension(fileName.trim().ifBlank { "Untitled" })
    return "$baseName (conflict)$extension"
}

private fun splitBaseAndExtension(fileName: String): Pair<String, String> {
    val dotIndex = fileName.lastIndexOf('.')
    if (dotIndex <= 0 || dotIndex == fileName.length - 1) {
        return fileName to ""
    }
    return fileName.substring(0, dotIndex) to fileName.substring(dotIndex)
}

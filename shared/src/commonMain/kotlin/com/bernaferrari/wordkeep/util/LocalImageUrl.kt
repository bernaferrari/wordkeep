package com.bernaferrari.wordkeep.util

import okio.Path

fun resolveImageUrl(
    imageUrl: String,
    markdownFilePath: Path
): String? {
    val trimmedUrl = imageUrl.trim()
    if (trimmedUrl.isBlank()) return null

    // Already absolute path or URL
    if (trimmedUrl.startsWith("http://") ||
        trimmedUrl.startsWith("https://") ||
        trimmedUrl.startsWith("file://") ||
        trimmedUrl.startsWith("content://") ||
        trimmedUrl.startsWith("/")
    ) {
        return trimmedUrl
    }

    // Resolve relative to markdown file's directory
    val parentDir = markdownFilePath.parent ?: return null

    return try {
        val resolved = parentDir.resolve(trimmedUrl)
        resolved.toString()
    } catch (_: Exception) {
        null
    }
}

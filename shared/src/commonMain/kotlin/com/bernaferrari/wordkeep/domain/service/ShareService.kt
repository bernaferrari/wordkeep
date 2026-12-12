package com.bernaferrari.wordkeep.domain.service

import okio.Path

interface ShareService {
    fun shareFile(path: Path, title: String? = null)
    fun shareFile(
        fileName: String,
        content: ByteArray,
        title: String? = null,
        mimeType: String = "text/plain"
    )

    fun shareText(text: String, title: String? = null)

    /**
     * Share a markdown file with its referenced images as a zip.
     * @param markdownPath Path to the markdown file
     * @param title Optional title for the share dialog
     */
    fun shareMarkdownWithAssets(markdownPath: Path, title: String? = null)
}

package com.bernaferrari.wordkeep.domain.service

import com.bernaferrari.wordkeep.data.repository.sanitizeSingleFileName
import com.bernaferrari.wordkeep.data.repository.zipArchiveNameFor
import com.bernaferrari.wordkeep.util.ZipWriter
import com.bernaferrari.wordkeep.util.platformFileSystem
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import okio.Path
import org.koin.core.annotation.Single

@OptIn(ExperimentalWasmJsInterop::class)
private fun triggerBrowserDownload(fileName: String, base64Content: String, mimeType: String): Unit =
    js(
        """{
        if (typeof document === 'undefined') { return; }
        const binary = atob(base64Content);
        const bytes = new Uint8Array(binary.length);
        for (let i = 0; i < binary.length; i++) {
            bytes[i] = binary.charCodeAt(i);
        }
        const blob = new Blob([bytes], { type: mimeType });
        const url = URL.createObjectURL(blob);
        const anchor = document.createElement('a');
        anchor.href = url;
        anchor.download = fileName;
        anchor.style.display = 'none';
        document.body.appendChild(anchor);
        anchor.click();
        anchor.remove();
        setTimeout(() => URL.revokeObjectURL(url), 1000);
        }"""
    )

@OptIn(ExperimentalEncodingApi::class)
@Single(binds = [ShareService::class])
class WasmShareService : ShareService {
    override fun shareFile(path: Path, title: String?) {
        try {
            if (!platformFileSystem.exists(path)) return
            val bytes = platformFileSystem.read(path) { readByteArray() }
            shareFile(path.name, bytes, title, mimeTypeFor(path.name))
        } catch (_: Exception) {
        }
    }

    override fun shareFile(fileName: String, content: ByteArray, title: String?, mimeType: String) {
        val safeFileName = sanitizeSingleFileName(fileName)
        triggerBrowserDownload(safeFileName, Base64.encode(content), mimeType)
    }

    override fun shareText(text: String, title: String?) {
        val baseName = title
            ?.takeIf { it.isNotBlank() }
            ?.let { sanitizeSingleFileName(it) }
        val fileName = when {
            baseName == null -> "note.txt"
            baseName.endsWith(".txt", ignoreCase = true) || baseName.endsWith(".md", ignoreCase = true) -> baseName
            else -> "$baseName.txt"
        }
        shareFile(fileName, text.encodeToByteArray(), title, "text/plain;charset=utf-8")
    }

    override fun shareMarkdownWithAssets(markdownPath: Path, assetsFolderPath: Path, title: String?) {
        try {
            val zipBytes = ZipWriter(outputPath = null, fileSystem = platformFileSystem).apply {
                addFile(markdownPath.name, markdownPath)
                if (platformFileSystem.exists(assetsFolderPath)) {
                    addDirectory(assetsFolderPath.name, assetsFolderPath)
                }
            }.toByteArray()
            shareFile(zipArchiveNameFor(markdownPath.name), zipBytes, title, "application/zip")
        } catch (_: Exception) {
            shareFile(markdownPath, title)
        }
    }

    private fun mimeTypeFor(fileName: String): String = when (fileName.substringAfterLast('.', "").lowercase()) {
        "md", "markdown" -> "text/markdown;charset=utf-8"
        "html", "htm" -> "text/html;charset=utf-8"
        "zip" -> "application/zip"
        else -> "text/plain;charset=utf-8"
    }
}

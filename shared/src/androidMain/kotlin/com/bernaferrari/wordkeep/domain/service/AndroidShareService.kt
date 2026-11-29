package com.bernaferrari.wordkeep.domain.service

import android.content.Context
import android.content.Intent
import okio.Path
import androidx.core.content.FileProvider
import com.bernaferrari.wordkeep.data.repository.sanitizeSingleFileName
import com.bernaferrari.wordkeep.data.repository.zipArchiveNameFor
import com.bernaferrari.wordkeep.util.uniqueExportDirName
import android.net.Uri
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

@Single(binds = [ShareService::class])
class AndroidShareService(@Provided private val context: Context) : ShareService {
    private val authority: String get() = "${context.packageName}.provider"

    /**
     * Every export lives in its own unique directory under the FileProvider root, so
     * repeated or concurrent shares of the same note name can never overwrite each
     * other's immutable snapshot bytes.
     */
    private fun newExportDir(): File {
        val dir = File(File(context.cacheDir, "shared_files"), uniqueExportDirName())
        dir.mkdirs()
        return dir
    }

    private fun uriForFile(file: File): Uri =
        FileProvider.getUriForFile(context, authority, file)

    private fun mimeTypeFor(fileName: String): String = when (fileName.substringAfterLast('.', "").lowercase()) {
        "md", "markdown" -> "text/markdown"
        "html", "htm" -> "text/html"
        "zip" -> "application/zip"
        else -> "text/plain"
    }

    private fun startShare(uri: Uri, mimeType: String, title: String?) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, title ?: "Share File")
        chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(chooser)
    }

    override fun shareFile(path: Path, title: String?) {
        val file = File(path.toString())
        require(file.exists() && file.isFile) { "Cannot share missing or non-file path: $path" }
        // Share an immutable per-request snapshot copy, never the live note file.
        val safeName = File(sanitizeSingleFileName(file.name)).name.ifBlank { "shared_file" }
        val copy = File(newExportDir(), safeName)
        file.copyTo(copy, overwrite = false)
        startShare(uriForFile(copy), mimeTypeFor(copy.name), title)
    }

    override fun shareText(text: String, title: String?) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }

        val chooser = Intent.createChooser(intent, title ?: "Share Text")
        chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(chooser)
    }

    override fun shareFile(fileName: String, content: ByteArray, title: String?, mimeType: String) {
        val safeFileName = File(sanitizeSingleFileName(fileName)).name.ifBlank { "shared_note.md" }
        val file = File(newExportDir(), safeFileName)
        file.writeBytes(content)
        startShare(uriForFile(file), mimeType, title)
    }

    override fun shareMarkdownWithAssets(markdownPath: Path, assetsFolderPath: Path, title: String?) {
        val markdownFile = File(markdownPath.toString())
        require(markdownFile.exists() && markdownFile.isFile) { "Cannot share missing or non-file path: $markdownPath" }
        val assetsFolder = File(assetsFolderPath.toString())

        val zipFile = File(newExportDir(), zipArchiveNameFor(markdownFile.name))

        // Streaming zip via the shared JDK helper: no symlink following, traversal
        // failures propagate, entry names are lexical (no outside entries, no `../`).
        com.bernaferrari.wordkeep.util.JdkZipStreaming.writeNoteArchive(
            markdownFile,
            assetsFolder,
            zipFile.outputStream(),
        )

        startShare(uriForFile(zipFile), "application/zip", title ?: "Share Note with Images")
    }
}

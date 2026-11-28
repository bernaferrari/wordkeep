package com.bernaferrari.wordkeep.domain.service

import android.content.Context
import android.content.Intent
import okio.Path
import androidx.core.content.FileProvider
import com.bernaferrari.wordkeep.data.repository.sanitizeSingleFileName
import com.bernaferrari.wordkeep.data.repository.zipArchiveNameFor
import android.net.Uri
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

@Single(binds = [ShareService::class])
class AndroidShareService(@Provided private val context: Context) : ShareService {
    private val authority: String get() = "${context.packageName}.provider"

    private fun uriForFile(file: File): Uri = try {
        FileProvider.getUriForFile(context, authority, file)
    } catch (_: IllegalArgumentException) {
        // Custom directories outside provider roots — copy into cache and share the copy.
        val cachePath = File(context.cacheDir, "shared_files")
        cachePath.mkdirs()
        val safeName = File(sanitizeSingleFileName(file.name)).name.ifBlank { "shared_file" }
        val copy = File(cachePath, safeName)
        file.copyTo(copy, overwrite = true)
        FileProvider.getUriForFile(context, authority, copy)
    }

    private fun mimeTypeFor(fileName: String): String = when (fileName.substringAfterLast('.', "").lowercase()) {
        "md", "markdown" -> "text/markdown"
        "html", "htm" -> "text/html"
        "zip" -> "application/zip"
        else -> "text/plain"
    }
    override fun shareFile(path: Path, title: String?) {
        val file = File(path.toString())
        require(file.exists() && file.isFile) { "Cannot share missing or non-file path: $path" }
        val uri = uriForFile(file)

        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeTypeFor(file.name)
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        
        val chooser = Intent.createChooser(intent, title ?: "Share File")
        chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(chooser)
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
        val cachePath = File(context.cacheDir, "shared_files")
        cachePath.mkdirs()
        val safeFileName = File(sanitizeSingleFileName(fileName)).name.ifBlank { "shared_note.md" }
        val file = File(cachePath, safeFileName)
        file.writeBytes(content)
        
        val uri = uriForFile(file)
         val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        
        val chooser = Intent.createChooser(intent, title ?: "Share File")
        chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(chooser)
    }
    
    override fun shareMarkdownWithAssets(markdownPath: Path, assetsFolderPath: Path, title: String?) {
        val markdownFile = File(markdownPath.toString())
        require(markdownFile.exists() && markdownFile.isFile) { "Cannot share missing or non-file path: $markdownPath" }
        val assetsFolder = File(assetsFolderPath.toString())

        // Create zip file in cache
        val cachePath = File(context.cacheDir, "shared_files")
        cachePath.mkdirs()
        val zipFileName = zipArchiveNameFor(markdownFile.name)
        val zipFile = File(cachePath, zipFileName)
        
        try {
            ZipOutputStream(zipFile.outputStream()).use { zipOut ->
                // Add markdown file
                val mdEntry = ZipEntry(markdownFile.name)
                zipOut.putNextEntry(mdEntry)
                markdownFile.inputStream().use { it.copyTo(zipOut) }
                zipOut.closeEntry()
                
                // Add all assets
                if (assetsFolder.exists() && assetsFolder.isDirectory) {
                    val assetsDirName = assetsFolder.name
                    assetsFolder.listFiles()?.forEach { assetFile ->
                        if (assetFile.isFile) {
                            val assetEntry = ZipEntry("$assetsDirName/${assetFile.name}")
                            zipOut.putNextEntry(assetEntry)
                            assetFile.inputStream().use { it.copyTo(zipOut) }
                            zipOut.closeEntry()
                        }
                    }
                }
            }
            
            // Share the zip
            val uri = uriForFile(zipFile)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "application/zip"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            
            val chooser = Intent.createChooser(intent, title ?: "Share Note with Images")
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(chooser)
        } catch (e: Exception) {
            // Fallback to sharing just the markdown file
            shareFile(markdownPath, title)
        }
    }
}

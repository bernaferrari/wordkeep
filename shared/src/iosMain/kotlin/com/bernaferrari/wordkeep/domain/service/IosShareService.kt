package com.bernaferrari.wordkeep.domain.service

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import com.bernaferrari.wordkeep.data.repository.sanitizeSingleFileName
import com.bernaferrari.wordkeep.data.repository.zipArchiveNameFor
import okio.Path
import okio.Path.Companion.toPath
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSURL
import platform.Foundation.dataWithBytes
import platform.Foundation.temporaryDirectory
import platform.Foundation.writeToURL
import com.bernaferrari.wordkeep.platform.IosPlatformHolder
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.UIKit.UIViewController
import platform.UIKit.popoverPresentationController
import org.koin.core.annotation.Single

/**
 * iOS implementation of ShareService using UIActivityViewController.
 * Provides native iOS sharing functionality for files and text.
 */
@OptIn(ExperimentalForeignApi::class)
@Single(binds = [ShareService::class])
class IosShareService : ShareService {

    override fun shareFile(path: Path, title: String?) {
        try {
            val fileUrl = NSURL.fileURLWithPath(path.toString())
            shareItems(listOf(fileUrl), title)
        } catch (e: Exception) {
            println("ShareService: Failed to share file - ${e.message}")
        }
    }

    override fun shareText(text: String, title: String?) {
        try {
            shareItems(listOf(text), title)
        } catch (e: Exception) {
            println("ShareService: Failed to share text - ${e.message}")
        }
    }

    override fun shareFile(fileName: String, content: ByteArray, title: String?, mimeType: String) {
        try {
            // Create temporary file
            val tempDir = NSFileManager.defaultManager.temporaryDirectory
            val safeFileName = sanitizeSingleFileName(fileName)
            val fileUrl = tempDir.URLByAppendingPathComponent(safeFileName)
                ?: return println("ShareService: Failed to create temp file URL")

            // Write content to temp file
            content.toNSData().writeToURL(fileUrl, atomically = true)

            shareItems(listOf(fileUrl), title)
        } catch (e: Exception) {
            println("ShareService: Failed to share file content - ${e.message}")
        }
    }

    override fun shareMarkdownWithAssets(
        markdownPath: Path,
        assetsFolderPath: Path,
        title: String?
    ) {
        try {
            val fileManager = NSFileManager.defaultManager

            // Create temp zip file
            val tempDir = fileManager.temporaryDirectory
            val zipFileName = zipArchiveNameFor(markdownPath.name)
            val zipUrl = tempDir.URLByAppendingPathComponent(zipFileName)
                ?: return shareFile(markdownPath, title) // Fallback

            // Remove existing zip if present
            fileManager.removeItemAtURL(zipUrl, null)

            // Create zip using pure Kotlin ZipWriter
            val zipPath = zipUrl.path?.toPath()
                ?: return shareFile(markdownPath, title)
            val zipWriter = com.bernaferrari.wordkeep.util.ZipWriter(zipPath)

            // Add markdown file
            zipWriter.addFile(markdownPath.name, markdownPath)

            // Add assets folder if it exists
            val assetsPath = assetsFolderPath.toString()
            if (fileManager.fileExistsAtPath(assetsPath)) {
                zipWriter.addDirectory(assetsFolderPath.name, assetsFolderPath)
            }

            zipWriter.write()

            // Share the zip file
            shareItems(listOf(zipUrl), title)
        } catch (e: Exception) {
            println("ShareService: Failed to share with assets - ${e.message}")
            // Fallback to just the markdown file
            shareFile(markdownPath, title)
        }
    }

    private fun shareItems(items: List<Any>, title: String?) {
        val present = {
            val root = IosPlatformHolder.rootViewController ?: getCurrentViewController()
            val viewController = root?.let { topMostViewController(it) }
            if (viewController == null) {
                println("ShareService: No view controller available")
            } else {
                val activityViewController = UIActivityViewController(
                    activityItems = items,
                    applicationActivities = null
                )

                activityViewController.popoverPresentationController?.let { popover ->
                    popover.sourceView = viewController.view
                    popover.sourceRect = viewController.view.bounds
                }

                viewController.presentViewController(
                    activityViewController,
                    animated = true,
                    completion = null
                )
            }
        }
        if (platform.Foundation.NSThread.isMainThread) {
            present()
        } else {
            platform.darwin.dispatch_async(platform.darwin.dispatch_get_main_queue()) { present() }
        }
    }

    private fun topMostViewController(root: UIViewController): UIViewController {
        var current = root
        while (true) {
            current = current.presentedViewController ?: return current
        }
    }

    private fun getCurrentViewController(): UIViewController? {
        return try {
            val app = UIApplication.sharedApplication
            app.keyWindow?.rootViewController
                ?: run {
                    @Suppress("UNCHECKED_CAST")
                    val scene = app.connectedScenes.firstOrNull() as? platform.UIKit.UIWindowScene
                    val window = scene?.windows?.firstOrNull() as? platform.UIKit.UIWindow
                    window?.rootViewController
                }
        } catch (e: Exception) {
            null
        }
    }

    // Helper extension to convert ByteArray to NSData
    private fun ByteArray.toNSData(): NSData {
        return if (this.isEmpty()) {
            NSData()
        } else {
            this.usePinned { pinned ->
                NSData.dataWithBytes(pinned.addressOf(0), this.size.toULong())
            }
        }
    }
}

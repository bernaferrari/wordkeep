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
        // Share the immutable per-request snapshot bytes (never the live note file) so
        // edits during the share sheet cannot corrupt what the recipient receives.
        val bytes = com.bernaferrari.wordkeep.util.platformFileSystem.read(path) { readByteArray() }
        shareFile(path.name, bytes, title, "text/plain")
    }

    override fun shareText(text: String, title: String?) {
        shareItems(listOf(text), title)
    }

    override fun shareFile(fileName: String, content: ByteArray, title: String?, mimeType: String) {
        // Unique per-request directory: repeated exports of the same file name can never
        // overwrite each other's snapshot bytes.
        val tempDir = NSFileManager.defaultManager.temporaryDirectory
        val exportDir = tempDir.URLByAppendingPathComponent(com.bernaferrari.wordkeep.util.uniqueExportDirName(), isDirectory = true)
            ?: throw IllegalStateException("ShareService: failed to create export directory URL")
        val dirCreated = NSFileManager.defaultManager.createDirectoryAtURL(exportDir, withIntermediateDirectories = true, attributes = null, error = null)
        if (!dirCreated) throw IllegalStateException("ShareService: failed to create export directory")
        val safeFileName = sanitizeSingleFileName(fileName)
        val fileUrl = exportDir.URLByAppendingPathComponent(safeFileName)
            ?: throw IllegalStateException("ShareService: failed to create temp file URL")

        val written = content.toNSData().writeToURL(fileUrl, atomically = true)
        if (!written) throw IllegalStateException("ShareService: failed to write export file")

        shareItems(listOf(fileUrl), title)
    }

    override fun shareMarkdownWithAssets(
        markdownPath: Path,
        assetsFolderPath: Path,
        title: String?
    ) {
        // Strict archive: a missing note or unreadable asset tree fails the export
        // instead of silently substituting a partial zip or bare markdown.
        val zipBytes = com.bernaferrari.wordkeep.util.noteArchiveBytes(markdownPath, assetsFolderPath)
        shareFile(zipArchiveNameFor(markdownPath.name), zipBytes, title, "application/zip")
    }

    private fun shareItems(items: List<Any>, title: String?) {
        val present = {
            val root = IosPlatformHolder.rootViewController ?: getCurrentViewController()
            val viewController = checkNotNull(root?.let { topMostViewController(it) }) {
                "ShareService: no view controller available for presentation"
            }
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
        if (platform.Foundation.NSThread.isMainThread) {
            present()
        } else {
            // Marshal to main synchronously so presentation errors propagate to the
            // caller instead of being lost inside an async fire-and-forget block.
            var result: Result<Unit>? = null
            platform.darwin.dispatch_sync(platform.darwin.dispatch_get_main_queue()) {
                result = runCatching { present() }
            }
            (result ?: Result.failure(IllegalStateException("ShareService: presentation did not run"))).getOrThrow()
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

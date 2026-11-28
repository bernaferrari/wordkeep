package com.bernaferrari.wordkeep.domain.service

import com.bernaferrari.wordkeep.domain.model.AssetInfo
import com.bernaferrari.wordkeep.data.repository.resolveUniquePath
import com.bernaferrari.wordkeep.domain.repository.IAssetRepository
import com.bernaferrari.wordkeep.util.nowMillis
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.IOException
import okio.Path
import okio.Path.Companion.toPath
import com.bernaferrari.wordkeep.util.platformFileSystem
import org.koin.core.annotation.Single

/**
 * Manages image assets for markdown files.
 * Images are stored in a sibling folder: `filename_assets/`
 */
@Single(binds = [IAssetRepository::class])
class ImageAssetManager : IAssetRepository {

    private var fileSystem = platformFileSystem

    // Supported image extensions
    private val imageExtensions = setOf("jpg", "jpeg", "png", "gif", "webp", "svg", "bmp", "heic", "heif", "avif")

    private fun imageFileName(originalName: String): String {
        val rawExtension = originalName.substringAfterLast(".", "")
            .lowercase()
            .replace(Regex("[^a-z0-9]"), "")
        val extension = rawExtension.ifBlank { "jpg" }.take(10)
        val baseName = originalName.substringBeforeLast(".")
            .replace(Regex("[^a-zA-Z0-9_-]"), "_")
            .take(50)
            .ifBlank { "image" }
        return "${baseName}_${nowMillis()}.$extension"
    }

    /**
     * Get the assets folder path for a markdown file.
     * E.g., for "/notes/mydoc.md" -> "/notes/mydoc_assets/"
     */
    override fun getAssetsFolderPath(filePath: Path): Path {
        // Dotfile-safe: "/notes/.env" -> ".env_assets" (NOT "env_assets", which would
        // collide with "/notes/env.md").
        val fileName = filePath.name.substringBeforeLast(".")
            .ifBlank { filePath.name.ifBlank { "note" } }
        val parent = filePath.parent ?: ".".toPath()
        return parent / "${fileName}_assets"
    }

    /**
     * Check if a file has an associated assets folder.
     */
    override fun hasAssetsFolder(filePath: Path): Boolean =
        fileSystem.metadataOrNull(getAssetsFolderPath(filePath))?.isDirectory == true

    /**
     * Create the assets folder if it doesn't exist.
     */
    suspend fun ensureAssetsFolder(filePath: Path): Path? = withContext(Dispatchers.Default) {
        try {
            val assetsPath = getAssetsFolderPath(filePath)
            if (!fileSystem.exists(assetsPath)) {
                fileSystem.createDirectories(assetsPath)
            }
            assetsPath
        } catch (e: IOException) {
            null
        }
    }

    /**
     * Add an image to the assets folder.
     * @param filePath The markdown file path
     * @param imageData The image data
     * @param originalName Original filename (to preserve extension)
     * @return The relative path to use in markdown (e.g., "./mydoc_assets/image.jpg")
     */
    override suspend fun addImage(
        markdownPath: Path,
        imageData: ByteArray,
        fileName: String,
    ): String? = withContext(Dispatchers.Default) {
        try {
            val assetsPath = ensureAssetsFolder(markdownPath) ?: return@withContext null

            val uniqueFileName = imageFileName(fileName)
            val imagePath = fileSystem.resolveUniquePath(assetsPath, uniqueFileName)
            fileSystem.write(imagePath) {
                write(imageData)
            }

            // Return relative path for markdown
            "./${assetsPath.name}/${imagePath.name}"
        } catch (e: IOException) {
            null
        }
    }

    /**
     * Copy an image from a source path to the assets folder.
     */
    suspend fun copyImageToAssets(
        filePath: Path,
        sourceImagePath: Path
    ): String? = withContext(Dispatchers.Default) {
        try {
            val assetsPath = ensureAssetsFolder(filePath) ?: return@withContext null

            val fileName = imageFileName(sourceImagePath.name)
            val destPath = fileSystem.resolveUniquePath(assetsPath, fileName)
            fileSystem.copy(sourceImagePath, destPath)

            "./${assetsPath.name}/${destPath.name}"
        } catch (e: IOException) {
            null
        }
    }

    /**
     * Get all image files in the assets folder.
     */
    override suspend fun listAssets(filePath: Path): List<AssetInfo> = withContext(Dispatchers.Default) {
        try {
            val assetsPath = getAssetsFolderPath(filePath)
            if (!fileSystem.exists(assetsPath)) return@withContext emptyList()

            fileSystem.list(assetsPath)
                .filter { path ->
                    val ext = path.name.substringAfterLast(".", "").lowercase()
                    ext in imageExtensions
                }
                .mapNotNull { path ->
                    val metadata = fileSystem.metadataOrNull(path)?.takeIf { it.isRegularFile } ?: return@mapNotNull null
                    AssetInfo(
                        path = path,
                        name = path.name,
                        size = metadata.size ?: 0L,
                        lastModified = metadata.lastModifiedAtMillis ?: 0L
                    )
                }
                .sortedByDescending { it.lastModified }
        } catch (e: IOException) {
            emptyList()
        }
    }

    /**
     * Parse the destination of a Markdown link target, stripping optional
     * angle brackets and optional whitespace-separated titles.
     * Examples:
     *   `./a_assets/img.png "caption"` -> `./a_assets/img.png`
     *   `<./a_assets/my photo.png> "caption"` -> `./a_assets/my photo.png`
     */
    internal fun parseMarkdownLinkTarget(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.startsWith('<')) {
            val end = trimmed.indexOf('>')
            return if (end > 1) trimmed.substring(1, end) else null
        }
        // Strip optional title: whitespace followed by a quoted string at the end.
        val titleRegex = """\s+(".*"|'.*'|\(.*\))\s*$""".toRegex()
        return trimmed.replace(titleRegex, "").trim().ifEmpty { null }
    }

    /**
     * Extract image references from markdown content.
     * Supports: ![](path), ![alt](path), <img src="path">
     */
    fun extractImageReferences(content: String): Set<String> {
        val references = mutableSetOf<String>()

        // Match ![...](target) — target may be angle-bracketed and/or followed by a title.
        val markdownImageRegex = """!\[.*?\]\(([^)]+)\)""".toRegex()
        markdownImageRegex.findAll(content).forEach { match ->
            parseMarkdownLinkTarget(match.groupValues[1])?.let { references.add(it) }
        }

        // Match <img src="path">
        val htmlImageRegex = """<img[^>]+src=["']([^"']+)["']""".toRegex(RegexOption.IGNORE_CASE)
        htmlImageRegex.findAll(content).forEach { match ->
            references.add(match.groupValues[1])
        }

        return references
    }

    /**
     * Find orphaned images (in assets folder but not referenced in markdown).
     */
    override suspend fun findOrphanedAssets(filePath: Path, content: String): List<AssetInfo> =
        withContext(Dispatchers.Default) {
            val allAssets = listAssets(filePath)
            val references = extractImageReferences(content)

            allAssets.filter { asset ->
                // Check if this asset is referenced
                val assetName = asset.name
                references.none { ref ->
                    val cleanRef = ref.substringBefore('?').substringBefore('#').trim()
                    val decodedRef = cleanRef.replace("%20", " ")
                    cleanRef == assetName || cleanRef.endsWith("/$assetName") || cleanRef.endsWith("\\$assetName") ||
                        decodedRef == assetName || decodedRef.endsWith("/$assetName") || decodedRef.endsWith("\\$assetName")
                }
            }
        }

    /**
     * Delete a specific asset.
     */
    override suspend fun deleteAsset(assetPath: Path): Boolean = withContext(Dispatchers.Default) {
        try {
            fileSystem.delete(assetPath)
            true
        } catch (e: IOException) {
            false
        }
    }

    /**
     * Delete all orphaned assets.
     */
    suspend fun deleteOrphanedAssets(filePath: Path, content: String): Int =
        withContext(Dispatchers.Default) {
            val orphans = findOrphanedAssets(filePath, content)
            var deleted = 0
            orphans.forEach { asset ->
                if (deleteAsset(asset.path)) {
                    deleted++
                }
            }
            deleted
        }

    /**
     * Delete the entire assets folder.
     */
    suspend fun deleteAssetsFolder(filePath: Path): Boolean = withContext(Dispatchers.Default) {
        try {
            val assetsPath = getAssetsFolderPath(filePath)
            if (fileSystem.exists(assetsPath)) {
                fileSystem.deleteRecursively(assetsPath)
            }
            true
        } catch (e: IOException) {
            false
        }
    }

    /**
     * Check if the markdown file has images.
     */
    fun hasImages(content: String): Boolean {
        return extractImageReferences(content).isNotEmpty()
    }

    /**
     * Get total size of assets folder.
     */
    suspend fun getAssetsSize(filePath: Path): Long = withContext(Dispatchers.Default) {
        try {
            val assetsPath = getAssetsFolderPath(filePath)
            if (!fileSystem.exists(assetsPath)) return@withContext 0L

            fileSystem.list(assetsPath)
                .filter { path ->
                    val ext = path.name.substringAfterLast(".", "").lowercase()
                    ext in imageExtensions
                }
                .sumOf { path ->
                    fileSystem.metadataOrNull(path)?.takeIf { it.isRegularFile }?.size ?: 0L
                }
        } catch (e: IOException) {
            0L
        }
    }

    /**
     * Check if assets folder is empty (no images).
     */
    suspend fun isAssetsFolderEmpty(filePath: Path): Boolean = withContext(Dispatchers.Default) {
        val assets = listAssets(filePath)
        assets.isEmpty()
    }

    /**
     * Clean up empty assets folder.
     */
    override suspend fun cleanupEmptyAssetsFolder(filePath: Path) = withContext(Dispatchers.Default) {
        try {
            val assetsPath = getAssetsFolderPath(filePath)
            if (fileSystem.exists(assetsPath)) {
                val hasFiles = fileSystem.list(assetsPath).isNotEmpty()
                if (!hasFiles) {
                    fileSystem.delete(assetsPath)
                }
            }
        } catch (e: IOException) {
            // Ignore
        }
    }

    internal companion object {
        fun createForTesting(fileSystem: FileSystem): ImageAssetManager =
            ImageAssetManager().apply { this.fileSystem = fileSystem }
    }

}

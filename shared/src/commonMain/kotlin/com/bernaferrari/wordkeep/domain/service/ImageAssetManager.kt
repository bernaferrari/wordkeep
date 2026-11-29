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
    // Non-locking helper — must only be called while the caller already holds
    // noteFileMutations, never acquiring it again (Web Locks are not reentrant).
    private fun ensureAssetsFolderLocked(filePath: Path): Path {
        val assetsPath = getAssetsFolderPath(filePath)
        if (!fileSystem.exists(assetsPath)) {
            fileSystem.createDirectories(assetsPath)
        }
        return assetsPath
    }

    suspend fun ensureAssetsFolder(filePath: Path): Path? = withContext(Dispatchers.Default) {
        try {
            com.bernaferrari.wordkeep.data.repository.noteFileMutations.withLock {
                ensureAssetsFolderLocked(filePath)
            }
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
            com.bernaferrari.wordkeep.data.repository.noteFileMutations.withLock {
                // Folder creation, unique-name resolution and the write must be one
                // mutation: a concurrent editor must not slip between resolution and write.
                val assetsPath = ensureAssetsFolderLocked(markdownPath)
                val uniqueFileName = imageFileName(fileName)
                val imagePath = fileSystem.resolveUniquePath(assetsPath, uniqueFileName)
                fileSystem.write(imagePath, mustCreate = true) {
                    write(imageData)
                }
                "./${assetsPath.name}/${imagePath.name}"
            }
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
            com.bernaferrari.wordkeep.data.repository.noteFileMutations.withLock {
                val assetsPath = ensureAssetsFolderLocked(filePath)
                val fileName = imageFileName(sourceImagePath.name)
                val destPath = fileSystem.resolveUniquePath(assetsPath, fileName)
                fileSystem.copy(sourceImagePath, destPath)
                "./${assetsPath.name}/${destPath.name}"
            }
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

        // Inline images — target may contain escaped parentheses like `img\(1\).png`.
        val markdownImageRegex = """!\[[^\]]*\]\(((?:\\.|[^()])*)\)""".toRegex()
        markdownImageRegex.findAll(content).forEach { match ->
            parseMarkdownLinkTarget(match.groupValues[1])?.let { references.add(unescapeMarkdown(it)) }
        }

        // Reference-style definitions and usages: [id]: target + ![alt][id]
        val definitions = mutableMapOf<String, String>()
        val definitionRegex = """(?m)^\s{0,3}\[([^\]]+)\]:\s*(\S+)""".toRegex()
        definitionRegex.findAll(content).forEach { match ->
            definitions[match.groupValues[1].trim().lowercase()] = match.groupValues[2]
        }
        val referenceImageRegex = """!\[[^\]]*\]\[([^\]]*)\]""".toRegex()
        referenceImageRegex.findAll(content).forEach { match ->
            definitions[match.groupValues[1].trim().lowercase()]?.let { references.add(unescapeMarkdown(it)) }
        }

        // Match <img src="path"> with arbitrary whitespace inside the tag.
        val htmlImageRegex = """<img\s[^>]*src\s*=\s*["']([^"']+)["']""".toRegex(RegexOption.IGNORE_CASE)
        htmlImageRegex.findAll(content).forEach { match ->
            references.add(match.groupValues[1])
        }

        return references
    }

    internal fun percentDecode(value: String): String {
        if ('%' !in value) return value
        val out = StringBuilder()
        var i = 0
        while (i < value.length) {
            val c = value[i]
            if (c == '%' && i + 2 < value.length + 1 && i + 2 <= value.length - 1 && value.substring(i + 1, i + 3).toIntOrNull(16) != null) {
                // Collect the contiguous percent-encoded byte run and decode it as one
                // sequence — splitting it would corrupt multi-byte UTF-8 characters.
                val bytes = ArrayList<Byte>()
                var j = i
                while (j + 2 < value.length + 1 && j + 2 <= value.length - 1 && value[j] == '%') {
                    val parsed = value.substring(j + 1, j + 3).toIntOrNull(16)
                    if (parsed == null) break
                    bytes.add(parsed.toByte())
                    j += 3
                }
                out.append(runCatching { bytes.toByteArray().decodeToString() }.getOrElse { value.substring(i, j) })
                i = j
            } else {
                // Append untouched pieces as-is — never re-encode single chars, which
                // would split surrogate pairs.
                out.append(c)
                i++
            }
        }
        return out.toString()
    }

    private fun unescapeMarkdown(target: String): String {
        if ('\\' !in target) return target
        val out = StringBuilder()
        var i = 0
        while (i < target.length) {
            if (target[i] == '\\' && i + 1 < target.length) {
                out.append(target[i + 1])
                i += 2
            } else {
                out.append(target[i])
                i++
            }
        }
        return out.toString()
    }

    /**
     * Conservative exact filename token fallback: the asset filename must appear in the
     * content delimited by characters outside the filename alphabet, so `img.png` never
     * matches `my_img.png` or `img.png.bak`.
     */
    internal fun containsExactFilenameToken(content: String, fileName: String): Boolean {
        var index = content.indexOf(fileName)
        while (index >= 0) {
            val beforeOk = index == 0 || !isFileNameChar(content[index - 1])
            val afterIndex = index + fileName.length
            val afterOk = afterIndex >= content.length || !isFileNameChar(content[afterIndex])
            if (beforeOk && afterOk) return true
            index = content.indexOf(fileName, index + 1)
        }
        return false
    }

    private fun isFileNameChar(c: Char): Boolean = c.isLetterOrDigit() || c == '_' || c == '-' || c == '.'

    /**
     * Find orphaned images (in assets folder but not referenced in markdown).
     */
    override suspend fun findOrphanedAssets(filePath: Path, content: String): List<AssetInfo> =
        withContext(Dispatchers.Default) {
            val allAssets = listAssets(filePath)
            val references = extractImageReferences(content)
            // Scan surfaces computed once per pass: the raw text plus an unescaped and
            // percent-decoded copy, so exact-token protection also covers references
            // written with markdown escapes or percent encoding.
            val decodedContent = percentDecode(unescapeMarkdown(content))

            allAssets.filter { asset ->
                // Check if this asset is referenced
                val assetName = asset.name
                val referenced = references.any { ref ->
                    val cleanRef = ref.substringBefore('?').substringBefore('#').trim()
                    val decodedRef = percentDecode(cleanRef)
                    cleanRef == assetName || cleanRef.endsWith("/$assetName") || cleanRef.endsWith("\\$assetName") ||
                        decodedRef == assetName || decodedRef.endsWith("/$assetName") || decodedRef.endsWith("\\$assetName")
                }
                // Exact-token fallback catches plain-text mentions legal markdown forms miss.
                !referenced &&
                    !containsExactFilenameToken(content, assetName) &&
                    !containsExactFilenameToken(decodedContent, assetName)
            }
        }

    /**
     * Delete a specific asset.
     */
    // Non-locking delete — caller must already hold noteFileMutations.
    private fun deleteAssetLocked(assetPath: Path): Boolean = try {
        fileSystem.delete(assetPath, mustExist = true)
        true
    } catch (e: IOException) {
        false
    }

    override suspend fun deleteAsset(assetPath: Path): Boolean = withContext(Dispatchers.Default) {
        com.bernaferrari.wordkeep.data.repository.noteFileMutations.withLock {
            deleteAssetLocked(assetPath)
        }
    }

    override suspend fun deleteUnusedAssets(filePath: Path, selected: Set<Path>): Set<Path> =
        withContext(Dispatchers.Default) {
            com.bernaferrari.wordkeep.data.repository.noteFileMutations.withLock {
                // Re-read the note NOW: references added after the caller's snapshot must
                // protect their assets. A missing or unreadable note aborts everything —
                // never fall back to stale text.
                val fresh = fileSystem.read(filePath) { readUtf8() }

                val assetsDir = getAssetsFolderPath(filePath)
                val eligible = findOrphanedAssets(filePath, fresh)
                    .map { it.path }
                    .filter { it in selected }
                    // Only regular direct children of this note's assets dir are ever eligible.
                    .filter { it.parent == assetsDir }
                    .filter { fileSystem.metadataOrNull(it)?.isRegularFile == true }

                val deleted = mutableSetOf<Path>()
                eligible.forEach { path ->
                    if (deleteAssetLocked(path)) deleted += path
                }
                deleted.toSet()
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

package com.bernaferrari.wordkeep.data.repository

import com.bernaferrari.wordkeep.domain.model.isNoteFileName
import com.bernaferrari.wordkeep.domain.repository.EmptyTrashResult
import com.bernaferrari.wordkeep.domain.repository.FileInfo
import org.koin.core.annotation.Named
import kotlinx.coroutines.sync.withLock
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import com.bernaferrari.wordkeep.domain.repository.IFileRepository
import com.bernaferrari.wordkeep.domain.repository.ISettingsRepository
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.IOException
import okio.Path
import okio.Path.Companion.toPath
import com.bernaferrari.wordkeep.util.platformFileSystem
import org.koin.core.annotation.Single

@Single(binds = [IFileRepository::class])
class FileRepository(
    private val settingsRepository: ISettingsRepository,
    @Named("default_notebook_path") private val defaultNotebookPath: String,
) : IFileRepository {

    private var fileSystem: FileSystem = platformFileSystem

    private val trashDirectoryName = ".trash"

    override suspend fun getTrashPath(): Path =
        settingsRepository.getNotebookDirectory.first().ifEmpty { defaultNotebookPath }.toPath() / trashDirectoryName

    override suspend fun listFiles(directory: Path): List<FileInfo> =
        withContext(Dispatchers.Default) {
            try {
                if (!fileSystem.exists(directory)) {
                    return@withContext emptyList()
                }
                val metadata = fileSystem.metadata(directory)
                if (!metadata.isDirectory) {
                    return@withContext emptyList()
                }

                val showHidden = settingsRepository.isFileBrowserShowHiddenFiles.first()
                val sortOrder = settingsRepository.getFileBrowserSortOrder.first()
                val foldersFirst = settingsRepository.isFileBrowserFolderFirst.first()

                val files = fileSystem.list(directory)

                files
                    .filter { path ->
                        val name = path.name
                        showHidden || !name.startsWith(".")
                    }
                    .mapNotNull { path ->
                        getFileInfo(path)
                    }
                    .sortedWith(compareBy<FileInfo> { foldersFirst && !it.isDirectory }.then(sortOrder.comparator()))
            } catch (e: IOException) {
                emptyList()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyList()
            }
        }

    override suspend fun listFilesRecursively(directory: Path, includePreview: Boolean): List<FileInfo> =
        withContext(Dispatchers.Default) {
            if (!fileSystem.exists(directory) || fileSystem.metadataOrNull(directory)?.isDirectory != true) {
                return@withContext emptyList()
            }
            // Traversal I/O failures must propagate: an unreadable tree is not an empty tree,
            // and callers reconciling metadata against the result need the distinction.
            fileSystem.listRecursively(directory)
                .filter { path ->
                    !path.relativeTo(directory).segments.any { it.startsWith(".") } &&
                        fileSystem.metadataOrNull(path)?.isRegularFile == true
                }
                .mapNotNull { getFileInfo(it, includePreview) }
                .toList()
        }

    override suspend fun searchFiles(
        directory: Path,
        query: String,
        recursive: Boolean
    ): List<FileInfo> = withContext(Dispatchers.Default) {
        try {
            val fileList = if (recursive) {
                fileSystem.listRecursively(directory).toList()
            } else {
                fileSystem.list(directory)
            }

            fileList.filter { path ->
                val metadata = fileSystem.metadata(path)
                metadata.isRegularFile && path.name.contains(query, ignoreCase = true)
            }.mapNotNull { getFileInfo(it) }
        } catch (e: Exception) {
            emptyList()
        }
    }

    override suspend fun getFileInfo(path: Path): FileInfo? =
        withContext(Dispatchers.Default) { getFileInfo(path, includePreview = true) }

    private fun getFileInfo(path: Path, includePreview: Boolean): FileInfo? {
        return try {
            if (!fileSystem.exists(path)) return null
            val metadata = fileSystem.metadata(path)

            val name = path.name
            val dot = name.lastIndexOf('.')
            val extension = if (dot > 0 && dot < name.lastIndex) name.substring(dot + 1) else ""

            val preview = if (includePreview && !metadata.isDirectory && isNoteFileName(name)) {
                try {
                    fileSystem.read(path) {
                        val limit = 1500L
                        request(limit + 1)
                        val buffered = buffer.size
                        val truncated = buffered > limit
                        val bytes = readByteArray(minOf(buffered, limit))
                        decodeUtf8Preview(bytes, truncated)
                    }
                } catch (e: Exception) {
                    null
                }
            } else null

            FileInfo(
                path = path,
                name = name,
                isDirectory = metadata.isDirectory,
                size = metadata.size ?: 0L,
                lastModified = metadata.lastModifiedAtMillis ?: 0L,
                extension = extension,
                preview = preview
            )
        } catch (e: IOException) {
            null
        }
    }

    override suspend fun createFile(parent: Path, name: String): Path? =
        withContext(Dispatchers.Default) {
            noteFileMutations.withLock {
                try {
                    if (!fileSystem.exists(parent)) {
                        fileSystem.createDirectories(parent)
                    }
                    val filePath = fileSystem.resolveUniquePath(parent, name)
                    fileSystem.write(filePath, mustCreate = true) {
                    }
                    filePath
                } catch (e: IOException) {
                    null
                }
            }
        }

    override suspend fun createFileWithContent(parent: Path, name: String, content: String): Path? =
        withContext(Dispatchers.Default) {
            noteFileMutations.withLock {
                try {
                    if (!fileSystem.exists(parent)) {
                        fileSystem.createDirectories(parent)
                    }
                    val filePath = fileSystem.resolveUniquePath(parent, name)
                    fileSystem.write(filePath, mustCreate = true) {
                        writeUtf8(content)
                    }
                    filePath
                } catch (e: IOException) {
                    null
                }
            }
        }

    override suspend fun createDirectory(parent: Path, name: String): Path? =
        withContext(Dispatchers.Default) {
            noteFileMutations.withLock {
                try {
                    val dirPath = fileSystem.resolveUniquePath(parent, name)
                    fileSystem.createDirectories(dirPath)
                    dirPath
                } catch (e: IOException) {
                    null
                }
            }
        }

    override suspend fun deleteTrashEntry(path: Path): Boolean = withContext(Dispatchers.Default) {
        noteFileMutations.withLock { deleteTrashEntryLocked(getTrashPath().normalized(), path) }
    }

    private fun deleteTrashEntryLocked(trash: Path, path: Path): Boolean {
        if (path != path.normalized()) return false
        val entry = trashEntry(trash, path) ?: return false
        return try {
            if (verifiedTrashItem(trash, entry) != path) return false
            fileSystem.deleteRecursively(path, mustExist = true)
            fileSystem.delete(entry / "original-path", mustExist = true)
            fileSystem.delete(entry / "item", mustExist = false)
            fileSystem.delete(entry, mustExist = false)
            true
        } catch (_: IOException) {
            false
        }
    }

    @OptIn(ExperimentalUuidApi::class)
    override suspend fun moveToTrash(path: Path): Path? = withContext(Dispatchers.Default) {
        noteFileMutations.withLock {
            val trash = getTrashPath().normalized()
            val normalizedPath = path.normalized()
            val entry = trash / Uuid.random().toString()
            val destination = entry / "item" / path.name
            try {
                // Relative input can never produce a restorable entry.
                if (!path.isAbsolute) return@withLock null
                if (normalizedPath != path) return@withLock null
                if (normalizedPath.segments.any { it == trashDirectoryName }) return@withLock null
                // Never trash the filesystem root, the notebook root, or any ancestor of the trash.
                var ancestor: Path? = trash
                while (ancestor != null) {
                    if (ancestor == normalizedPath) return@withLock null
                    ancestor = ancestor.parent
                }
                if (normalizedPath.parent == null) return@withLock null
                fileSystem.createDirectories(destination.parent!!)
                fileSystem.write(entry / "original-path") {
                    writeUtf8(path.normalized().toString())
                }
                fileSystem.atomicMove(path, destination)
                destination
            } catch (_: IOException) {
                runCatching { fileSystem.deleteRecursively(entry) }
                null
            }
        }
    }

    override suspend fun restoreFromTrash(path: Path): Path? = withContext(Dispatchers.Default) {
        noteFileMutations.withLock {
            val trash = getTrashPath().normalized()
            if (path != path.normalized()) return@withLock null
            val entry = trashEntry(trash, path) ?: return@withLock null
            val original = originalTrashPath(trash, path) ?: return@withLock null
            val parent = original.parent ?: return@withLock null
            // Malformed/multi-item wrappers are never restored or cleaned up — siblings must survive.
            if (!isWellFormedTrashWrapper(entry)) return@withLock null
            val items = fileSystem.listOrNull(entry / "item") ?: return@withLock null
            if (items != listOf(path)) return@withLock null
            if (fileSystem.metadataOrNull(path) == null) return@withLock null
            try {
                fileSystem.createDirectories(parent)
                val destination = fileSystem.resolveUniquePath(parent, original.name)
                fileSystem.atomicMove(path, destination)
                // Clean up only verified trash-system files; extra files reject the wrapper above.
                runCatching {
                    fileSystem.delete(entry / "original-path", mustExist = false)
                    fileSystem.delete(entry / "item", mustExist = false)
                    fileSystem.delete(entry, mustExist = false)
                }
                destination
            } catch (_: IOException) {
                null
            }
        }
    }

    private fun trashEntry(trash: Path, item: Path): Path? =
        item.parent?.takeIf { it.name == "item" }?.parent?.takeIf { it.parent == trash }

    private fun originalTrashPath(trash: Path, path: Path): Path? {
        val entry = trashEntry(trash, path) ?: return null
        return try {
            val raw = fileSystem.read(entry / "original-path") { readUtf8() }
            // Validate the raw recording BEFORE normalization using okio semantics —
            // hand-rolled string splitting mishandles backslash segments and root forms.
            val recorded = raw.toPath(normalize = false)
            if (!recorded.isAbsolute) return null
            if (".." in recorded.segments) return null
            if (trashDirectoryName in recorded.segments) return null
            recorded.normalized()
                .takeIf { original -> original.name == path.name }
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            // Malformed marker content — never act on it.
            null
        }
    }

    /**
     * Verified wrapper contents: exactly `item/` and `original-path`, nothing else.
     * Malformed wrappers with extra files at the root are never acted on — recursive
     * deletion could wipe data the trash system did not create.
     */
    private fun isWellFormedTrashWrapper(entry: Path): Boolean {
        if (fileSystem.metadataOrNull(entry)?.isDirectory != true) return false
        val entries = fileSystem.listOrNull(entry) ?: return false
        return entries.toSet() == setOf(entry / "item", entry / "original-path")
    }

    @OptIn(ExperimentalUuidApi::class)
    private fun verifiedTrashItem(trash: Path, entry: Path): Path? {
        if (Uuid.parseOrNull(entry.name) == null || !isWellFormedTrashWrapper(entry)) return null
        val item = entry / "item"
        if (fileSystem.metadataOrNull(item)?.isDirectory != true ||
            fileSystem.metadataOrNull(entry / "original-path")?.isRegularFile != true
        ) return null
        val path = fileSystem.list(item).singleOrNull() ?: return null
        val metadata = fileSystem.metadataOrNull(path) ?: return null
        if (!metadata.isRegularFile && !metadata.isDirectory) return null
        return path.takeIf { originalTrashPath(trash, it) != null }
    }

    override suspend fun emptyTrash(): EmptyTrashResult = withContext(Dispatchers.Default) {
        noteFileMutations.withLock {
            val trash = getTrashPath().normalized()
            if (!fileSystem.exists(trash)) return@withLock EmptyTrashResult(emptyList(), 0)
            if (!fileSystem.metadata(trash).isDirectory) return@withLock EmptyTrashResult(emptyList(), 1)
            val deletedPaths = mutableListOf<Path>()
            var skipped = 0
            for (entry in fileSystem.list(trash)) {
                currentCoroutineContext().ensureActive()
                val path = try {
                    verifiedTrashItem(trash, entry)
                } catch (_: IOException) {
                    null
                }
                if (path != null && deleteTrashEntryLocked(trash, path)) {
                    deletedPaths.add(path)
                } else {
                    skipped++
                }
            }
            EmptyTrashResult(deletedPaths, skipped)
        }
    }

    override suspend fun listTrash(): List<FileInfo> = withContext(Dispatchers.Default) {
        noteFileMutations.withLock {
            val trash = getTrashPath().normalized()
            if (fileSystem.metadataOrNull(trash)?.isDirectory != true) return@withLock emptyList()
            fileSystem.list(trash)
                .mapNotNull { entry ->
                    try {
                        verifiedTrashItem(trash, entry)?.let { getFileInfo(it, includePreview = true) }
                    } catch (_: IOException) {
                        null
                    }
                }
                .sortedByDescending { it.lastModified }
        }
    }

    override suspend fun readText(path: Path): String? = withContext(Dispatchers.Default) {
        try {
            fileSystem.read(path) { readUtf8() }
        } catch (_: IOException) {
            null
        }
    }

    override suspend fun renameFile(path: Path, newName: String): Path? =
        withContext(Dispatchers.Default) {
            noteFileMutations.withLock {
                try {
                    val parent = path.parent ?: ".".toPath()
                    val dest = fileSystem.resolveUniquePath(parent, newName, excludePath = path)
                    if (dest == path) return@withLock path
                    fileSystem.atomicMove(path, dest)
                    dest
                } catch (e: IOException) {
                    null
                }
            }
        }

    override suspend fun copyFile(source: Path, destination: Path): Boolean =
        withContext(Dispatchers.Default) {
            noteFileMutations.withLock {
                try {
                    // Never overwrite an existing destination (self-copy included).
                    if (source == destination) return@withLock false
                    if (fileSystem.metadataOrNull(destination) != null) return@withLock false
                    // Open the source FIRST: a missing source must fail before the
                    // destination is even reserved, so no empty file can appear.
                    val sourceHandle = fileSystem.source(source)
                    try {
                        var destinationOwned = false
                        try {
                            fileSystem.write(destination, mustCreate = true) {
                                destinationOwned = true
                                writeAll(sourceHandle)
                            }
                            true
                        } catch (e: IOException) {
                            // Only remove a destination this copy actually created — a failed
                            // exclusive reservation means some other file owns that path.
                            if (destinationOwned) {
                                runCatching { fileSystem.delete(destination, mustExist = false) }
                            }
                            throw e
                        }
                    } finally {
                        sourceHandle.close()
                    }
                } catch (e: IOException) {
                    false
                }
            }
        }

    override suspend fun moveFile(source: Path, destination: Path): Boolean =
        withContext(Dispatchers.Default) {
            noteFileMutations.withLock {
                try {
                    // Never overwrite an existing destination (self-move included).
                    if (source == destination) return@withLock false
                    if (fileSystem.metadataOrNull(destination) != null) return@withLock false
                    fileSystem.atomicMove(source, destination)
                    true
                } catch (e: IOException) {
                    false
                }
            }
        }

    override suspend fun isDirectory(path: Path): Boolean = withContext(Dispatchers.Default) {
        try {
            fileSystem.metadata(path).isDirectory
        } catch (e: IOException) {
            false
        }
    }

    override suspend fun isFile(path: Path): Boolean = withContext(Dispatchers.Default) {
        try {
            fileSystem.metadata(path).isRegularFile
        } catch (e: IOException) {
            false
        }
    }

    override suspend fun isMissing(path: Path): Boolean = withContext(Dispatchers.Default) {
        // KeyValueFileSystem browsing reads can fall back to a cached/seed index when
        // storage is unreadable — destructive pruning must use the authoritative strict
        // index instead, which fails rather than confirming a file absent.
        val kvfs = fileSystem as? com.bernaferrari.wordkeep.util.KeyValueFileSystem
        if (kvfs != null) {
            kvfs.metadataAuthoritative(path) == null
        } else {
            fileSystem.metadataOrNull(path) == null
        }
    }

    internal companion object {
        fun createForTesting(
            settingsRepository: ISettingsRepository,
            defaultNotebookPath: String = "/Notebook",
            fileSystem: FileSystem,
        ): FileRepository = FileRepository(
            settingsRepository = settingsRepository,
            defaultNotebookPath = defaultNotebookPath,
        ).apply { this.fileSystem = fileSystem }
    }

}

/**
 * Decode a possibly truncated UTF-8 byte array without emitting replacement characters
 * for an incomplete multi-byte sequence at the truncation boundary.
 */
internal fun decodeUtf8Preview(bytes: ByteArray, truncated: Boolean): String {
    if (!truncated || bytes.isEmpty()) return bytes.decodeToString()

    var index = bytes.size - 1
    val lowerBound = maxOf(0, bytes.size - 4)
    while (index > lowerBound && (bytes[index].toInt() and 0xC0) == 0x80) {
        index--
    }
    val lead = bytes[index].toInt() and 0xFF
    val expectedLength = when {
        lead and 0x80 == 0 -> 1
        lead and 0xE0 == 0xC0 -> 2
        lead and 0xF0 == 0xE0 -> 3
        lead and 0xF8 == 0xF0 -> 4
        else -> 1
    }
    return if (bytes.size - index < expectedLength) {
        bytes.copyOf(index).decodeToString()
    } else {
        bytes.decodeToString()
    }
}

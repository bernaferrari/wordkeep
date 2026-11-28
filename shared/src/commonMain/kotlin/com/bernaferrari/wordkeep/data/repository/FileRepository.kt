package com.bernaferrari.wordkeep.data.repository

import com.bernaferrari.wordkeep.domain.model.isNoteFileName
import com.bernaferrari.wordkeep.domain.repository.FileInfo
import org.koin.core.annotation.Named
import kotlinx.coroutines.sync.withLock
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import com.bernaferrari.wordkeep.domain.repository.IFileRepository
import com.bernaferrari.wordkeep.domain.repository.ISettingsRepository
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
            } catch (e: Exception) {
                emptyList()
            }
        }

    override suspend fun listFilesRecursively(directory: Path, includePreview: Boolean): List<FileInfo> =
        withContext(Dispatchers.Default) {
            if (!fileSystem.exists(directory) || fileSystem.metadataOrNull(directory)?.isDirectory != true) {
                return@withContext emptyList()
            }
            try {
                fileSystem.listRecursively(directory)
                    .filter { path ->
                        !path.relativeTo(directory).segments.any { it.startsWith(".") } &&
                            fileSystem.metadataOrNull(path)?.isRegularFile == true
                    }
                    .mapNotNull { getFileInfo(it, includePreview) }
                    .toList()
            } catch (_: IOException) {
                emptyList()
            }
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
                    fileSystem.write(filePath) {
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
                    fileSystem.write(filePath) {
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

    override suspend fun deleteFile(path: Path): Boolean = withContext(Dispatchers.Default) {
        noteFileMutations.withLock {
            try {
                val entry = trashEntry(getTrashPath(), path)
                if (entry != null) {
                    fileSystem.deleteRecursively(entry)
                    return@withLock true
                }
                val metadata = fileSystem.metadata(path)
                if (metadata.isDirectory) {
                    fileSystem.deleteRecursively(path)
                } else {
                    fileSystem.delete(path)
                }
                true
            } catch (e: IOException) {
                false
            }
        }
    }

    @OptIn(ExperimentalUuidApi::class)
    override suspend fun moveToTrash(path: Path): Path? = withContext(Dispatchers.Default) {
        noteFileMutations.withLock {
            val trash = getTrashPath()
            val entry = trash / Uuid.random().toString()
            val destination = entry / "item" / path.name
            try {
                if (path == trash || path.segments.any { it == trashDirectoryName }) return@withLock null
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
            val trash = getTrashPath()
            val original = originalTrashPath(trash, path) ?: return@withLock null
            val parent = original.parent ?: return@withLock null
            try {
                fileSystem.createDirectories(parent)
                val destination = fileSystem.resolveUniquePath(parent, original.name)
                fileSystem.atomicMove(path, destination)
                trashEntry(trash, path)?.let { runCatching { fileSystem.deleteRecursively(it) } }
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
            fileSystem.read(entry / "original-path") { readUtf8().toPath(normalize = true) }
                .takeIf { original ->
                    original.name == path.name &&
                        trashDirectoryName !in original.segments && ".." !in original.segments
                }
        } catch (_: IOException) {
            null
        }
    }

    override suspend fun emptyTrash(): Boolean = withContext(Dispatchers.Default) {
        noteFileMutations.withLock {
            try {
                fileSystem.deleteRecursively(getTrashPath())
                true
            } catch (_: IOException) {
                false
            }
        }
    }

    override suspend fun listTrash(): List<FileInfo> = withContext(Dispatchers.Default) {
        noteFileMutations.withLock {
            val trash = getTrashPath()
            fileSystem.listOrNull(trash).orEmpty()
                .flatMap { entry -> fileSystem.listOrNull(entry / "item").orEmpty() }
                .mapNotNull { path ->
                    if (originalTrashPath(trash, path) == null) null
                    else getFileInfo(path, includePreview = true)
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
                    fileSystem.copy(source, destination)
                    true
                } catch (e: IOException) {
                    false
                }
            }
        }

    override suspend fun moveFile(source: Path, destination: Path): Boolean =
        withContext(Dispatchers.Default) {
            noteFileMutations.withLock {
                try {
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

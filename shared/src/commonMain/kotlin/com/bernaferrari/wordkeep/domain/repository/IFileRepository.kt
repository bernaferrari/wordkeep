package com.bernaferrari.wordkeep.domain.repository

import okio.Path

interface IFileRepository {
    suspend fun listFiles(directory: Path): List<FileInfo>
    suspend fun listFilesRecursively(directory: Path, includePreview: Boolean = true): List<FileInfo>
    suspend fun searchFiles(
        directory: Path,
        query: String,
        recursive: Boolean = true
    ): List<FileInfo>

    suspend fun getFileInfo(path: Path): FileInfo?
    suspend fun createFile(parent: Path, name: String): Path?
    suspend fun createFileWithContent(parent: Path, name: String, content: String): Path?
    suspend fun createDirectory(parent: Path, name: String): Path?
    suspend fun deleteTrashEntry(path: Path): Boolean
    suspend fun moveToTrash(path: Path): Path?
    suspend fun restoreFromTrash(path: Path): Path?
    suspend fun emptyTrash(): EmptyTrashResult
    suspend fun listTrash(): List<FileInfo>
    suspend fun getTrashPath(): Path
    suspend fun renameFile(path: Path, newName: String): Path?
    suspend fun copyFile(source: Path, destination: Path): Boolean
    suspend fun moveFile(source: Path, destination: Path): Boolean
    suspend fun isDirectory(path: Path): Boolean
    suspend fun isFile(path: Path): Boolean
    /** Strict existence check: true only when the path is confirmed absent; I/O errors propagate. */
    suspend fun isMissing(path: Path): Boolean
    suspend fun readText(path: Path): String?
}

data class EmptyTrashResult(val deletedPaths: List<Path>, val skipped: Int)

data class FileInfo(
    val path: Path,
    val name: String,
    val isDirectory: Boolean,
    val size: Long,
    val lastModified: Long,
    val extension: String,
    val preview: String? = null,
)

package com.bernaferrari.wordkeep.domain.repository

import com.bernaferrari.wordkeep.domain.model.Document
import okio.Path

enum class ConflictPolicy {
    /** Leave original file untouched and save local edits into a unique sibling conflict copy. */
    PRESERVE_BOTH,

    /** Return Conflict without writing a conflict copy. */
    FAIL_ON_CONFLICT,

    /** Replace the file on disk regardless of external edits. */
    OVERWRITE,
}

sealed interface DocumentSaveResult {
    data class Saved(
        val document: Document,
        val metadataSynced: Boolean = true,
    ) : DocumentSaveResult

    data class Conflict(
        val diskDocument: Document,
        val conflictCopyPath: Path?,
        val conflictCopyMetadataSynced: Boolean = true,
    ) : DocumentSaveResult

    data class Failed(
        val reason: FailureReason,
        val cause: Throwable? = null,
    ) : DocumentSaveResult

    enum class FailureReason {
        NOT_FOUND,
        IO_ERROR,
    }
}

sealed interface DocumentRenameResult {
    data class Renamed(
        val path: Path,
        val settingsSynced: Boolean = true,
        val metadataSynced: Boolean = true,
    ) : DocumentRenameResult {
        val fullySynced: Boolean get() = settingsSynced && metadataSynced
    }

    data class Failed(
        val cause: Throwable? = null,
    ) : DocumentRenameResult
}

interface IDocumentRepository {
    suspend fun loadDocument(path: Path): Document?
    suspend fun saveDocument(
        document: Document,
        content: String,
        conflictPolicy: ConflictPolicy = ConflictPolicy.PRESERVE_BOTH,
        existingConflictCopyPath: Path? = null,
    ): DocumentSaveResult
    suspend fun createDocument(path: Path, content: String = ""): Document?
    suspend fun deleteDocument(path: Path): Boolean

    /** Deletes only when the current on-disk content still matches [expectedContent] exactly. */
    suspend fun deleteDocumentIfUnchanged(path: Path, expectedContent: String): Boolean
    suspend fun renameDocument(document: Document, newName: String): DocumentRenameResult
    suspend fun documentExists(path: Path): Boolean
    suspend fun readContent(path: Path): String?
}

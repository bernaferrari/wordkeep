package com.bernaferrari.wordkeep.data.repository

import com.bernaferrari.wordkeep.domain.model.Document
import com.bernaferrari.wordkeep.domain.model.DocumentFormat
import com.bernaferrari.wordkeep.domain.repository.ConflictPolicy
import com.bernaferrari.wordkeep.domain.repository.DocumentRenameResult
import com.bernaferrari.wordkeep.domain.repository.DocumentSaveResult
import com.bernaferrari.wordkeep.domain.repository.IDocumentRepository
import com.bernaferrari.wordkeep.domain.repository.IFavoritesRepository
import com.bernaferrari.wordkeep.domain.repository.INoteMetadataRepository
import com.bernaferrari.wordkeep.domain.repository.ISettingsRepository
import com.bernaferrari.wordkeep.domain.repository.MetadataReconciliationState
import com.bernaferrari.wordkeep.util.KeyValueFileSystem
import com.bernaferrari.wordkeep.util.nowMillis
import com.bernaferrari.wordkeep.util.platformFileSystem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okio.FileNotFoundException
import okio.FileSystem
import okio.IOException
import okio.Path
import okio.Path.Companion.toPath
import org.koin.core.annotation.Named
import org.koin.core.annotation.Single
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@Single(binds = [IDocumentRepository::class])
class DocumentRepository(
    private val settingsRepository: ISettingsRepository,
    private val noteMetadataRepository: INoteMetadataRepository,
    private val reconciliationState: MetadataReconciliationState,
    private val renameRecovery: DocumentRenameRecovery,
    @Named("default_notebook_path") private val defaultNotebookPath: String,
) : IDocumentRepository {

    private var fileSystem: FileSystem = platformFileSystem

    private fun writeAtomically(target: Path, content: String) {
        val browserFileSystem = fileSystem as? KeyValueFileSystem
        if (browserFileSystem != null) {
            browserFileSystem.writeUtf8Atomically(target, content)
        } else {
            withStagedWrite(target, content) { fileSystem.atomicMove(it, target) }
        }
    }

    @OptIn(ExperimentalUuidApi::class)
    private inline fun <T> withStagedWrite(target: Path, content: String, commit: (Path) -> T): T {
        val temporary = (target.parent ?: ".".toPath()) / ".wordkeep-${Uuid.random()}.tmp"
        try {
            fileSystem.write(temporary, mustCreate = true) { writeUtf8(content) }
            return commit(temporary)
        } finally {
            runCatching { fileSystem.delete(temporary) }
        }
    }

    private fun readDiskVersion(document: Document): Document? = try {
        val modified = fileSystem.metadata(document.path).lastModifiedAtMillis ?: 0L
        val text = fileSystem.read(document.path) { readUtf8() }
        document.copy(content = text, lastModified = modified)
    } catch (_: FileNotFoundException) {
        null
    }

    private suspend fun syncMetadataOrMarkDirty(path: Path, content: String, updatedAt: Long): Boolean =
        try {
            noteMetadataRepository.upsertFromContent(
                path = path.toString(),
                content = content,
                nowMillis = updatedAt,
            )
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            reconciliationState.markDirty(path.toString())
            false
        }

    override suspend fun loadDocument(path: Path): Document? = withContext(Dispatchers.Default) {
        try {
            if (!fileSystem.exists(path)) return@withContext null
            val metadata = fileSystem.metadata(path)
            if (metadata.isDirectory) return@withContext null

            val content = fileSystem.read(path) {
                readUtf8()
            }

            val lastModified = metadata.lastModifiedAtMillis ?: 0L

            val notebook = settingsRepository.getNotebookDirectory.first()
                .ifBlank { defaultNotebookPath }
                .toPath()
            val todo = settingsRepository.getTodoFilePath.first()
                .ifEmpty { (notebook / "todo.txt").toString() }
            val document = Document.fromPath(path).copy(content = content, lastModified = lastModified)
            if (todo.toPath() == path) document.copy(format = DocumentFormat.TODOTXT)
            else document
        } catch (e: IOException) {
            null
        }
    }

    override suspend fun saveDocument(
        document: Document,
        content: String,
        conflictPolicy: ConflictPolicy,
        existingConflictCopyPath: Path?,
    ): DocumentSaveResult = withContext(Dispatchers.Default) {
        noteFileMutations.withLock {
            try {
                var diskDocument = readDiskVersion(document)
                val overwrite = conflictPolicy == ConflictPolicy.OVERWRITE
                if (diskDocument == null && overwrite) {
                    fileSystem.createDirectories(document.path.parent ?: ".".toPath())
                }

                // The browser lock covers the read and the single index commit. External
                // native tools can write during staging, so check again after staging.
                if (!overwrite && fileSystem !is KeyValueFileSystem && diskDocument?.content == document.content &&
                    diskDocument.content != content
                ) {
                    withStagedWrite(document.path, content) { staged ->
                        diskDocument = readDiskVersion(document)
                        if (diskDocument?.content == document.content) {
                            fileSystem.atomicMove(staged, document.path)
                            diskDocument = document.copy(content = content)
                        }
                    }
                }

                val currentDisk = diskDocument
                if (currentDisk == null && !overwrite) {
                    return@withLock DocumentSaveResult.Failed(DocumentSaveResult.FailureReason.NOT_FOUND)
                }

                if (currentDisk != null && !overwrite &&
                    currentDisk.content != document.content && currentDisk.content != content
                ) {
                    if (conflictPolicy == ConflictPolicy.FAIL_ON_CONFLICT) {
                        return@withLock DocumentSaveResult.Conflict(
                            diskDocument = currentDisk,
                            conflictCopyPath = null,
                        )
                    }

                    val parent = document.path.parent ?: ".".toPath()
                    val conflictCopyPath = if (existingConflictCopyPath != null && fileSystem.exists(existingConflictCopyPath)) {
                        existingConflictCopyPath
                    } else {
                        fileSystem.resolveUniquePath(parent, buildConflictCopyName(document.path.name))
                    }

                    try {
                        writeAtomically(conflictCopyPath, content)
                    } catch (e: IOException) {
                        return@withLock DocumentSaveResult.Failed(
                            DocumentSaveResult.FailureReason.IO_ERROR,
                            e,
                        )
                    }

                    val conflictCopyModified = fileSystem.metadata(conflictCopyPath).lastModifiedAtMillis ?: nowMillis()
                    val conflictMetadataSynced = syncMetadataOrMarkDirty(
                        path = conflictCopyPath,
                        content = content,
                        updatedAt = conflictCopyModified,
                    )
                    syncMetadataOrMarkDirty(
                        path = document.path,
                        content = currentDisk.content,
                        updatedAt = currentDisk.lastModified,
                    )

                    return@withLock DocumentSaveResult.Conflict(
                        diskDocument = currentDisk,
                        conflictCopyPath = conflictCopyPath,
                        conflictCopyMetadataSynced = conflictMetadataSynced,
                    )
                }

                if (currentDisk?.content != content) {
                    writeAtomically(document.path, content)
                }
                val savedModified = fileSystem.metadata(document.path).lastModifiedAtMillis ?: nowMillis()
                val savedDocument = document.copy(content = content, lastModified = savedModified)
                val metadataSynced = syncMetadataOrMarkDirty(
                    path = document.path,
                    content = content,
                    updatedAt = savedModified,
                )
                DocumentSaveResult.Saved(document = savedDocument, metadataSynced = metadataSynced)
            } catch (e: IOException) {
                DocumentSaveResult.Failed(DocumentSaveResult.FailureReason.IO_ERROR, e)
            }
        }
    }

    override suspend fun createDocument(path: Path, content: String): Document? =
        withContext(Dispatchers.Default) {
            noteFileMutations.withLock {
                try {
                    val parent = path.parent ?: ".".toPath()
                    fileSystem.createDirectories(parent)
                    val actualPath = fileSystem.resolveUniquePath(parent, path.name)
                    writeAtomically(actualPath, content)

                    val metadata = fileSystem.metadata(actualPath)
                    val document = Document.fromPath(actualPath)
                        .copy(content = content, lastModified = metadata.lastModifiedAtMillis ?: 0L)
                    try {
                        noteMetadataRepository.upsertFromContent(
                            path = actualPath.toString(),
                            content = content,
                            nowMillis = document.lastModified,
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        reconciliationState.markDirty(actualPath.toString())
                    }
                    document
                } catch (e: IOException) {
                    null
                }
            }
        }

    override suspend fun deleteDocument(path: Path): Boolean = withContext(Dispatchers.Default) {
        noteFileMutations.withLock {
            try {
                fileSystem.delete(path)
                try {
                    noteMetadataRepository.deleteByPath(path.toString())
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    reconciliationState.markFullScanNeeded()
                }
                true
            } catch (e: IOException) {
                false
            }
        }
    }

    override suspend fun deleteDocumentIfUnchanged(path: Path, expectedContent: String): Boolean =
        withContext(Dispatchers.Default) {
            noteFileMutations.withLock {
                try {
                    val current = fileSystem.read(path) { readUtf8() }
                    if (current != expectedContent) return@withLock false
                    fileSystem.delete(path, mustExist = true)
                    try {
                        noteMetadataRepository.deleteByPath(path.toString())
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        reconciliationState.markFullScanNeeded()
                    }
                    true
                } catch (e: IOException) {
                    false
                }
            }
        }

    override suspend fun renameDocument(document: Document, newName: String): DocumentRenameResult =
        withContext(Dispatchers.Default) {
            noteFileMutations.withLock {
                try {
                    val protectedPaths = renameRecovery.recoverLocked(fileSystem)
                    val oldPath = document.path
                    val parent = oldPath.parent ?: ".".toPath()
                    val newPath = fileSystem.resolveUniquePath(parent, newName, excludePath = oldPath)
                    if (newPath == oldPath) return@withLock DocumentRenameResult.Renamed(oldPath)
                    if (oldPath.toString() in protectedPaths || newPath.toString() in protectedPaths) {
                        return@withLock DocumentRenameResult.Failed()
                    }

                    if (!fileSystem.metadata(oldPath).isRegularFile) return@withLock DocumentRenameResult.Failed()
                    val pending = renameRecovery.prepare(fileSystem, oldPath, newPath)
                    if (fileSystem.exists(newPath)) {
                        fileSystem.delete(pending.journal)
                        return@withLock DocumentRenameResult.Failed()
                    }
                    fileSystem.atomicMove(oldPath, newPath)
                    renameRecovery.finish(fileSystem, pending)
                } catch (e: IOException) {
                    DocumentRenameResult.Failed(e)
                }
            }
        }

    override suspend fun documentExists(path: Path): Boolean = withContext(Dispatchers.Default) {
        fileSystem.exists(path)
    }

    override suspend fun readContent(path: Path): String? = withContext(Dispatchers.Default) {
        try {
            fileSystem.read(path) {
                readUtf8()
            }
        } catch (e: IOException) {
            null
        }
    }

    internal companion object {
        fun createForTesting(
            settingsRepository: ISettingsRepository,
            noteMetadataRepository: INoteMetadataRepository,
            reconciliationState: MetadataReconciliationState = MetadataReconciliationState(),
            defaultNotebookPath: String = "/Notebook",
            fileSystem: FileSystem,
            favoritesRepository: IFavoritesRepository,
        ): DocumentRepository = DocumentRepository(
            settingsRepository = settingsRepository,
            noteMetadataRepository = noteMetadataRepository,
            reconciliationState = reconciliationState,
            renameRecovery = DocumentRenameRecovery.createForTesting(
                fileSystem, settingsRepository, noteMetadataRepository, favoritesRepository,
            ),
            defaultNotebookPath = defaultNotebookPath,
        ).apply { this.fileSystem = fileSystem }
    }
}

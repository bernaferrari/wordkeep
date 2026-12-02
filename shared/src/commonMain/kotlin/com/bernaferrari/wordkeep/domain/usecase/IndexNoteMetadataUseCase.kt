package com.bernaferrari.wordkeep.domain.usecase

import com.bernaferrari.wordkeep.data.repository.DocumentRenameRecovery
import com.bernaferrari.wordkeep.data.repository.noteFileMutations
import com.bernaferrari.wordkeep.domain.model.isNoteFileName
import com.bernaferrari.wordkeep.domain.repository.IFileRepository
import com.bernaferrari.wordkeep.domain.repository.INoteMetadataRepository
import com.bernaferrari.wordkeep.domain.repository.MetadataReconciliationState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okio.Path
import okio.Path.Companion.toPath
import org.koin.core.annotation.Single
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

@Single
class IndexNoteMetadataUseCase(
    private val fileRepository: IFileRepository,
    private val metadataRepository: INoteMetadataRepository,
    private val reconciliationState: MetadataReconciliationState,
    private val renameRecovery: DocumentRenameRecovery? = null,
) {
    private val mutex = Mutex()
    private var lastScan: Pair<Path, TimeSource.Monotonic.ValueTimeMark>? = null

    suspend operator fun invoke(root: Path) = mutex.withLock {
        val protectedPaths = renameRecovery?.recoverBeforeIndexing().orEmpty()
        val pending = reconciliationState.snapshot()
        val previous = lastScan
        if (!pending.hasPendingWork && previous?.first == root && previous.second.elapsedNow() < 10.seconds) {
            return@withLock
        }

        // Never reconcile against an unconfirmed root: an unreadable or unmounted notebook
        // must not become permission to erase user metadata.
        if (!fileRepository.isDirectory(root) || fileRepository.isMissing(root)) {
            return@withLock
        }

        val existing = metadataRepository.observeNotes().first().associateBy { it.path }
        val files = fileRepository.listFilesRecursively(root, includePreview = false)
            .filter { isNoteFileName(it.name) }
        val indexed = files.mapTo(hashSetOf()) { it.path.toString() }
        val reconciledPaths = mutableSetOf<String>()
        var skippedDirtyFile = false
        var anyFailure = false

        for (file in files) {
            val path = file.path.toString()
            if (protectedPaths.covers(path)) continue
            val dirty = path in pending.dirtyPaths
            if (!dirty && existing[path]?.updatedAt == file.lastModified) continue

            val content = fileRepository.readText(file.path)
            if (content == null || !fileRepository.isFile(file.path)) {
                if (dirty) skippedDirtyFile = true
                if (content == null && fileRepository.isFile(file.path)) {
                    // Transient read failure of an existing file — retry next pass.
                    anyFailure = true
                    reconciliationState.markDirty(path)
                }
                continue
            }

            try {
                metadataRepository.upsertFromContent(path, content, file.lastModified)
                if (dirty) reconciledPaths += path
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                if (dirty) skippedDirtyFile = true
                anyFailure = true
                reconciliationState.markDirty(path)
            }
        }

        // The root may have disappeared mid-scan (unmounted/removed): recheck before pruning.
        if (fileRepository.isMissing(root) || !fileRepository.isDirectory(root)) {
            return@withLock
        }

        // A rename can start during the scan. Protect the prune so it cannot remove
        // the old row while a failed rename still needs it for recovery.
        val stillProtected = withContext(Dispatchers.Default) {
            noteFileMutations.withLock {
                val currentProtected = renameRecovery?.recoverLocked().orEmpty()
                val allProtected = protectedPaths + currentProtected
                for (path in existing.keys - indexed) {
                    if (allProtected.covers(path)) continue
                    val file = path.toPath()
                    val relative = runCatching { file.relativeTo(root) }.getOrNull() ?: continue
                    if (relative.segments.isEmpty() || relative.segments.any { it == ".." || it.startsWith(".") }) continue
                    if (fileRepository.isMissing(file)) {
                        try {
                            metadataRepository.deleteByPath(path)
                            if (path in pending.dirtyPaths) reconciledPaths += path
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                            if (path in pending.dirtyPaths) skippedDirtyFile = true
                            anyFailure = true
                            reconciliationState.markFullScanNeeded()
                        }
                    }
                }

                allProtected
            }
        }

        for (path in pending.dirtyPaths) {
            if (path in indexed || path in existing.keys || stillProtected.covers(path)) continue
            val file = path.toPath()
            val relative = runCatching { file.relativeTo(root) }.getOrNull() ?: continue
            if (relative.segments.isEmpty() || relative.segments.any { it == ".." || it.startsWith(".") }) continue
            reconciledPaths += path
        }

        reconciliationState.clear(
            reconciledPaths = reconciledPaths,
            clearedFullScan = pending.fullScanNeeded && !anyFailure && !skippedDirtyFile,
        )
        if (!anyFailure && !skippedDirtyFile) {
            lastScan = root to TimeSource.Monotonic.markNow()
        }
    }
    private fun Set<String>.covers(path: String) = any { path == it || path.startsWith("$it/") }
}

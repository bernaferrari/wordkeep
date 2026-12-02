package com.bernaferrari.wordkeep.data.repository

import com.bernaferrari.wordkeep.domain.repository.DocumentRenameResult
import com.bernaferrari.wordkeep.domain.repository.IFavoritesRepository
import com.bernaferrari.wordkeep.domain.repository.INoteMetadataRepository
import com.bernaferrari.wordkeep.domain.repository.ISettingsRepository
import com.bernaferrari.wordkeep.util.KeyValueFileSystem
import com.bernaferrari.wordkeep.util.nowMillis
import com.bernaferrari.wordkeep.util.platformFileSystem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.IOException
import okio.Path
import okio.Path.Companion.toPath
import org.koin.core.annotation.Named
import org.koin.core.annotation.Single
import kotlin.uuid.Uuid

/** Keeps the path mapping until the file's metadata and references have followed the rename. */
@Single
class DocumentRenameRecovery(
    private val settings: ISettingsRepository,
    private val metadata: INoteMetadataRepository,
    private val favorites: IFavoritesRepository,
    @Named("default_notebook_path") private val defaultNotebookPath: String,
    @Named("internal_notebook_path") privateNotebookPath: String,
) {
    private val directory = requireNotNull(privateNotebookPath.toPath().parent) / ".wordkeep-renames"
    private var fileSystem = platformFileSystem

    @Serializable
    internal data class PathMapping(val oldPath: String, val newPath: String)

    internal data class PendingRename(val journal: Path, val mapping: PathMapping)

    // All journal access is serialized with note mutations, including across browser tabs.
    internal fun prepare(fs: FileSystem, oldPath: Path, newPath: Path): PendingRename {
        val entry = directory / "${Uuid.random()}.json"
        val mapping = PathMapping(oldPath.toString(), newPath.toString())
        val payload = Json.encodeToString(mapping)
        fs.createDirectories(directory)
        if (fs is KeyValueFileSystem) {
            fs.writeUtf8Atomically(entry, payload)
        } else {
            val staged = directory / ".pending.tmp"
            fs.write(staged) { writeUtf8(payload) }
            fs.atomicMove(staged, entry)
        }
        return PendingRename(entry, mapping)
    }

    internal suspend fun rename(oldPath: Path, newName: String, allowDirectory: Boolean): DocumentRenameResult =
        withContext(Dispatchers.Default) {
            noteFileMutations.withLock {
                try {
                    val protectedPaths = recoverLocked(fileSystem)
                    val parent = oldPath.parent ?: ".".toPath()
                    val newPath = fileSystem.resolveUniquePath(parent, newName, excludePath = oldPath)
                    if (newPath == oldPath) return@withLock DocumentRenameResult.Renamed(oldPath)
                    if (protectedPaths.any { oldPath.toString().overlaps(it) || newPath.toString().overlaps(it) }) {
                        return@withLock DocumentRenameResult.Failed()
                    }

                    val source = fileSystem.metadata(oldPath)
                    if (!source.isRegularFile && !(allowDirectory && source.isDirectory)) return@withLock DocumentRenameResult.Failed()
                    val pending = prepare(fileSystem, oldPath, newPath)
                    if (fileSystem.exists(newPath)) {
                        fileSystem.delete(pending.journal)
                        return@withLock DocumentRenameResult.Failed()
                    }
                    fileSystem.atomicMove(oldPath, newPath)
                    finish(fileSystem, pending)
                } catch (e: IOException) {
                    DocumentRenameResult.Failed(e)
                }
            }
        }

    private fun String.overlaps(other: String): Boolean =
        this == other || startsWith("$other/") || other.startsWith("$this/")

    internal suspend fun recoverBeforeIndexing(): Set<String> = withContext(Dispatchers.Default) {
        noteFileMutations.withLock { recoverLocked() }
    }

    /** Returns paths with unresolved moves so indexing preserves their metadata. */
    internal suspend fun recoverLocked(fs: FileSystem = fileSystem): Set<String> {
        if (!fs.existsAuthoritatively(directory)) return emptySet()
        val protectedPaths = mutableSetOf<String>()
        for (entry in fs.list(directory).filter { it.name.endsWith(".json") }) {
            val mapping = try {
                Json.decodeFromString<PathMapping>(fs.read(entry) { readUtf8() })
            } catch (error: IllegalArgumentException) {
                throw IOException("Invalid pending note rename", error)
            }
            val (oldPath, newPath) = mapping
            val oldExists = fs.existsAuthoritatively(oldPath.toPath())
            val newExists = fs.existsAuthoritatively(newPath.toPath())
            val resolved = when {
                oldExists && !newExists -> trySync { fs.delete(entry) }
                !oldExists && newExists -> finish(fs, PendingRename(entry, mapping)).fullySynced
                // External changes made the result ambiguous. Leave both paths alone.
                else -> false
            }
            if (!resolved) {
                protectedPaths += oldPath
                protectedPaths += newPath
            }
        }
        return protectedPaths
    }

    internal suspend fun finish(fs: FileSystem, pending: PendingRename): DocumentRenameResult.Renamed {
        val (oldPath, newPath) = pending.mapping
        val metadataSynced = trySync {
            val target = fs.metadata(newPath.toPath())
            if (target.isDirectory) {
                for (note in metadata.observeNotes().first()) {
                    val moved = movedPath(note.path, oldPath, newPath) ?: continue
                    metadata.updatePath(note.path, moved, note.updatedAt)
                }
            } else {
                metadata.updatePath(oldPath, newPath, target.lastModifiedAtMillis ?: nowMillis())
            }
        }
        val settingsSynced = trySync {
            val notebook = settings.getNotebookDirectory.first().ifBlank { defaultNotebookPath }.toPath()
            val quickNote = settings.getQuickNoteFilePath.first().ifEmpty { (notebook / "quicknote.md").toString() }
            val todo = settings.getTodoFilePath.first().ifEmpty { (notebook / "todo.txt").toString() }
            movedPath(quickNote, oldPath, newPath)?.let { settings.setQuickNoteFilePath(it) }
            movedPath(todo, oldPath, newPath)?.let { settings.setTodoFilePath(it) }
            favorites.updatePath(oldPath, newPath)
        }
        val journalCleared = settingsSynced && metadataSynced && trySync { fs.delete(pending.journal) }
        return DocumentRenameResult.Renamed(newPath.toPath(), settingsSynced && journalCleared, metadataSynced)
    }

    private fun movedPath(path: String, from: String, to: String): String? =
        if (path == from || path.startsWith("$from/")) to + path.removePrefix(from) else null

    private fun FileSystem.existsAuthoritatively(path: Path): Boolean =
        if (this is KeyValueFileSystem) metadataAuthoritative(path) != null else exists(path)

    private inline fun trySync(block: () -> Unit): Boolean = try {
        block()
        true
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        false
    }

    internal companion object {
        fun createForTesting(
            fs: FileSystem,
            settings: ISettingsRepository,
            metadata: INoteMetadataRepository,
            favorites: IFavoritesRepository,
        ): DocumentRenameRecovery =
            DocumentRenameRecovery(settings, metadata, favorites, "/Notebook", "/Private/Notebook")
                .apply { fileSystem = fs }
    }
}

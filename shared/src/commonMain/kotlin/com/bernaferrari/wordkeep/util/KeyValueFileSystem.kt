package com.bernaferrari.wordkeep.util

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okio.Buffer
import okio.FileHandle
import okio.FileMetadata
import okio.FileNotFoundException
import okio.FileSystem
import okio.IOException
import okio.Path
import okio.Path.Companion.toPath
import okio.Sink
import okio.Source
import okio.Timeout
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

internal interface KeyValueStore {
    fun getString(key: String): String?
    fun setString(key: String, value: String)
    fun remove(key: String)
}

internal const val LEGACY_V1_KEY = "markor.web.fs.v1"
internal const val INDEX_KEY = "markor.web.fs.v2.index"
internal const val LOCK_KEY = "markor.web.fs.v2.lock"
internal const val BLOB_KEY_PREFIX = "markor.web.fs.v2.blob."

@Serializable
internal data class FsIndex(
    // All v2 writes use encodeDefaults=true, so a payload missing any of these keys is
    // corrupted or foreign — never accept it as a valid index of any shape.
    @kotlinx.serialization.Required val revision: Long = 0L,
    @kotlinx.serialization.Required val directories: Set<String> = emptySet(),
    @kotlinx.serialization.Required val files: Map<String, FsFileEntry> = emptyMap(),
)

@Serializable
internal data class FsFileEntry(
    val blobKey: String,
    val size: Long,
    val lastModifiedAtMillis: Long,
    val version: Long,
)

@Serializable
private data class LegacyFsSnapshot(
    val directories: Set<String> = emptySet(),
    val files: Map<String, ByteArray> = emptyMap(),
)

@Serializable
private data class FsLockRecord(
    val owner: String,
    val expiresAtMillis: Long,
)

@OptIn(ExperimentalUuidApi::class, ExperimentalEncodingApi::class)
internal class KeyValueFileSystem(
    private val store: KeyValueStore,
    private val clock: () -> Long = { nowMillis() },
    private val seedDirectories: Set<String> = setOf("/Notebook"),
) : FileSystem() {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val lockOwner = Uuid.random().toString()
    private var cachedRawIndex: String? = null
    private var cachedIndex: FsIndex? = null

    init {
        val booted = runCatching {
            bootFromStorageUnderLease(seedDirectories)
        }
        if (booted.isFailure) {
            // Restricted/throwing storage (private browsing, quota errors): fall back to an
            // in-memory seed index so the app still boots instead of crashing.
            cachedRawIndex = null
            cachedIndex = FsIndex(
                revision = 1L,
                directories = seedDirectories
                    .map(::normalizePathString)
                    .filter { it != "/" }
                    .toSet(),
            )
        }
    }

    /** Storage read that never swallows failures: any store exception becomes an [IOException]. */
    private fun strictGetString(key: String): String? = try {
        store.getString(key)
    } catch (e: IOException) {
        throw e
    } catch (e: Throwable) {
        throw IOException("Failed to read storage: ${e.message}", e)
    }

    /**
     * Authoritative index read for mutations. Requires a valid persisted v2 index:
     * corrupt payloads are an error (never silently empty, never a stale cache), and a
     * missing index triggers exactly one boot/migration retry under the exclusive lock —
     * never an empty initialization over existing legacy data.
     */
    private fun readStrictIndex(): FsIndex {
        val raw = strictGetString(INDEX_KEY)
        if (raw != null && raw == cachedRawIndex && cachedIndex != null) return cachedIndex!!
        if (raw == null) {
            bootUnderLock()
            val rebooted = strictGetString(INDEX_KEY)
                ?: throw IOException("Notebook storage initialization failed")
            return decodeStrictIndex(rebooted)
        }
        return decodeStrictIndex(raw)
    }

    private fun decodeStrictIndex(raw: String): FsIndex {
        val decoded = runCatching { json.decodeFromString<FsIndex>(raw) }.getOrNull()
            ?: throw IOException("Notebook index is corrupted")
        cachedRawIndex = raw
        cachedIndex = decoded
        return decoded
    }

    private fun bootUnderLock() {
        bootFromStorageUnderLease(seedDirectories)
    }

    /**
     * Initial index creation/migration always happens under the exclusive lease, with
     * ownership re-verified just before the first index publish — a lease lost mid-boot
     * must fail the boot rather than publish over another owner's storage.
     */
    private fun bootFromStorageUnderLease(seedDirectories: Set<String>) {
        // The boot retry can run inside an outer mutation's lease — never release a lease
        // this instance already holds, or the outer commit would lose ownership.
        val existing = readLockRecord()
        val alreadyHeld = existing?.owner == lockOwner && existing.expiresAtMillis > clock()
        if (!alreadyHeld) acquireLock()
        try {
            // Re-check after acquiring: another writer may have completed the boot.
            if (strictGetString(INDEX_KEY) == null) {
                verifyLockOwnershipForBoot()
                bootFromStorage(seedDirectories)
            }
        } finally {
            if (!alreadyHeld) releaseLock()
        }
    }

    private fun verifyLockOwnershipForBoot() {
        val record = readLockRecord()
        if (record?.owner != lockOwner || record.expiresAtMillis <= clock()) {
            throw IOException("Notebook storage lock was lost during initialization")
        }
    }

    private fun bootFromStorage(seedDirectories: Set<String>) {
        val rawIndex = strictGetString(INDEX_KEY)
        // Only null means missing. A blank or corrupt payload must surface as corruption
        // through strict reads — never be overwritten by a fresh empty index.
        if (rawIndex == null) {
            val legacyRaw = strictGetString(LEGACY_V1_KEY)
            val legacy = when {
                legacyRaw == null -> null
                else -> runCatching { json.decodeFromString<LegacyFsSnapshot>(legacyRaw) }.getOrNull()
                    // A present-but-corrupt legacy snapshot is an error — never treat it as
                    // "nothing to migrate" and never initialize empty storage over it.
                    ?: throw IOException("Legacy notebook snapshot is corrupted")
            }
            if (legacy != null && (legacy.files.isNotEmpty() || legacy.directories.isNotEmpty())) {
                val directories = legacy.directories
                    .map(::normalizePathString)
                    .filter { it != "/" }
                    .toMutableSet()
                val files = mutableMapOf<String, FsFileEntry>()
                val uncommittedBlobs = mutableListOf<String>()

                try {
                    for ((rawPath, bytes) in legacy.files) {
                        val normalized = normalizePathString(rawPath)
                        if (normalized == "/") continue
                        generateParentPaths(normalized).forEach { parent ->
                            if (parent != "/") directories += parent
                        }
                        val blobKey = "${BLOB_KEY_PREFIX}${Uuid.random()}"
                        setStorageString(blobKey, Base64.encode(bytes))
                        uncommittedBlobs += blobKey
                        files[normalized] = FsFileEntry(
                            blobKey = blobKey,
                            size = bytes.size.toLong(),
                            lastModifiedAtMillis = clock(),
                            version = 1L,
                        )
                    }

                    writeIndex(FsIndex(revision = 1L, directories = directories, files = files))
                } catch (e: Throwable) {
                    // Roll back only the blobs created by this failed migration attempt.
                    uncommittedBlobs.forEach { blob -> runCatching { store.remove(blob) } }
                    throw e
                }
                // The legacy key is removed only after the new index committed, best-effort.
                runCatching { store.remove(LEGACY_V1_KEY) }
            } else {
                writeIndex(
                    FsIndex(
                        revision = 1L,
                        directories = seedDirectories
                            .map(::normalizePathString)
                            .filter { it != "/" }
                            .toSet(),
                    ),
                )
            }
        }
    }

    /**
     * Authoritative readability check used at browser boot: performs a strict index read
     * (including the single boot/migration retry) and throws on any corruption or storage
     * failure, so the loading shell can surface the error instead of running against a
     * fabricated empty notebook.
     */
    internal fun requireReadableIndex() {
        readStrictIndex()
    }

    /**
     * Authoritative metadata lookup for destructive decisions (e.g. prune checks): uses
     * only the strict index — never the lenient browsing fallback or seed index — so an
     * unreadable store can never masquerade as a confirmed-absent file.
     */
    internal fun metadataAuthoritative(path: Path): FileMetadata? {
        val normalized = normalizePathString(path.toString())
        val index = readStrictIndex()
        return when {
            normalized == "/" -> FileMetadata(isRegularFile = false, isDirectory = true)
            normalized in index.directories -> FileMetadata(isRegularFile = false, isDirectory = true)
            else -> index.files[normalized]?.let { entry ->
                FileMetadata(
                    isRegularFile = true,
                    isDirectory = false,
                    size = entry.size,
                    lastModifiedAtMillis = entry.lastModifiedAtMillis,
                )
            }
        }
    }

    internal fun invalidateCache() {
        cachedRawIndex = null
        cachedIndex = null
    }

    /**
     * Lenient index read for read-only browsing only. On unavailable or unreadable storage
     * falls back to the last good (or seed) index so the UI can still render — mutations
     * must use [readStrictIndex] instead, which never falls back.
     */
    private fun readIndex(): FsIndex {
        val raw = runCatching { store.getString(INDEX_KEY) }.getOrElse {
            return cachedIndex ?: FsIndex()
        }
        if (raw != null && raw == cachedRawIndex && cachedIndex != null) return cachedIndex!!
        if (raw == null) return cachedIndex ?: FsIndex()
        val decoded = runCatching { json.decodeFromString<FsIndex>(raw) }.getOrNull()
            // A malformed index is never adopted as authoritative state: keep the last good
            // index for browsing so it can never be silently overwritten later.
            ?: return cachedIndex ?: FsIndex()
        cachedRawIndex = raw
        cachedIndex = decoded
        return decoded
    }

    private fun writeIndex(index: FsIndex) {
        val raw = json.encodeToString(index)
        setStorageString(INDEX_KEY, raw)
        cachedRawIndex = raw
        cachedIndex = index
    }

    private fun decodeBlob(raw: String, path: Path): ByteArray = try {
        Base64.decode(raw)
    } catch (e: IllegalArgumentException) {
        throw IOException("Corrupted blob for file: $path", e)
    }

    private fun setStorageString(key: String, value: String) {
        try {
            store.setString(key, value)
        } catch (e: IOException) {
            throw e
        } catch (e: Throwable) {
            throw IOException("Failed to persist file: ${e.message}", e)
        }
    }

    private fun readLockRecord(): FsLockRecord? {
        val raw = strictGetString(LOCK_KEY) ?: return null
        // A present-but-corrupt lock record must fail closed: treating it as absent would
        // let two writers believe they each own the lease.
        return runCatching { json.decodeFromString<FsLockRecord>(raw) }.getOrNull()
            ?: throw IOException("Notebook storage lock record is corrupted")
    }

    private fun writeLockRecord() {
        val now = clock()
        store.setString(
            LOCK_KEY,
            json.encodeToString(FsLockRecord(lockOwner, now + LOCK_TTL_MILLIS)),
        )
    }

    /** Throws [IOException] when a foreign unexpired owner holds the lease or the grant fails. */
    private fun acquireLock() {
        val now = clock()
        val current = readLockRecord()
        if (current != null && current.owner != lockOwner && current.expiresAtMillis > now) {
            throw IOException("Notebook storage is locked by another session")
        }
        try {
            writeLockRecord()
        } catch (e: IOException) {
            throw e
        } catch (e: Throwable) {
            throw IOException("Failed to acquire notebook lock: ${e.message}", e)
        }
    }

    /** Re-verify ownership before committing; ownership loss is an error, never silent. */
    private fun verifyLockOwnership() {
        val record = readLockRecord()
        if (record?.owner != lockOwner) {
            throw IOException("Notebook storage lock was lost during mutation")
        }
    }

    private fun releaseLock() {
        runCatching {
            if (readLockRecord()?.owner == lockOwner) store.remove(LOCK_KEY)
        }
    }

    private fun mutateIndex(transform: (FsIndex) -> Pair<FsIndex, List<String>>) {
        acquireLock()
        try {
            val current = readStrictIndex()
            val (updated, blobsToDelete) = transform(current)
            if (updated === current) return
            val revised = updated.copy(revision = current.revision + 1L)
            verifyLockOwnership()
            writeIndex(revised)
            // Post-commit cleanup is strictly best-effort: a failing remove must never
            // propagate, so callers can never mistake it for a commit failure.
            val referenced = revised.files.values.mapTo(hashSetOf()) { it.blobKey }
            blobsToDelete.forEach { blobKey ->
                if (blobKey !in referenced) runCatching { store.remove(blobKey) }
            }
        } finally {
            releaseLock()
        }
    }

    private fun writeFileBytes(
        path: Path,
        bytes: ByteArray,
        mustCreate: Boolean,
        append: Boolean,
        mustExist: Boolean = false,
    ) {
        val normalized = normalizePath(path)
        validateWriteTarget(normalized, mustCreate = mustCreate, mustExist = mustExist)

        // The blob is staged first; it is deleted only if the index mutation fails before
        // commit. Post-commit cleanup failures can never reach this catch (they are
        // best-effort inside mutateIndex), so a committed blob is never removed here.
        var newBlobKey: String? = null
        try {
            mutateIndex { current ->
                validateWriteTarget(current, normalized, mustCreate = mustCreate, mustExist = mustExist)
                val currentExisting = current.files[normalized]
                // Append reads happen inside the same mutation as the write commit.
                val finalBytes = if (append && currentExisting != null) {
                    val existingRaw = strictGetString(currentExisting.blobKey)
                        ?: throw FileNotFoundException("Missing blob for file: $path")
                    decodeBlob(existingRaw, path) + bytes
                } else {
                    bytes
                }
                val blobKey = "${BLOB_KEY_PREFIX}${Uuid.random()}"
                setStorageString(blobKey, Base64.encode(finalBytes))
                newBlobKey = blobKey
                val updatedFiles = current.files.toMutableMap()
                updatedFiles[normalized] = FsFileEntry(
                    blobKey = blobKey,
                    size = finalBytes.size.toLong(),
                    lastModifiedAtMillis = clock(),
                    version = (currentExisting?.version ?: 0L) + 1L,
                )
                val updated = current.copy(files = updatedFiles)
                updated to listOfNotNull(currentExisting?.blobKey)
            }
        } catch (e: Exception) {
            newBlobKey?.let { blob -> runCatching { store.remove(blob) } }
            throw e
        }
    }

    private fun validateWriteTarget(
        normalized: String,
        mustCreate: Boolean,
        mustExist: Boolean,
    ) = validateWriteTarget(readIndex(), normalized, mustCreate, mustExist)

    private fun validateWriteTarget(
        index: FsIndex,
        normalized: String,
        mustCreate: Boolean,
        mustExist: Boolean,
    ) {
        if (normalized == "/") throw IOException("Cannot write to root")
        if (normalized in index.directories) throw IOException("Is a directory: $normalized")
        val parent = parentOf(normalized)
        when {
            parent == "/" -> Unit
            parent in index.files -> throw IOException("Parent is a file: $parent")
            parent !in index.directories -> throw FileNotFoundException("Parent directory does not exist: $parent")
        }
        val exists = normalized in index.files
        if (mustCreate && exists) throw IOException("File already exists: $normalized")
        if (mustExist && !exists) throw FileNotFoundException("No such file: $normalized")
    }

    override fun canonicalize(path: Path): Path {
        val normalized = normalizePath(path)
        val index = readIndex()
        if (normalized != "/" && normalized !in index.directories && normalized !in index.files) {
            throw FileNotFoundException("No such file: $path")
        }
        return normalized.toPath()
    }

    override fun metadataOrNull(path: Path): FileMetadata? {
        val normalized = normalizePath(path)
        val index = readIndex()
        return when {
            normalized == "/" || normalized in index.directories -> FileMetadata(
                isRegularFile = false,
                isDirectory = true,
            )

            normalized in index.files -> {
                val entry = index.files.getValue(normalized)
                FileMetadata(
                    isRegularFile = true,
                    isDirectory = false,
                    size = entry.size,
                    lastModifiedAtMillis = entry.lastModifiedAtMillis,
                )
            }

            else -> null
        }
    }

    override fun list(dir: Path): List<Path> = children(dir, readIndex())

    internal fun listAuthoritative(dir: Path): List<Path> = children(dir, readStrictIndex())

    private fun children(dir: Path, index: FsIndex): List<Path> {
        val normalizedDir = normalizePath(dir)
        if (normalizedDir in index.files) throw IOException("Not a directory: $dir")
        if (normalizedDir != "/" && normalizedDir !in index.directories) {
            throw FileNotFoundException("No such directory: $dir")
        }
        return (index.directories + index.files.keys)
            .filter { it != normalizedDir && parentOf(it) == normalizedDir }
            .distinct()
            .sorted()
            .map { it.toPath() }
    }

    override fun listOrNull(dir: Path): List<Path>? {
        val normalizedDir = normalizePath(dir)
        val index = readIndex()
        if (normalizedDir in index.files) return null
        if (normalizedDir != "/" && normalizedDir !in index.directories) return null
        return list(dir)
    }

    override fun source(file: Path): Source {
        val normalized = normalizePath(file)
        val index = readIndex()
        if (normalized == "/" || normalized in index.directories) throw IOException("Is a directory: $file")
        val entry = index.files[normalized] ?: throw FileNotFoundException("No such file: $file")
        val raw = strictGetString(entry.blobKey) ?: throw FileNotFoundException("Missing blob for file: $file")
        return Buffer().apply { write(decodeBlob(raw, file)) }
    }

    /** Commits a complete UTF-8 file with one index update while the caller holds the note lock. */
    fun writeUtf8Atomically(file: Path, content: String) {
        writeFileBytes(file, content.encodeToByteArray(), mustCreate = false, append = false)
    }

    override fun sink(file: Path, mustCreate: Boolean): Sink {
        val normalized = normalizePath(file)
        validateWriteTarget(normalized, mustCreate = mustCreate, mustExist = false)
        return PersistingSink {
            writeFileBytes(file, it, mustCreate = mustCreate, append = false)
        }
    }

    override fun appendingSink(file: Path, mustExist: Boolean): Sink {
        val normalized = normalizePath(file)
        validateWriteTarget(normalized, mustCreate = false, mustExist = mustExist)
        return PersistingSink {
            writeFileBytes(file, it, mustCreate = false, append = true, mustExist = mustExist)
        }
    }

    override fun openReadOnly(file: Path): FileHandle {
        val normalized = normalizePath(file)
        val index = readIndex()
        if (normalized == "/" || normalized in index.directories) throw IOException("Is a directory: $file")
        val entry = index.files[normalized] ?: throw FileNotFoundException("No such file: $file")
        val raw = strictGetString(entry.blobKey) ?: throw FileNotFoundException("Missing blob for file: $file")
        return InMemoryPersistingFileHandle(
            readWrite = false,
            initialBytes = decodeBlob(raw, file),
        ) {}
    }

    override fun openReadWrite(file: Path, mustCreate: Boolean, mustExist: Boolean): FileHandle {
        val normalized = normalizePath(file)
        validateWriteTarget(normalized, mustCreate = mustCreate, mustExist = mustExist)
        val existing = readIndex().files[normalized]
        val initialBytes = existing?.let { entry ->
            val raw = strictGetString(entry.blobKey)
                ?: throw FileNotFoundException("Missing blob for file: $file")
            decodeBlob(raw, file)
        } ?: ByteArray(0)
        var pendingMustCreate = mustCreate
        return InMemoryPersistingFileHandle(
            readWrite = true,
            initialBytes = initialBytes,
            initialDirty = existing == null,
        ) { bytes ->
            writeFileBytes(file, bytes, mustCreate = pendingMustCreate, append = false)
            pendingMustCreate = false
        }
    }

    override fun createDirectory(dir: Path, mustCreate: Boolean) {
        val normalized = normalizePath(dir)
        mutateIndex { current ->
            if (normalized == "/") {
                if (mustCreate) throw IOException("Cannot create root")
                return@mutateIndex current to emptyList()
            }
            val parent = parentOf(normalized)
            if (parent != "/" && parent !in current.directories) {
                throw IOException("Parent directory does not exist")
            }
            if (normalized in current.files) throw IOException("File exists at $dir")
            if (normalized in current.directories) {
                if (mustCreate) throw IOException("Directory already exists: $dir")
                return@mutateIndex current to emptyList()
            }
            current.copy(directories = current.directories + normalized) to emptyList()
        }
    }

    override fun atomicMove(source: Path, target: Path) {
        val src = normalizePath(source)
        val dst = normalizePath(target)
        mutateIndex { current ->
            val sourceFile = current.files[src]
            val sourceIsDirectory = src in current.directories
            if (src == dst) {
                if (sourceFile == null && !sourceIsDirectory && src != "/") {
                    throw FileNotFoundException("No such file or directory: $source")
                }
                return@mutateIndex current to emptyList()
            }
            val targetParent = parentOf(dst)
            if (targetParent != "/" && targetParent !in current.directories) {
                throw FileNotFoundException("Parent directory does not exist: $targetParent")
            }

            when {
                sourceFile != null -> {
                    if (dst == "/" || dst in current.directories) {
                        throw IOException("Cannot replace directory with file")
                    }
                    val replacedBlob = current.files[dst]?.blobKey
                    val files = current.files.toMutableMap()
                    files.remove(src)
                    files[dst] = sourceFile.copy(
                        lastModifiedAtMillis = clock(),
                        version = maxOf(sourceFile.version, current.files[dst]?.version ?: 0L) + 1L,
                    )
                    current.copy(files = files) to listOfNotNull(replacedBlob)
                }

                sourceIsDirectory -> {
                    if (dst == "/" || dst in current.files || dst in current.directories || dst.startsWith("$src/")) {
                        throw IOException("Cannot move directory to $target")
                    }
                    val directories = current.directories.map { directory ->
                        when {
                            directory == src -> dst
                            directory.startsWith("$src/") -> dst + directory.removePrefix(src)
                            else -> directory
                        }
                    }.toSet()
                    val files = current.files.mapKeys { (path, _) ->
                        if (path.startsWith("$src/")) dst + path.removePrefix(src) else path
                    }
                    current.copy(directories = directories, files = files) to emptyList()
                }

                else -> throw FileNotFoundException("No such file or directory: $source")
            }
        }
    }

    override fun delete(path: Path, mustExist: Boolean) {
        val normalized = normalizePath(path)
        mutateIndex { current ->
            if (normalized == "/") throw IOException("Cannot delete root")
            val fileEntry = current.files[normalized]
            when {
                fileEntry != null -> {
                    val files = current.files.toMutableMap()
                    files.remove(normalized)
                    current.copy(files = files) to listOf(fileEntry.blobKey)
                }

                normalized in current.directories -> {
                    val prefix = "$normalized/"
                    if (current.directories.any { it.startsWith(prefix) } || current.files.keys.any { it.startsWith(prefix) }) {
                        throw IOException("Directory not empty: $path")
                    }
                    current.copy(directories = current.directories - normalized) to emptyList()
                }

                mustExist -> throw FileNotFoundException("No such file: $path")
                else -> current to emptyList()
            }
        }
    }

    override fun createSymlink(source: Path, target: Path) {
        throw IOException("Symlinks are not supported")
    }

    private inner class PersistingSink(
        private val commit: (ByteArray) -> Unit,
    ) : Sink {
        private val buffer = Buffer()
        private var closed = false

        override fun write(source: Buffer, byteCount: Long) {
            if (closed) throw IOException("Sink is closed")
            buffer.write(source, byteCount)
        }

        override fun flush() {
            if (closed) throw IOException("Sink is closed")
        }

        override fun timeout(): Timeout = Timeout.NONE

        override fun close() {
            if (closed) return
            closed = true
            commit(buffer.readByteArray())
        }
    }

    private inner class InMemoryPersistingFileHandle(
        readWrite: Boolean,
        initialBytes: ByteArray,
        initialDirty: Boolean = false,
        private val onCommit: (ByteArray) -> Unit,
    ) : FileHandle(readWrite) {
        private var bytes = initialBytes.copyOf()
        private var dirty = initialDirty

        override fun protectedRead(fileOffset: Long, array: ByteArray, arrayOffset: Int, byteCount: Int): Int {
            if (byteCount == 0) return 0
            if (fileOffset >= bytes.size) return -1
            val count = minOf(byteCount.toLong(), bytes.size.toLong() - fileOffset).toInt()
            bytes.copyInto(
                destination = array,
                destinationOffset = arrayOffset,
                startIndex = fileOffset.toInt(),
                endIndex = fileOffset.toInt() + count,
            )
            return count
        }

        override fun protectedWrite(fileOffset: Long, array: ByteArray, arrayOffset: Int, byteCount: Int) {
            val end = fileOffset + byteCount
            if (end > Int.MAX_VALUE) throw IOException("File is too large")
            if (end > bytes.size) bytes = bytes.copyOf(end.toInt())
            array.copyInto(
                destination = bytes,
                destinationOffset = fileOffset.toInt(),
                startIndex = arrayOffset,
                endIndex = arrayOffset + byteCount,
            )
            dirty = true
        }

        override fun protectedFlush() {
            if (readWrite && dirty) {
                onCommit(bytes)
                dirty = false
            }
        }

        override fun protectedResize(size: Long) {
            if (size > Int.MAX_VALUE) throw IOException("File is too large")
            if (size != bytes.size.toLong()) {
                bytes = bytes.copyOf(size.toInt())
                dirty = true
            }
        }

        override fun protectedSize(): Long = bytes.size.toLong()

        override fun protectedClose() {
            protectedFlush()
        }
    }

    private companion object {
        const val LOCK_TTL_MILLIS = 2_000L

        fun parentOf(normalized: String): String =
            normalized.substringBeforeLast('/', missingDelimiterValue = "").ifEmpty { "/" }

        fun generateParentPaths(normalized: String): List<String> {
            val result = mutableListOf<String>()
            var current = parentOf(normalized)
            while (true) {
                result += current
                if (current == "/") break
                current = parentOf(current)
            }
            return result
        }
    }
}

private fun normalizePath(path: Path): String = normalizePathString(path.toString())

private fun normalizePathString(rawPath: String): String {
    var value = rawPath.replace('\\', '/')
    if (value.isEmpty() || value == ".") value = "/"
    if (!value.startsWith("/")) value = "/$value"
    value = value.toPath().normalized().toString().replace('\\', '/')
    if (value.isEmpty()) value = "/"
    if (!value.startsWith("/")) value = "/$value"
    return if (value == "/") value else value.trimEnd('/').ifEmpty { "/" }
}

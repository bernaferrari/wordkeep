package com.bernaferrari.wordkeep.util

import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant
import okio.Buffer
import okio.FileSystem
import okio.Path
import com.bernaferrari.wordkeep.util.platformFileSystem

/**
 * Simple ZIP file writer that works across platforms.
 * Creates a ZIP file containing the specified files using pure Kotlin.
 */
class ZipWriter(
    private val outputPath: Path? = null,
    private val fileSystem: FileSystem = platformFileSystem
) {
    private val entries = mutableListOf<ZipEntry>()

    private data class ZipEntry(
        val name: String,
        val compressedData: ByteArray,
        val crc: Long,
        val compressedSize: Long,
        val uncompressedSize: Long,
        val modificationTime: Long
    )

    /**
     * Add a file to the ZIP.
     */
    fun addFile(name: String, filePath: Path) {
        if (fileSystem.metadataOrNull(filePath)?.isRegularFile != true) return

        val data = fileSystem.read(filePath) { readByteArray() }
        val modTime = try {
            fileSystem.metadata(filePath).lastModifiedAtMillis ?: nowMillis()
        } catch (e: Exception) {
            nowMillis()
        }
        addData(name, data, modTime)
    }

    /**
     * Add data directly to the ZIP.
     */
    fun addData(name: String, data: ByteArray, modificationTime: Long = nowMillis()) {
        val crc = crc32(data)
        val storedData = data.copyOf()

        entries.add(
            ZipEntry(
                name = name.replace("\\", "/"),
                compressedData = storedData,
                crc = crc,
                compressedSize = storedData.size.toLong(),
                uncompressedSize = data.size.toLong(),
                modificationTime = modificationTime
            )
        )
    }

    /**
     * Add a directory and all its contents recursively.
     */
    fun addDirectory(basePath: String, directoryPath: Path) {
        if (!fileSystem.exists(directoryPath)) return

        try {
            fileSystem.listRecursively(directoryPath).forEach { path ->
                try {
                    if (fileSystem.metadataOrNull(path)?.isRegularFile == true) {
                        val dirPathStr = directoryPath.toString().replace('\\', '/').trimEnd('/')
                        val pathStr = path.toString().replace('\\', '/').trimEnd('/')
                        val relativePath = if (pathStr.startsWith("$dirPathStr/")) {
                            pathStr.removePrefix("$dirPathStr/")
                        } else {
                            path.name
                        }
                        val zipPath =
                            if (basePath.isNotEmpty()) "${basePath.trimEnd('/')}/$relativePath" else relativePath
                        addFile(zipPath, path)
                    }
                } catch (e: Exception) {
                    // Skip files we can't read
                }
            }
        } catch (e: Exception) {
            // Directory listing failed
        }
    }

    /**
     * Generate the ZIP file bytes in memory.
     */
    fun toByteArray(): ByteArray {
        val output = Buffer()
        val localHeaderOffsets = mutableListOf<Long>()

        // Write local file headers and data
        entries.forEach { entry ->
            localHeaderOffsets.add(output.size)
            writeLocalFileHeader(output, entry)
        }

        // Central directory
        val centralDirStart = output.size

        entries.forEachIndexed { index, entry ->
            writeCentralDirectoryHeader(output, entry, localHeaderOffsets[index])
        }

        val centralDirSize = output.size - centralDirStart

        // End of central directory record
        writeEndOfCentralDirectory(output, entries.size, centralDirSize, centralDirStart)

        return output.readByteArray()
    }

    /**
     * Write the ZIP file.
     */
    fun write() {
        val target = checkNotNull(outputPath) { "outputPath is required when writing to the file system" }
        fileSystem.write(target) {
            write(toByteArray())
        }
    }

    private fun writeLocalFileHeader(output: Buffer, entry: ZipEntry) {
        val nameBytes = entry.name.encodeToByteArray()
        val (modTime, modDate) = dosDateTime(entry.modificationTime)

        output.writeIntLe(0x04034b50L)  // Local file header signature
        output.writeShortLe(20)         // Version needed to extract
        output.writeShortLe(0x0800)     // General purpose bit flag (UTF-8)
        output.writeShortLe(0)          // Compression method (stored)
        output.writeShortLe(modTime)    // Last modified time
        output.writeShortLe(modDate)    // Last modified date
        output.writeIntLe(entry.crc)    // CRC-32
        output.writeIntLe(entry.compressedSize) // Compressed size
        output.writeIntLe(entry.uncompressedSize) // Uncompressed size
        output.writeShortLe(nameBytes.size) // File name length
        output.writeShortLe(0)          // Extra field length
        output.write(nameBytes)         // File name
        output.write(entry.compressedData) // Compressed data
    }

    private fun writeCentralDirectoryHeader(
        output: Buffer,
        entry: ZipEntry,
        localHeaderOffset: Long
    ) {
        val nameBytes = entry.name.encodeToByteArray()
        val (modTime, modDate) = dosDateTime(entry.modificationTime)

        output.writeIntLe(0x02014b50)   // Central directory header signature
        output.writeShortLe(20)         // Version made by
        output.writeShortLe(20)         // Version needed to extract
        output.writeShortLe(0x0800)     // General purpose bit flag (UTF-8)
        output.writeShortLe(0)          // Compression method (stored)
        output.writeShortLe(modTime)    // Last modified time
        output.writeShortLe(modDate)    // Last modified date
        output.writeIntLe(entry.crc)    // CRC-32
        output.writeIntLe(entry.compressedSize)
        output.writeIntLe(entry.uncompressedSize)
        output.writeShortLe(nameBytes.size)
        output.writeShortLe(0)          // Extra field length
        output.writeShortLe(0)          // File comment length
        output.writeShortLe(0)          // Disk number start
        output.writeShortLe(0)          // Internal file attributes
        output.writeIntLe(0)            // External file attributes
        output.writeIntLe(localHeaderOffset)
        output.write(nameBytes)
    }

    private fun writeEndOfCentralDirectory(
        output: Buffer,
        entryCount: Int,
        centralDirSize: Long,
        centralDirStart: Long
    ) {
        output.writeIntLe(0x06054b50)   // End of central directory signature
        output.writeShortLe(0)          // Number of this disk
        output.writeShortLe(0)          // Disk where central directory starts
        output.writeShortLe(entryCount) // Number of central directory records on this disk
        output.writeShortLe(entryCount) // Total number of central directory records
        output.writeIntLe(centralDirSize) // Size of central directory
        output.writeIntLe(centralDirStart) // Offset of central directory
        output.writeShortLe(0)          // Comment length
    }

    private fun dosDateTime(timestamp: Long): Pair<Int, Int> {
        val local = Instant.fromEpochMilliseconds(timestamp)
            .toLocalDateTime(TimeZone.currentSystemDefault())
        val year = local.year.coerceIn(1980, 2107)
        val dosTime = (local.hour shl 11) or (local.minute shl 5) or (local.second / 2)
        val dosDate = ((year - 1980) shl 9) or ((local.month.ordinal + 1) shl 5) or local.day

        return dosTime to dosDate
    }

    // CRC32 implementation
    private fun crc32(data: ByteArray): Long {
        var crc = 0xFFFFFFFFL
        for (byte in data) {
            crc = crc xor (byte.toInt() and 0xFF).toLong()
            for (i in 0 until 8) {
                crc = if ((crc and 1) != 0L) (crc ushr 1) xor 0xEDB88320L else crc ushr 1
            }
        }
        return crc xor 0xFFFFFFFFL
    }
}


// Extension functions for little-endian writing
private fun Buffer.writeShortLe(value: Int) {
    writeByte(value and 0xFF)
    writeByte((value shr 8) and 0xFF)
}

private fun Buffer.writeIntLe(value: Long) {
    writeByte((value and 0xFF).toInt())
    writeByte(((value shr 8) and 0xFF).toInt())
    writeByte(((value shr 16) and 0xFF).toInt())
    writeByte(((value shr 24) and 0xFF).toInt())
}

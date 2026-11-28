package com.bernaferrari.wordkeep.data.local.db

import androidx.room3.Room
import androidx.room3.RoomDatabase
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSHomeDirectory
import platform.Foundation.NSUserDomainMask

@OptIn(ExperimentalForeignApi::class)
fun getNoteMetadataDatabaseBuilder(): RoomDatabase.Builder<NoteMetadataDatabase> {
    val fileManager = NSFileManager.defaultManager
    val dbDir = fileManager.URLForDirectory(
        directory = NSApplicationSupportDirectory,
        inDomain = NSUserDomainMask,
        appropriateForURL = null,
        create = true,
        error = null,
    )?.path
        ?: fileManager.URLForDirectory(
            directory = NSDocumentDirectory,
            inDomain = NSUserDomainMask,
            appropriateForURL = null,
            create = true,
            error = null,
        )?.path
        ?: NSHomeDirectory()
    return Room.databaseBuilder<NoteMetadataDatabase>(
        name = "$dbDir/note_metadata.db"
    )
}

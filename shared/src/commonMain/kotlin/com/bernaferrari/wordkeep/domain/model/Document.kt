package com.bernaferrari.wordkeep.domain.model

import com.bernaferrari.wordkeep.data.local.db.titleFromPath
import okio.Path

data class Document(
    val path: Path,
    val title: String = "",
    val content: String = "",
    val format: DocumentFormat = DocumentFormat.PLAINTEXT,
    val lastModified: Long = 0L,
    val isFavorite: Boolean = false
) {
    val name: String get() = path.name
    val extension: String
        get() {
            val dot = name.lastIndexOf('.')
            return if (dot > 0 && dot < name.lastIndex) name.substring(dot + 1).lowercase() else ""
        }
    val absolutePath: String get() = path.toString()

    companion object {
        fun createNew(path: Path, format: DocumentFormat = DocumentFormat.PLAINTEXT): Document {
            return Document(
                path = path,
                title = titleFromPath(path.toString()),
                format = format,
                lastModified = 0L // Will be set on save
            )
        }

        fun fromPath(path: Path): Document {
            val name = path.name
            val dot = name.lastIndexOf('.')
            val extension = if (dot > 0 && dot < name.lastIndex) name.substring(dot + 1) else ""
            return Document(
                path = path,
                title = titleFromPath(path.toString()),
                format = if (name.equals("todo.txt", ignoreCase = true)) DocumentFormat.TODOTXT
                else DocumentFormat.fromExtension(extension),
                lastModified = 0L // Needs to be loaded from filesystem
            )
        }
    }
}

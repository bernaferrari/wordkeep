package com.bernaferrari.wordkeep.domain.model

import okio.Path

fun titleFromPath(path: String): String {
    val fileName = path.substringAfterLast('/').substringAfterLast('\\')
    val dotIndex = fileName.lastIndexOf('.')
    return if (dotIndex > 0 && dotIndex < fileName.length - 1) {
        fileName.substring(0, dotIndex)
    } else {
        fileName
    }
}

internal data class TitleRenameResult(
    val document: Document?,
    val updatedTitleInput: String,
    val updatedPath: Path? = null
)

internal suspend fun commitTitleRenameIfNeeded(
    titleInput: String,
    document: Document?,
    renameDocument: suspend (Document, String) -> Path?
): TitleRenameResult {
    if (document == null) {
        return TitleRenameResult(document = null, updatedTitleInput = titleInput)
    }

    val trimmedTitle = titleInput.trim()
    if (trimmedTitle.isBlank()) {
        return TitleRenameResult(
            document = document.copy(title = ""),
            updatedTitleInput = ""
        )
    }

    val targetName = buildTargetName(trimmedTitle, document.name)
    if (targetName == document.name) {
        return TitleRenameResult(
            document = document.copy(title = trimmedTitle),
            updatedTitleInput = trimmedTitle
        )
    }

    val renamedPath = renameDocument(document, targetName)
    if (renamedPath == null) {
        return TitleRenameResult(document = document, updatedTitleInput = trimmedTitle)
    }
    val updatedTitle = titleFromPath(renamedPath.toString())

    return TitleRenameResult(
        document = document.copy(path = renamedPath, title = updatedTitle),
        updatedTitleInput = updatedTitle,
        updatedPath = renamedPath
    )
}

internal fun buildTargetName(title: String, currentFileName: String): String {
    val fallbackBase = titleFromPath(currentFileName).ifBlank { "Untitled" }
    val sanitizedTitle = title
        .replace('/', ' ')
        .replace('\\', ' ')
        .replace(Regex("[\\u0000-\\u001F]"), " ")
        .trim()
        .let { if (it.isBlank() || it == "." || it == "..") fallbackBase else it }

    val currentExt = safeExtension(currentFileName)
    if (currentExt.isBlank()) return sanitizedTitle
    if (sanitizedTitle.endsWith(".$currentExt", ignoreCase = true)) return sanitizedTitle
    return "$sanitizedTitle.$currentExt"
}

private fun safeExtension(fileName: String): String {
    val dotIndex = fileName.lastIndexOf('.')
    return if (dotIndex > 0 && dotIndex < fileName.length - 1) {
        fileName.substring(dotIndex + 1)
    } else {
        ""
    }
}

package com.bernaferrari.wordkeep.ui.viewmodel

import com.bernaferrari.wordkeep.data.repository.EditorDraft
import com.bernaferrari.wordkeep.data.repository.EditorDraftStore
import com.bernaferrari.wordkeep.data.repository.buildConflictCopyName
import com.bernaferrari.wordkeep.domain.model.Document
import com.bernaferrari.wordkeep.domain.repository.ConflictPolicy
import com.bernaferrari.wordkeep.domain.repository.DocumentSaveResult
import com.bernaferrari.wordkeep.domain.repository.IDocumentRepository
import okio.Path.Companion.toPath

/** Always journal against the last acknowledged snapshot, including edits made during a save. */
internal fun EditorDraftStore.record(document: Document, text: String) {
    val path = document.path.toString()
    if (text == document.content) remove(path)
    else put(path, EditorDraft(base = document.content, text = text))
}

/**
 * Writes [local] into the conflict recovery copy without ever overwriting an externally
 * changed copy: a copy identical to the request is reused, a copy differing from the last
 * successfully written snapshot (or a vanished one) is left untouched and a new unique
 * sibling is created instead, otherwise the copy is updated guarded by FAIL_ON_CONFLICT.
 */
internal suspend fun IDocumentRepository.ensureConflictCopy(conflict: EditorConflictState, local: String): Document? {
    val copyPath = conflict.conflictCopyPath
    if (copyPath != null) {
        val loaded = loadDocument(copyPath)
        if (loaded != null) {
            if (loaded.content == local) return loaded
            if (loaded.content == conflict.localContent) {
                when (val result = saveDocument(
                    document = loaded,
                    content = local,
                    conflictPolicy = ConflictPolicy.FAIL_ON_CONFLICT,
                    existingConflictCopyPath = copyPath,
                )) {
                    is DocumentSaveResult.Saved -> return result.document
                    is DocumentSaveResult.Failed -> return null
                    is DocumentSaveResult.Conflict -> Unit // raced — fall through to a new sibling
                }
            }
            // else: externally edited — never overwrite, create a unique sibling below.
        }
    }
    val parent = conflict.diskDocument.path.parent ?: ".".toPath()
    return createDocument(
        parent / buildConflictCopyName(conflict.diskDocument.path.name),
        local,
    )
}

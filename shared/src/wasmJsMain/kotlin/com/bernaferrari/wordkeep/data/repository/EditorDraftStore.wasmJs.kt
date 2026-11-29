package com.bernaferrari.wordkeep.data.repository

import kotlinx.browser.sessionStorage
import org.w3c.dom.get
import org.w3c.dom.set
import kotlinx.serialization.json.Json

private const val DRAFT_KEY_PREFIX = "wordkeep.editor.draft.v1."

/**
 * sessionStorage-backed editor draft journal. Every access is failure-tolerant: quota,
 * security, and decode errors must never crash the editor — worst case the draft is lost,
 * never the note.
 */
private object SessionStorageEditorDraftStore : EditorDraftStore {
    private val json = Json { ignoreUnknownKeys = true }

    override fun get(path: String): EditorDraft? = runCatching {
        val raw = sessionStorage[DRAFT_KEY_PREFIX + path] ?: return null
        runCatching { json.decodeFromString<EditorDraft>(raw) }.getOrNull()
    }.getOrNull()

    override fun put(path: String, draft: EditorDraft) {
        runCatching {
            sessionStorage[DRAFT_KEY_PREFIX + path] = json.encodeToString(draft)
        }
    }

    override fun remove(path: String) {
        runCatching { sessionStorage.removeItem(DRAFT_KEY_PREFIX + path) }
    }
}

internal actual val platformEditorDraftStore: EditorDraftStore = SessionStorageEditorDraftStore

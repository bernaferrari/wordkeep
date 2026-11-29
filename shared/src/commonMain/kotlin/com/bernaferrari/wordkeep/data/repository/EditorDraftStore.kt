package com.bernaferrari.wordkeep.data.repository

import kotlinx.serialization.Serializable

/**
 * Same-tab reload recovery journal for editor text. Scoped strictly per path — a draft must
 * never be applied to a different note. Native platforms use a no-op store; the browser
 * implementation uses window.sessionStorage so nothing survives the tab or blocks other tabs.
 */
@Serializable
internal data class EditorDraft(val base: String, val text: String)

internal interface EditorDraftStore {
    fun get(path: String): EditorDraft?
    fun put(path: String, draft: EditorDraft)
    fun remove(path: String)
}

internal object NoOpEditorDraftStore : EditorDraftStore {
    override fun get(path: String): EditorDraft? = null
    override fun put(path: String, draft: EditorDraft) {}
    override fun remove(path: String) {}
}

internal expect val platformEditorDraftStore: EditorDraftStore

package com.bernaferrari.wordkeep.data.repository

import kotlinx.browser.sessionStorage
import org.w3c.dom.get
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Round trip against the REAL browser sessionStorage — the same backend the reload
 * recovery depends on. Uses one unique disposable key and never touches the rest of
 * the origin's storage.
 */
class SessionStorageEditorDraftStoreTest {
    @Test
    fun draftRoundTripsThroughRealSessionStorage() {
        val path = "/test/disposable-draft-key-${kotlin.random.Random.nextInt()}.md"
        val store = platformEditorDraftStore
        try {
            assertNull(store.get(path), "nothing may exist before the test writes")

            store.put(path, EditorDraft(base = "persisted base", text = "typed but unsaved"))

            assertEquals(
                EditorDraft(base = "persisted base", text = "typed but unsaved"),
                store.get(path),
                "the journal must survive exactly as written",
            )
            // The raw key lives in the real session storage backend, namespaced per path.
            val raw = sessionStorage["wordkeep.editor.draft.v1.$path"].orEmpty()
            kotlin.test.assertTrue("persisted base" in raw && "typed but unsaved" in raw,
                "draft must be persisted in real sessionStorage: $raw")

            store.remove(path)
            assertNull(store.get(path), "remove must clear the journal")
        } finally {
            // Only the disposable key is ever cleaned up — never the origin storage.
            store.remove(path)
        }
    }
}

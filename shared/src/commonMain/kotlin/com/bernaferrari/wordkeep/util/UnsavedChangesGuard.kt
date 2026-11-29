package com.bernaferrari.wordkeep.util

/**
 * Browser-only dirty guard: while enabled, web platforms register a beforeunload handler
 * warning about unsaved editor text; native platforms are no-ops. Not a promise against
 * forced kills — the draft journal covers those.
 */
internal expect fun setEditorUnsavedChangesGuard(enabled: Boolean)

// Refcounted pairs: overlapping editor screens (full-screen plus dialog) must not clear
// each other's guard when one of them closes or navigates.
private var editorGuardRefCount = 0

internal fun acquireEditorUnsavedChangesGuard() {
    editorGuardRefCount++
    if (editorGuardRefCount == 1) setEditorUnsavedChangesGuard(true)
}

internal fun releaseEditorUnsavedChangesGuard() {
    if (editorGuardRefCount > 0) editorGuardRefCount--
    if (editorGuardRefCount == 0) setEditorUnsavedChangesGuard(false)
}

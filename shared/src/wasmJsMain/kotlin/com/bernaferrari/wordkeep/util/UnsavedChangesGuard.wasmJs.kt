package com.bernaferrari.wordkeep.util

private fun setBeforeUnloadHandler(enabled: Boolean): Unit = js(
    """{
    if (enabled) {
        if (!globalThis.__wordkeepBeforeUnload) {
            globalThis.__wordkeepBeforeUnload = function (e) {
                e.preventDefault();
                e.returnValue = '';
            };
            globalThis.addEventListener('beforeunload', globalThis.__wordkeepBeforeUnload);
        }
    } else if (globalThis.__wordkeepBeforeUnload) {
        globalThis.removeEventListener('beforeunload', globalThis.__wordkeepBeforeUnload);
        globalThis.__wordkeepBeforeUnload = undefined;
    }
}""",
)

internal actual fun setEditorUnsavedChangesGuard(enabled: Boolean) {
    runCatching { setBeforeUnloadHandler(enabled) }
}

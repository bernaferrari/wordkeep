package com.bernaferrari.wordkeep.data.repository

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import okio.IOException

private fun requestWebLock(granted: ((() -> Unit) -> Unit), failed: (String) -> Unit): Unit = js(
    """{
    if (!globalThis.navigator?.locks) {
        failed('Browser notebook locking requires a secure context');
        return;
    }
    navigator.locks.request('wordkeep.notebook.v2', () => new Promise(resolve => granted(() => resolve())))
        .catch(e => failed(String(e)));
}""",
)

/**
 * Browser cross-tab mutual exclusion for every note mutation, backed by the real Web Locks
 * API (`navigator.locks`). localStorage has no compare-and-swap, so without this two tabs
 * can interleave index writes and destroy each other's notes. Browsers without Web Locks
 * (insecure contexts) fail loudly — silent unsafe writes are never acceptable.
 */
internal actual suspend fun <T> withPlatformNoteLock(block: suspend () -> T): T {
    val grant = CompletableDeferred<() -> Unit>()
    requestWebLock(
        granted = { release ->
            // If the caller was cancelled before the grant arrived, complete() fails and the
            // lock is released immediately instead of being held forever.
            if (!grant.complete(release)) release()
        },
        failed = { message -> grant.completeExceptionally(IOException(message)) },
    )

    val release = try {
        grant.await()
    } catch (e: CancellationException) {
        // Cancel the deferred itself: otherwise a late grant would still complete() it
        // successfully and nobody would ever invoke the release, leaking the lock for
        // the entire browser session. With the deferred cancelled, complete() fails in
        // the grant callback and the lock is released immediately upon arrival.
        grant.cancel()
        // The grant may have landed concurrently with the cancellation: recover the release
        // function from the completed deferred so the lock is never leaked.
        runCatching { grant.getCompleted() }.getOrNull()?.invoke()
        throw e
    }

    try {
        return block()
    } finally {
        release()
    }
}

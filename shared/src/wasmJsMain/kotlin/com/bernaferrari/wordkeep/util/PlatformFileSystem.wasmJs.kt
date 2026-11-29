package com.bernaferrari.wordkeep.util

import com.bernaferrari.wordkeep.data.local.BrowserStorage
import kotlinx.browser.window
import okio.FileSystem
import okio.Path.Companion.toPath

private object BrowserKeyValueStore : KeyValueStore {
    override fun getString(key: String): String? = BrowserStorage.getString(key)

    override fun setString(key: String, value: String) {
        BrowserStorage.setString(key, value)
    }

    override fun remove(key: String) {
        BrowserStorage.remove(key)
    }
}

private var storageInitialized = false

private val keyValueFileSystem by lazy(LazyThreadSafetyMode.NONE) {
    KeyValueFileSystem(BrowserKeyValueStore).also { storageInitialized = true }
}

private val storageEventWiring = runCatching {
    window.addEventListener("storage", {
        // Never construct the filesystem from a storage event — boot must happen inside the lock.
        if (storageInitialized) keyValueFileSystem.invalidateCache()
    })
}

actual val platformFileSystem: FileSystem
    get() = keyValueFileSystem

/**
 * Initializes browser note storage inside the cross-tab Web Lock so two tabs opening the
 * app concurrently cannot race the v1→v2 migration. Must be called before the app mounts;
 * callers surface failures as a readable error instead of a permanent spinner.
 */
suspend fun bootPlatformFileSystem() {
    com.bernaferrari.wordkeep.data.repository.withPlatformNoteLock {
        // First touch constructs the filesystem and runs boot/migration inside the lock,
        // then strictly verifies the index is actually readable — corrupted storage must
        // surface as a boot error on the loading shell rather than letting the app run
        // against a fabricated empty notebook and prune real metadata.
        keyValueFileSystem.requireReadableIndex()
    }
}

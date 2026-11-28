package com.bernaferrari.wordkeep.util

import com.bernaferrari.wordkeep.data.local.BrowserStorage
import kotlinx.browser.window
import okio.FileSystem

private object BrowserKeyValueStore : KeyValueStore {
    override fun getString(key: String): String? = BrowserStorage.getString(key)

    override fun setString(key: String, value: String) {
        BrowserStorage.setString(key, value)
    }

    override fun remove(key: String) {
        BrowserStorage.remove(key)
    }
}

private val keyValueFileSystem = KeyValueFileSystem(BrowserKeyValueStore)

private val storageEventWiring = runCatching {
    window.addEventListener("storage", {
        keyValueFileSystem.invalidateCache()
    })
}

actual val platformFileSystem: FileSystem = keyValueFileSystem

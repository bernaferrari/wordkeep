package com.bernaferrari.wordkeep.data.repository

import com.bernaferrari.wordkeep.data.local.BrowserStorage
import com.bernaferrari.wordkeep.domain.repository.IFavoritesRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.koin.core.annotation.Single

@Single(binds = [IFavoritesRepository::class])
internal class WasmFavoritesRepository : IFavoritesRepository {
    private val json = Json { ignoreUnknownKeys = true }

    private fun loadStoredPaths(key: String): List<String> =
        BrowserStorage.getString(key)?.let { json.decodeFromString<List<String>>(it) }.orEmpty()

    private fun loadList(key: String): List<String> =
        runCatching { loadStoredPaths(key) }.getOrDefault(emptyList())

    private fun loadSet(key: String): Set<String> = loadList(key).toSet()

    private val favoritesState = MutableStateFlow(loadSet(FAV_KEY))
    private val recentState = MutableStateFlow(loadList(RECENT_KEY))

    override val favorites: Flow<Set<String>> = favoritesState.asStateFlow()
    override val recentFiles: Flow<List<String>> = recentState.asStateFlow()

    override fun isFavorite(path: String): Flow<Boolean> = favorites.map { it.contains(path) }

    override suspend fun toggleFavorite(path: String) {
        favoritesState.value = loadSet(FAV_KEY).toMutableSet().apply {
            if (contains(path)) remove(path) else add(path)
        }
        persistFav()
    }

    override suspend fun addFavorite(path: String) {
        favoritesState.value = loadSet(FAV_KEY) + path
        persistFav()
    }

    override suspend fun removeFavorite(path: String) {
        favoritesState.value = loadSet(FAV_KEY) - path
        persistFav()
    }

    override suspend fun updatePath(oldPath: String, newPath: String) {
        val favorites = loadStoredPaths(FAV_KEY).toSet()
        val updatedFavorites = favorites.map { it.replaceMovedPath(oldPath, newPath) }.toSet()
        if (updatedFavorites != favorites) {
            BrowserStorage.setString(FAV_KEY, json.encodeToString(updatedFavorites.toList()))
        }
        favoritesState.value = updatedFavorites

        val recents = loadStoredPaths(RECENT_KEY)
        val updatedRecents = recents.map { it.replaceMovedPath(oldPath, newPath) }
        if (updatedRecents != recents) {
            BrowserStorage.setString(RECENT_KEY, json.encodeToString(updatedRecents))
        }
        recentState.value = updatedRecents
    }

    override suspend fun recordFileAccess(path: String) {
        val latest = loadList(RECENT_KEY)
        recentState.value = listOf(path) + latest.filter { it != path }.take(9)
        runCatching { BrowserStorage.setString(RECENT_KEY, json.encodeToString(recentState.value)) }
    }

    override suspend fun clearRecentFiles() {
        recentState.value = emptyList()
        runCatching { BrowserStorage.setString(RECENT_KEY, "[]") }
    }

    private fun persistFav() {
        runCatching { BrowserStorage.setString(FAV_KEY, json.encodeToString(favoritesState.value.toList())) }
    }

    private companion object {
        const val FAV_KEY = "markor.web.favorites.v1"
        const val RECENT_KEY = "markor.web.recent.v1"
    }
}

private fun String.replaceMovedPath(oldPath: String, newPath: String): String = when {
    this == oldPath -> newPath
    this.startsWith("$oldPath/") -> newPath + this.removePrefix(oldPath)
    else -> this
}

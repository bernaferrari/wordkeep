package com.bernaferrari.wordkeep.domain.repository

import com.bernaferrari.wordkeep.domain.model.AssetInfo
import okio.Path

interface IAssetRepository {
    fun getAssetsFolderPath(filePath: Path): Path
    fun hasAssetsFolder(filePath: Path): Boolean
    suspend fun addImage(markdownPath: Path, imageData: ByteArray, fileName: String): String?
    suspend fun listAssets(filePath: Path): List<AssetInfo>
    suspend fun findOrphanedAssets(filePath: Path, content: String): List<AssetInfo>
    suspend fun deleteAsset(filePath: Path, assetPath: Path): Boolean
    /**
     * Delete the given selection of unused assets. The note is re-read from disk inside
     * the file mutation lock and only paths that are still unreferenced are eligible.
     * Returns the paths actually deleted; read failures propagate.
     */
    suspend fun deleteUnusedAssets(filePath: Path, selected: Set<Path>): Set<Path>
    suspend fun cleanupEmptyAssetsFolder(filePath: Path)
}
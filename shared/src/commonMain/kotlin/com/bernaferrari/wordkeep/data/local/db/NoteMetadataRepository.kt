package com.bernaferrari.wordkeep.data.local.db

import com.bernaferrari.wordkeep.domain.model.NoteLabel
import com.bernaferrari.wordkeep.domain.model.NoteMetadata
import com.bernaferrari.wordkeep.domain.repository.INoteMetadataRepository
import com.bernaferrari.wordkeep.util.nowMillis
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.koin.core.annotation.Single

@Single(binds = [INoteMetadataRepository::class])
internal class NoteMetadataRepository(
    private val dao: NoteMetadataDao,
) : INoteMetadataRepository {

    override fun observeNotes(): Flow<List<NoteMetadata>> =
        dao.observeAllNotes().map { notes -> notes.map { it.toDomain() } }

    override fun observeLabels(): Flow<List<NoteLabel>> =
        dao.observeLabels().map { labels -> labels.map { it.toDomain() } }

    override suspend fun upsertFromContent(path: String, content: String, nowMillis: Long) {
        dao.upsertFromContentTx(path, content, nowMillis)
    }

    override suspend fun upsertFromPath(path: String, nowMillis: Long) {
        dao.upsertFromPathTx(path, nowMillis)
    }

    override suspend fun getNoteByPath(path: String): NoteMetadata? =
        dao.getNoteWithLabelsByPath(path)?.toDomain()

    override suspend fun updatePath(oldPath: String, newPath: String, nowMillis: Long) {
        dao.moveNotePath(oldPath, newPath, nowMillis)
    }

    override suspend fun deleteByPath(path: String) {
        dao.deleteNoteByPath(path)
    }

    override suspend fun deleteByPathRecursively(path: String) {
        dao.deleteNotesByPathOrPrefix(path, "$path/")
    }

    override suspend fun setLabelsForPath(path: String, labels: List<String>) {
        dao.setLabelsForPathTx(path, labels, nowMillis())
    }

    override suspend fun setColor(path: String, color: Int?) {
        dao.setColorForPath(path, color, nowMillis())
    }

    override suspend fun setArchived(path: String, archived: Boolean) {
        dao.setArchivedForPath(path, archived, nowMillis())
    }

    override suspend fun togglePinned(path: String, nowMillis: Long) {
        dao.togglePinnedForPath(path, nowMillis)
    }
}
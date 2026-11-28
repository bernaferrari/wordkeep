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
        val existing = dao.getNoteByPath(path)
        val note = NoteMetadataMapper.buildNoteEntity(path, content, existing, nowMillis)
        dao.upsertNote(note)
    }

    override suspend fun upsertFromPath(path: String, nowMillis: Long) {
        val existing = dao.getNoteByPath(path)
        val note = NoteMetadataMapper.buildNoteEntityFromPath(path, existing, nowMillis)
        dao.upsertNote(note)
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
        if (dao.getNoteByPath(path) == null) {
            dao.upsertNote(NoteMetadataMapper.buildNoteEntityFromPath(path, null, nowMillis()))
        }
        val note = dao.getNoteByPath(path) ?: return
        setLabelsForNote(note.id, labels)
    }

    private suspend fun setLabelsForNote(noteId: Long, labels: List<String>) {
        dao.replaceLabelsForNote(noteId, labels)
    }

    override suspend fun setColor(path: String, color: Int?) {
        val note = dao.getNoteByPath(path)
            ?: NoteMetadataMapper.buildNoteEntityFromPath(path, null, nowMillis())
        dao.upsertNote(note.copy(color = color))
    }

    override suspend fun setArchived(path: String, archived: Boolean) {
        val note = dao.getNoteByPath(path)
            ?: NoteMetadataMapper.buildNoteEntityFromPath(path, null, nowMillis())
        dao.upsertNote(note.copy(isArchived = archived))
    }

    override suspend fun togglePinned(path: String, nowMillis: Long) {
        val existing = dao.getNoteByPath(path)
        if (existing == null) {
            val note = NoteMetadataMapper.buildNoteEntityFromPath(path, null, nowMillis).copy(pinned = true)
            dao.upsertNote(note)
        } else {
            dao.upsertNote(existing.copy(pinned = !existing.pinned))
        }
    }
}
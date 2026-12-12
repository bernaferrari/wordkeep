package com.bernaferrari.wordkeep.data.local.db

import com.bernaferrari.wordkeep.domain.model.titleFromPath
import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import androidx.room3.Transaction
import androidx.room3.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface NoteMetadataDao {
    @Upsert
    suspend fun upsertNote(note: NoteEntity)

    @Upsert
    suspend fun upsertLabel(label: LabelEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertLabel(label: LabelEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertNoteLabelCrossRef(crossRef: NoteLabelCrossRef)

    @Query("SELECT * FROM notes WHERE path = :path LIMIT 1")
    suspend fun getNoteByPath(path: String): NoteEntity?

    @Query("UPDATE notes SET path = :newPath, title = :title, noteType = :noteType, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateNotePath(id: Long, newPath: String, title: String, noteType: String, updatedAt: Long)

    @Query("DELETE FROM notes WHERE path = :path")
    suspend fun deleteNoteByPath(path: String)

    @Query("DELETE FROM notes WHERE path = :path OR substr(path, 1, length(:pathPrefix)) = :pathPrefix")
    suspend fun deleteNotesByPathOrPrefix(path: String, pathPrefix: String)

    @Query("SELECT * FROM labels WHERE name = :name LIMIT 1")
    suspend fun getLabelByName(name: String): LabelEntity?

    @Query("SELECT * FROM notes WHERE id = :id LIMIT 1")
    suspend fun getNoteById(id: Long): NoteEntity?

    @Transaction
    @Query("SELECT * FROM notes WHERE id = :id LIMIT 1")
    suspend fun getNoteWithLabels(id: Long): NoteWithLabels?

    @Transaction
    @Query("SELECT * FROM notes WHERE path = :path LIMIT 1")
    suspend fun getNoteWithLabelsByPath(path: String): NoteWithLabels?

    @Transaction
    @Query("SELECT * FROM notes ORDER BY updatedAt DESC")
    fun observeAllNotes(): Flow<List<NoteWithLabels>>

    @Query("SELECT * FROM notes WHERE pinned = 1 AND is_archived = 0 ORDER BY updatedAt DESC")
    fun observePinnedNotes(): Flow<List<NoteEntity>>

    @Query("SELECT * FROM notes WHERE is_archived = 1 ORDER BY updatedAt DESC")
    fun observeArchivedNotes(): Flow<List<NoteEntity>>

    @Query("SELECT * FROM labels ORDER BY name ASC")
    fun observeLabels(): Flow<List<LabelEntity>>

    @Query("DELETE FROM note_labels WHERE noteId = :noteId")
    suspend fun clearLabelsForNote(noteId: Long)

    @Query("DELETE FROM notes WHERE id = :id")
    suspend fun deleteNote(id: Long)

    @Transaction
    suspend fun replaceLabelsForNote(noteId: Long, labelNames: List<String>) {
        clearLabelsForNote(noteId)
        labelNames.map { it.trim() }.filter { it.isNotEmpty() }.distinct().forEach { labelName ->
            insertLabel(LabelEntity(name = labelName))
            val stored = getLabelByName(labelName)
            if (stored != null) {
                insertNoteLabelCrossRef(NoteLabelCrossRef(noteId = noteId, labelId = stored.id))
            }
        }
    }

    @Transaction
    suspend fun upsertFromContentTx(path: String, content: String, nowMillis: Long) {
        val existing = getNoteByPath(path)
        upsertNote(NoteMetadataMapper.buildNoteEntity(path, content, existing, nowMillis))
    }

    @Transaction
    suspend fun upsertFromPathTx(path: String, nowMillis: Long) {
        val existing = getNoteByPath(path)
        upsertNote(NoteMetadataMapper.buildNoteEntityFromPath(path, existing, nowMillis))
    }

    @Transaction
    suspend fun setColorForPath(path: String, color: Int?, nowMillis: Long) {
        val note = getNoteByPath(path)
            ?: NoteMetadataMapper.buildNoteEntityFromPath(path, null, nowMillis)
        upsertNote(note.copy(color = color))
    }

    @Transaction
    suspend fun setArchivedForPath(path: String, archived: Boolean, nowMillis: Long) {
        val note = getNoteByPath(path)
            ?: NoteMetadataMapper.buildNoteEntityFromPath(path, null, nowMillis)
        upsertNote(note.copy(isArchived = archived))
    }

    @Transaction
    suspend fun togglePinnedForPath(path: String, nowMillis: Long) {
        val existing = getNoteByPath(path)
        if (existing == null) {
            upsertNote(NoteMetadataMapper.buildNoteEntityFromPath(path, null, nowMillis).copy(pinned = true))
        } else {
            upsertNote(existing.copy(pinned = !existing.pinned))
        }
    }

    @Transaction
    suspend fun setLabelsForPathTx(path: String, labels: List<String>, nowMillis: Long) {
        if (getNoteByPath(path) == null) {
            upsertNote(NoteMetadataMapper.buildNoteEntityFromPath(path, null, nowMillis))
        }
        val note = getNoteByPath(path) ?: return
        replaceLabelsForNote(note.id, labels)
    }

    @Transaction
    suspend fun moveNotePath(oldPath: String, newPath: String, nowMillis: Long) {
        if (oldPath == newPath) return
        val existing = getNoteByPath(oldPath) ?: return
        val conflicting = getNoteByPath(newPath)
        if (conflicting != null && conflicting.id != existing.id) {
            deleteNote(conflicting.id)
        }
        val updatedTitle = if (existing.title == titleFromPath(oldPath)) titleFromPath(newPath) else existing.title
        val updatedNoteType = NoteMetadataMapper.inferNoteType(newPath)
        updateNotePath(existing.id, newPath, updatedTitle, updatedNoteType, nowMillis)
    }
}

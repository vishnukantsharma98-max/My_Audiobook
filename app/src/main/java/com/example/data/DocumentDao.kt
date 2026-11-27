package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface DocumentDao {

    @Query("SELECT * FROM documents ORDER BY lastPlayedAt DESC")
    fun observeAllDocuments(): Flow<List<DocumentEntity>>

    @Query("SELECT * FROM documents ORDER BY lastPlayedAt DESC LIMIT 1")
    fun observeLastPlayedDocument(): Flow<DocumentEntity?>

    @Query("SELECT * FROM documents WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): DocumentEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(document: DocumentEntity): Long

    @Query(
        """
        UPDATE documents
        SET lastChunkIndex = :chunkIndex,
            lastPositionInChunkMs = :positionInChunkMs,
            lastGlobalPositionMs = :globalPositionMs,
            estimatedTotalDurationMs = :totalDurationMs,
            lastPlayedAt = :lastPlayedAt
        WHERE id = :documentId
        """
    )
    suspend fun updatePlaybackProgress(
        documentId: Long,
        chunkIndex: Int,
        positionInChunkMs: Long,
        globalPositionMs: Long,
        totalDurationMs: Long,
        lastPlayedAt: Long
    )

    @Query("DELETE FROM documents WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM documents")
    suspend fun clearAll()
}

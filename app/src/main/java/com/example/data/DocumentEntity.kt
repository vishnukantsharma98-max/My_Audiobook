package com.example.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "documents")
data class DocumentEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val title: String,
    val sourceType: String,
    val fullText: String,
    val detectedLanguage: String,
    val totalCharacters: Int,
    val lastChunkIndex: Int = 0,
    val lastPositionInChunkMs: Long = 0L,
    val lastGlobalPositionMs: Long = 0L,
    val estimatedTotalDurationMs: Long = 0L,
    val lastPlayedAt: Long = System.currentTimeMillis(),
    val createdAt: Long = System.currentTimeMillis()
) {
    val progressFraction: Float
        get() = if (estimatedTotalDurationMs > 0L) {
            (lastGlobalPositionMs.toFloat() / estimatedTotalDurationMs.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
}

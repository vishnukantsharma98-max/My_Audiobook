package com.example.data

import kotlinx.coroutines.flow.Flow

class DocumentRepository(private val dao: DocumentDao) {

    val recentDocuments: Flow<List<DocumentEntity>> = dao.observeAllDocuments()
    val lastPlayedDocument: Flow<DocumentEntity?> = dao.observeLastPlayedDocument()

    suspend fun getById(id: Long): DocumentEntity? = dao.getById(id)

    suspend fun saveDocument(document: DocumentEntity): Long = dao.upsert(document)

    suspend fun updatePlaybackProgress(
        documentId: Long,
        chunkIndex: Int,
        positionInChunkMs: Long,
        globalPositionMs: Long,
        totalDurationMs: Long
    ) {
        dao.updatePlaybackProgress(
            documentId = documentId,
            chunkIndex = chunkIndex,
            positionInChunkMs = positionInChunkMs,
            globalPositionMs = globalPositionMs,
            totalDurationMs = totalDurationMs,
            lastPlayedAt = System.currentTimeMillis()
        )
    }

    suspend fun deleteById(id: Long) = dao.deleteById(id)

    suspend fun clearAll() = dao.clearAll()
}

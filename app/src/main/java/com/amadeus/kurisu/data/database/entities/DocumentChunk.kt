package com.amadeus.kurisu.data.database.entities

import androidx.room.Entity
import androidx.room.Fts4
import androidx.room.PrimaryKey

/**
 * Normal DocumentChunk table for structured access.
 */
@Entity(tableName = "document_chunks")
data class DocumentChunk(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sourceFile: String,
    val pageNum: Int = 0,
    val chunkIndex: Int = 0,
    val chunkText: String,
    val embeddingJson: String = "[]",
    val indexedAt: Long = System.currentTimeMillis()
)

/**
 * FTS4 virtual table for full-text search over document chunks.
 * rowid corresponds to DocumentChunk.id for joins.
 */
@Fts4(contentEntity = DocumentChunk::class)
@Entity(tableName = "document_chunks_fts")
data class DocumentChunkFts(
    val chunkText: String,
    val sourceFile: String
)

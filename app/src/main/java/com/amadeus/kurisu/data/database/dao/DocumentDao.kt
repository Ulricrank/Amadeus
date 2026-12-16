package com.amadeus.kurisu.data.database.dao

import androidx.room.*
import com.amadeus.kurisu.data.database.entities.DocumentChunk

@Dao
interface DocumentDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertChunk(chunk: DocumentChunk): Long

    /**
     * FTS full-text search: queries the FTS virtual table and joins back to the
     * normal table to return full DocumentChunk objects.
     */
    @Query("""
        SELECT dc.* FROM document_chunks dc
        INNER JOIN document_chunks_fts fts ON dc.id = fts.rowid
        WHERE document_chunks_fts MATCH :query
        ORDER BY dc.chunkIndex ASC
    """)
    suspend fun searchChunks(query: String): List<DocumentChunk>

    @Query("SELECT * FROM document_chunks WHERE sourceFile = :file ORDER BY pageNum ASC, chunkIndex ASC")
    suspend fun getBySource(file: String): List<DocumentChunk>

    @Query("DELETE FROM document_chunks WHERE sourceFile = :file")
    suspend fun clearBySource(file: String)
}

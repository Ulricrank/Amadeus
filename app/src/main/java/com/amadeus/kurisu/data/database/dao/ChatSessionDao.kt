package com.amadeus.kurisu.data.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.amadeus.kurisu.data.database.entities.ChatSessionEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ChatSessionDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(session: ChatSessionEntity)

    @Query("SELECT * FROM chat_sessions ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<ChatSessionEntity>>

    @Query("SELECT * FROM chat_sessions ORDER BY updatedAt DESC")
    suspend fun getAllOnce(): List<ChatSessionEntity>

    @Query("SELECT * FROM chat_sessions WHERE id = :sessionId LIMIT 1")
    suspend fun getById(sessionId: String): ChatSessionEntity?

    @Query("DELETE FROM chat_sessions WHERE id = :sessionId")
    suspend fun deleteById(sessionId: String)

    @Query("UPDATE chat_sessions SET title = :title, preview = :preview, updatedAt = :updatedAt WHERE id = :sessionId")
    suspend fun updateSummary(sessionId: String, title: String, preview: String, updatedAt: Long)

    @Query("UPDATE chat_sessions SET title = :title WHERE id = :sessionId")
    suspend fun renameSession(sessionId: String, title: String)

    @Query(
        """
        SELECT DISTINCT cs.* FROM chat_sessions cs
        LEFT JOIN conversation_messages cm ON cs.id = cm.sessionId
        WHERE cs.title LIKE '%' || :escapedQuery || '%' ESCAPE '\'
           OR cs.preview LIKE '%' || :escapedQuery || '%' ESCAPE '\'
           OR cm.content LIKE '%' || :escapedQuery || '%' ESCAPE '\'
        ORDER BY cs.updatedAt DESC
        """
    )
    fun searchSessions(escapedQuery: String): Flow<List<ChatSessionEntity>>

    companion object {
        fun escapeLikeQuery(raw: String): String = raw
            .replace("\\", "\\\\")
            .replace("%", "\\%")
            .replace("_", "\\_")
    }
}

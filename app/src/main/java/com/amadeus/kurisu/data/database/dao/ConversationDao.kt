package com.amadeus.kurisu.data.database.dao

import androidx.room.*
import com.amadeus.kurisu.data.database.entities.ConversationMessage
import kotlinx.coroutines.flow.Flow

@Dao
interface ConversationDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(message: ConversationMessage): Long

    @Query("SELECT * FROM conversation_messages WHERE sessionId = :sessionId ORDER BY timestamp ASC, id ASC")
    fun getBySession(sessionId: String): Flow<List<ConversationMessage>>

    @Query("SELECT * FROM conversation_messages WHERE sessionId = :sessionId ORDER BY timestamp ASC, id ASC")
    suspend fun getBySessionOnce(sessionId: String): List<ConversationMessage>

    @Query("UPDATE conversation_messages SET content = :text WHERE sessionId = :session AND id = :id AND content = :previous")
    suspend fun editText(session: String, id: Long, previous: String, text: String): Int

    @Query("DELETE FROM conversation_messages WHERE sessionId = :sessionId")
    suspend fun deleteSession(sessionId: String)

    @Query("SELECT * FROM conversation_messages ORDER BY timestamp DESC LIMIT :n")
    suspend fun getLastN(n: Int): List<ConversationMessage>

    @Query("DELETE FROM conversation_messages WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)

    @Query("DELETE FROM conversation_messages")
    suspend fun clearAll()
}

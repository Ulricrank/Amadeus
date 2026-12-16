package com.amadeus.kurisu.data.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.amadeus.kurisu.data.database.entities.KurisuMemoryEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface KurisuMemoryDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(memory: KurisuMemoryEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(memories: List<KurisuMemoryEntity>): List<Long>

    @Query("SELECT * FROM kurisu_memories ORDER BY createdAt DESC, id DESC")
    fun observeAll(): Flow<List<KurisuMemoryEntity>>

    @Query("SELECT * FROM kurisu_memories ORDER BY createdAt DESC, id DESC")
    suspend fun getAllOnce(): List<KurisuMemoryEntity>

    @Query("SELECT * FROM kurisu_memories WHERE isEnabled = 1 ORDER BY createdAt DESC, id DESC")
    suspend fun getEnabledOnce(): List<KurisuMemoryEntity>

    @Query("UPDATE kurisu_memories SET isEnabled = :enabled WHERE id = :id")
    suspend fun setEnabled(id: Long, enabled: Boolean)

    @Query("DELETE FROM kurisu_memories WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM kurisu_memories")
    suspend fun clearAll()
}

package com.amadeus.kurisu.data.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.amadeus.kurisu.data.database.entities.QuickNoteEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface QuickNoteDao {

    @Query("SELECT * FROM quick_notes ORDER BY updatedAt DESC, id DESC")
    fun observeAll(): Flow<List<QuickNoteEntity>>

    @Query("SELECT * FROM quick_notes ORDER BY updatedAt DESC, id DESC")
    suspend fun getAllOnce(): List<QuickNoteEntity>

    @Query("SELECT * FROM quick_notes WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): QuickNoteEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(note: QuickNoteEntity): Long

    @Update
    suspend fun update(note: QuickNoteEntity)

    @Query("DELETE FROM quick_notes WHERE id = :id")
    suspend fun deleteById(id: Long)
}

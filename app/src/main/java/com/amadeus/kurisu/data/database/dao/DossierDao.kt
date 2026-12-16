package com.amadeus.kurisu.data.database.dao

import androidx.room.*
import com.amadeus.kurisu.data.database.entities.DossierEntry
import kotlinx.coroutines.flow.Flow

@Dao
interface DossierDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entry: DossierEntry): Long

    @Query("SELECT * FROM dossier_entries WHERE contactId = :contactId ORDER BY createdAt DESC")
    fun getByContactId(contactId: Long): Flow<List<DossierEntry>>

    @Query("DELETE FROM dossier_entries WHERE contactId = :contactId")
    suspend fun deleteByContactId(contactId: Long)

    @Query("SELECT * FROM dossier_entries ORDER BY createdAt DESC")
    suspend fun getAll(): List<DossierEntry>
}

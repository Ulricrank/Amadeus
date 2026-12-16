package com.amadeus.kurisu.data.database.dao

import androidx.room.*
import com.amadeus.kurisu.data.database.entities.Contact
import kotlinx.coroutines.flow.Flow

@Dao
interface ContactDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(contact: Contact): Long

    @Update
    suspend fun update(contact: Contact)

    @Delete
    suspend fun delete(contact: Contact)

    @Query("SELECT * FROM contacts ORDER BY name ASC")
    fun getAll(): Flow<List<Contact>>

    @Query("SELECT * FROM contacts WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): Contact?

    @Query("SELECT * FROM contacts WHERE name LIKE '%' || :query || '%' OR surname LIKE '%' || :query || '%'")
    suspend fun searchByName(query: String): List<Contact>

    @Query("SELECT * FROM contacts WHERE phone = :phone LIMIT 1")
    suspend fun getByPhone(phone: String): Contact?
}

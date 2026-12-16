package com.amadeus.kurisu.data.database.dao

import androidx.room.*
import com.amadeus.kurisu.data.database.entities.SpamBlacklist
import kotlinx.coroutines.flow.Flow

@Dao
interface SpamBlacklistDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entry: SpamBlacklist): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(list: List<SpamBlacklist>): List<Long>

    @Query("SELECT COUNT(*) > 0 FROM spam_blacklist WHERE phoneNumber = :phone")
    fun isBlacklisted(phone: String): Boolean

    @Query("SELECT * FROM spam_blacklist WHERE phoneNumber = :phone LIMIT 1")
    suspend fun getByPhone(phone: String): SpamBlacklist?

    @Query("SELECT * FROM spam_blacklist ORDER BY addedAt DESC")
    fun getAll(): Flow<List<SpamBlacklist>>

    @Query("SELECT * FROM spam_blacklist ORDER BY addedAt DESC")
    suspend fun getAllList(): List<SpamBlacklist>

    @Delete
    suspend fun delete(entry: SpamBlacklist)

    @Query("DELETE FROM spam_blacklist WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM spam_blacklist WHERE phoneNumber = :phone")
    suspend fun deleteByPhone(phone: String)

    @Query("UPDATE spam_blacklist SET blockCount = blockCount + 1 WHERE phoneNumber = :phone")
    suspend fun incrementBlockCount(phone: String)

    @Query("SELECT COALESCE(SUM(blockCount), 0) FROM spam_blacklist")
    suspend fun getTotalBlockedCount(): Int
}

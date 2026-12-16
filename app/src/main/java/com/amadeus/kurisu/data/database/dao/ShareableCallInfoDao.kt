package com.amadeus.kurisu.data.database.dao

import androidx.room.*
import com.amadeus.kurisu.data.database.entities.ShareableCallInfo
import kotlinx.coroutines.flow.Flow

@Dao
interface ShareableCallInfoDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertOrUpdate(info: ShareableCallInfo): Long

    @Query("SELECT * FROM shareable_call_info WHERE phoneNumber = :phoneNumber LIMIT 1")
    suspend fun getByPhone(phoneNumber: String): ShareableCallInfo?

    @Query("SELECT * FROM shareable_call_info ORDER BY contactName ASC")
    fun getAllFlow(): Flow<List<ShareableCallInfo>>

    @Query("SELECT * FROM shareable_call_info ORDER BY contactName ASC")
    suspend fun getAll(): List<ShareableCallInfo>

    @Delete
    suspend fun delete(info: ShareableCallInfo)

    @Query("DELETE FROM shareable_call_info WHERE phoneNumber = :phoneNumber")
    suspend fun deleteByPhone(phoneNumber: String)

    @Query("DELETE FROM shareable_call_info")
    suspend fun clearAll()
}

package com.amadeus.kurisu.data.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.amadeus.kurisu.data.database.entities.AmadeusEventEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface AmadeusEventDao {

    @Query("SELECT * FROM amadeus_events ORDER BY isCompleted ASC, eventEpochMillis ASC, id ASC")
    fun observeAll(): Flow<List<AmadeusEventEntity>>

    @Query("SELECT * FROM amadeus_events ORDER BY eventEpochMillis ASC, id ASC")
    suspend fun getAllOnce(): List<AmadeusEventEntity>

    @Query("SELECT * FROM amadeus_events WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): AmadeusEventEntity?

    @Query("SELECT * FROM amadeus_events WHERE eventEpochMillis >= :dayStartMillis AND eventEpochMillis < :dayEndMillis ORDER BY eventEpochMillis ASC")
    suspend fun getForDayRange(dayStartMillis: Long, dayEndMillis: Long): List<AmadeusEventEntity>

    @Query("SELECT * FROM amadeus_events WHERE callReminderEnabled = 1 AND isCompleted = 0 AND callNotified = 0 AND scheduledCallEpochMillis IS NOT NULL")
    suspend fun getPendingCallReminders(): List<AmadeusEventEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(event: AmadeusEventEntity): Long

    @Update
    suspend fun update(event: AmadeusEventEntity)

    @Query("UPDATE amadeus_events SET isCompleted = :completed WHERE id = :id")
    suspend fun setCompleted(id: Long, completed: Boolean)

    @Query("UPDATE amadeus_events SET callNotified = :notified WHERE id = :id")
    suspend fun markCallNotified(id: Long, notified: Boolean)

    @Query("UPDATE amadeus_events SET scheduledCallEpochMillis = :scheduledEpochMillis WHERE id = :id")
    suspend fun updateScheduledCall(id: Long, scheduledEpochMillis: Long?)

    @Query("DELETE FROM amadeus_events WHERE id = :id")
    suspend fun deleteById(id: Long)
}

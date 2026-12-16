package com.amadeus.kurisu.data.database.entities

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Internal encrypted calendar event / appointment inside "Le mie note -> I miei impegni",
 * with optional "Amadeus Calling" randomized call reminder window.
 */
@Entity(tableName = "amadeus_events")
data class AmadeusEventEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val title: String,
    val notes: String = "",
    val eventEpochMillis: Long,
    val callReminderEnabled: Boolean = false,
    val callWindowStartEpochMillis: Long? = null,
    val callRandomMinMinutes: Int = 1,
    val callRandomMaxMinutes: Int = 10,
    val scheduledCallEpochMillis: Long? = null,
    val isCompleted: Boolean = false,
    val callNotified: Boolean = false
)

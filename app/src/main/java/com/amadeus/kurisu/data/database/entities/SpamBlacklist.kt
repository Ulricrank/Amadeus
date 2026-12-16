package com.amadeus.kurisu.data.database.entities

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "spam_blacklist",
    indices = [Index(value = ["phoneNumber"], unique = true)]
)
data class SpamBlacklist(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val phoneNumber: String,
    val rawPhoneNumber: String = "",
    val reason: String = "",
    val addedAt: Long = System.currentTimeMillis(),
    val source: String = "MANUAL", // MANUAL, CSV, VOICE, AUTO_DETECTED
    val blockCount: Int = 0
)

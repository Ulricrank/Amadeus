package com.amadeus.kurisu.data.database.entities

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Free-form encrypted user note inside "Le mie note -> Note".
 */
@Entity(tableName = "quick_notes")
data class QuickNoteEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val title: String,
    val content: String,
    val updatedAt: Long = System.currentTimeMillis()
)

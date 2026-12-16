package com.amadeus.kurisu.data.database.entities

import androidx.room.Entity
import androidx.room.Fts4
import androidx.room.PrimaryKey

/**
 * Normal SteinsGateLore table for structured access.
 */
@Entity(tableName = "steins_gate_lore")
data class SteinsGateLore(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val topic: String,
    val loreText: String,
    val source: String = "",
    val addedAt: Long = System.currentTimeMillis()
)

/**
 * FTS4 virtual table for full-text search over Steins;Gate lore entries.
 */
@Fts4(contentEntity = SteinsGateLore::class)
@Entity(tableName = "steins_gate_lore_fts")
data class SteinsGateLoreFts(
    val topic: String,
    val loreText: String
)

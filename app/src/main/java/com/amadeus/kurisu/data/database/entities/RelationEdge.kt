package com.amadeus.kurisu.data.database.entities

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "relation_edges",
    indices = [Index("fromContactId"), Index("toContactId")]
)
data class RelationEdge(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val fromContactId: Long,
    val toContactId: Long,
    val relationType: String, // e.g. "fidanzato_con", "amico_di", "collega_di"
    val confidence: Float = 1.0f,
    val createdAt: Long = System.currentTimeMillis()
)

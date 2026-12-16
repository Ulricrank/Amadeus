package com.amadeus.kurisu.data.database.entities

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Local encrypted shopping list entry inside "Le mie note -> Lista della spesa".
 */
@Entity(tableName = "shopping_items")
data class ShoppingItemEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val name: String,
    val isChecked: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)

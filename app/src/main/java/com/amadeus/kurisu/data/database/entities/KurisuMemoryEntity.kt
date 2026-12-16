package com.amadeus.kurisu.data.database.entities

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Persistent long-term memory facts about the user ("Ricordi di Kurisu"),
 * stored encrypted in SQLCipher and optionally injected into `system_instruction`.
 */
@Entity(tableName = "kurisu_memories")
data class KurisuMemoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val content: String,
    val category: String = CATEGORY_GENERAL,
    val createdAt: Long = System.currentTimeMillis(),
    val isEnabled: Boolean = true
) {
    companion object {
        const val CATEGORY_GENERAL = "GENERAL"
        const val CATEGORY_IDENTITY = "IDENTITY"
        const val CATEGORY_PREFERENCE = "PREFERENCE"
        const val CATEGORY_PROJECT = "PROJECT"
        const val CATEGORY_RELATIONSHIP = "RELATIONSHIP"

        val VALID_CATEGORIES = setOf(
            CATEGORY_GENERAL,
            CATEGORY_IDENTITY,
            CATEGORY_PREFERENCE,
            CATEGORY_PROJECT,
            CATEGORY_RELATIONSHIP
        )

        fun normalizeCategory(raw: String?): String {
            val upper = raw?.trim()?.uppercase().orEmpty()
            return if (upper in VALID_CATEGORIES) upper else CATEGORY_GENERAL
        }
    }
}

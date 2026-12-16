package com.amadeus.kurisu.data.database.entities

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "dossier_entries",
    foreignKeys = [
        ForeignKey(
            entity = Contact::class,
            parentColumns = ["id"],
            childColumns = ["contactId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("contactId")]
)
data class DossierEntry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val contactId: Long,
    val fact: String,
    val eventDate: Long? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val category: String = "FACT" // FACT / EVENT / PREFERENCE / RELATION
)

package com.amadeus.kurisu.data.database.entities

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "contacts")
data class Contact(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val surname: String = "",
    val phone: String = "",
    val nicknames: String = "[]",    // JSON array
    val traits: String = "[]",       // JSON array
    val interests: String = "[]",    // JSON array
    val faceEmbedding: ByteArray? = null,
    val voiceEmbedding: ByteArray? = null,
    val notes: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false
        other as Contact
        if (id != other.id) return false
        if (name != other.name) return false
        if (surname != other.surname) return false
        if (phone != other.phone) return false
        if (nicknames != other.nicknames) return false
        if (traits != other.traits) return false
        if (interests != other.interests) return false
        if (faceEmbedding != null) {
            if (other.faceEmbedding == null) return false
            if (!faceEmbedding.contentEquals(other.faceEmbedding)) return false
        } else if (other.faceEmbedding != null) return false
        if (voiceEmbedding != null) {
            if (other.voiceEmbedding == null) return false
            if (!voiceEmbedding.contentEquals(other.voiceEmbedding)) return false
        } else if (other.voiceEmbedding != null) return false
        if (notes != other.notes) return false
        if (createdAt != other.createdAt) return false
        if (updatedAt != other.updatedAt) return false
        return true
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + name.hashCode()
        result = 31 * result + surname.hashCode()
        result = 31 * result + phone.hashCode()
        result = 31 * result + nicknames.hashCode()
        result = 31 * result + traits.hashCode()
        result = 31 * result + interests.hashCode()
        result = 31 * result + (faceEmbedding?.contentHashCode() ?: 0)
        result = 31 * result + (voiceEmbedding?.contentHashCode() ?: 0)
        result = 31 * result + notes.hashCode()
        result = 31 * result + createdAt.hashCode()
        result = 31 * result + updatedAt.hashCode()
        return result
    }
}

package com.amadeus.kurisu.data.database.entities

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Isolated table for externally shareable contact and call info.
 * Enforces strict air-gap boundary: only records in this table can ever be
 * referenced or shared during external calls or notification quick-replies.
 * Private notes, personal traits, gossip and sensitive dossier graph edges
 * remain strictly locked in the private Dossier tables.
 */
@Entity(
    tableName = "shareable_call_info",
    indices = [Index(value = ["phoneNumber"], unique = true)]
)
data class ShareableCallInfo(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val phoneNumber: String,
    val contactName: String,
    val allowedTitleOrRole: String = "",
    val allowedNotes: String = "",
    val isScheduleSharingAllowed: Boolean = false,
    val isAutoReplyAllowed: Boolean = false,
    val authorizedAt: Long = System.currentTimeMillis(),
    val expiresAt: Long = 0L // 0 = permanent until revoked
)

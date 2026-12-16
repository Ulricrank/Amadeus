package com.amadeus.kurisu.data.database.entities

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "conversation_messages",
    indices = [Index("sessionId")]
)
data class ConversationMessage(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: String,
    val role: String, // USER / ASSISTANT
    val content: String,
    val moodTag: String = "",
    val toolJson: String = "",
    val timestamp: Long = System.currentTimeMillis(),
    val tokens: Int = 0,
    val poseTag: String = ""
)

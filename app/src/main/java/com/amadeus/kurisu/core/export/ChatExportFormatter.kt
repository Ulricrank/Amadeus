package com.amadeus.kurisu.core.export

import com.amadeus.kurisu.core.llm.KurisuResponseParser
import com.amadeus.kurisu.core.security.ApiKeyManager
import com.amadeus.kurisu.data.database.entities.ChatSessionEntity
import com.amadeus.kurisu.data.database.entities.ConversationMessage
import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.time.Instant
import java.util.Date
import java.util.Locale

/**
 * Pure UTF-8 pretty-printed JSON formatter and SAF filename helper for chat exports.
 * Guarantees API keys and credential patterns are redacted before serialization.
 */
object ChatExportFormatter {

    const val SCHEMA_VERSION = 1

    private val EXTRA_SECRET_PATTERNS = listOf(
        Regex("""sk-[A-Za-z0-9]{20,}"""),
        Regex("""(?i)(x-goog-api-key\s*[:=]\s*)\S+""")
    )

    data class ExportSessionPayload(
        val session: ChatSessionEntity,
        val messages: List<ConversationMessage>
    )

    fun sanitizeFileTitle(rawTitle: String): String {
        val normalized = Normalizer.normalize(rawTitle.trim(), Normalizer.Form.NFD)
            .replace(Regex("""\p{InCombiningDiacriticalMarks}+"""), "")
        val safe = normalized
            .replace(Regex("""[^A-Za-z0-9_-]+"""), "_")
            .replace(Regex("""_+"""), "_")
            .trim('_')
            .take(40)
            .trim('_')
        return safe.ifBlank { "chat" }
    }

    fun singleChatFileName(title: String, nowMillis: Long = System.currentTimeMillis()): String {
        val stamp = formatFileTimestamp(nowMillis)
        return "kurisu_chat_${sanitizeFileTitle(title)}_$stamp.json"
    }

    fun allChatsFileName(nowMillis: Long = System.currentTimeMillis()): String {
        val stamp = formatFileTimestamp(nowMillis)
        return "kurisu_all_chats_$stamp.json"
    }

    fun formatIsoTimestamp(epochMillis: Long): String =
        Instant.ofEpochMilli(epochMillis.coerceAtLeast(0L)).toString()

    fun sanitizeExportText(raw: String): String {
        var safe = ApiKeyManager.LogRedactor.redact(raw)
        for (pattern in EXTRA_SECRET_PATTERNS) {
            safe = pattern.replace(safe) { match ->
                if (match.groupValues.size > 1 && match.groupValues[1].isNotEmpty()) {
                    "${match.groupValues[1]}[REDACTED_KEY]"
                } else {
                    "[REDACTED_KEY]"
                }
            }
        }
        return safe
    }

    fun formatSingleChatJson(
        session: ChatSessionEntity,
        messages: List<ConversationMessage>,
        exportedAtMillis: Long = System.currentTimeMillis()
    ): String {
        val root = JSONObject().apply {
            put("schemaVersion", SCHEMA_VERSION)
            put("exportedAt", formatIsoTimestamp(exportedAtMillis))
            put("session", serializeSession(session, messages))
        }
        return root.toString(2)
    }

    fun formatAllChatsJson(
        sessions: List<ExportSessionPayload>,
        exportedAtMillis: Long = System.currentTimeMillis()
    ): String {
        val sessionsArray = JSONArray()
        for (item in sessions) {
            sessionsArray.put(serializeSession(item.session, item.messages))
        }
        val root = JSONObject().apply {
            put("schemaVersion", SCHEMA_VERSION)
            put("exportedAt", formatIsoTimestamp(exportedAtMillis))
            put("sessionCount", sessions.size)
            put("sessions", sessionsArray)
        }
        return root.toString(2)
    }

    private fun serializeSession(
        session: ChatSessionEntity,
        messages: List<ConversationMessage>
    ): JSONObject {
        val messagesArray = JSONArray()
        for (msg in messages.sortedBy { it.timestamp }) {
            messagesArray.put(serializeMessage(msg))
        }
        return JSONObject().apply {
            put("id", sanitizeExportText(session.id))
            put("title", sanitizeExportText(session.title))
            put("createdAt", formatIsoTimestamp(session.createdAt))
            put("updatedAt", formatIsoTimestamp(session.updatedAt))
            put("messages", messagesArray)
        }
    }

    private fun serializeMessage(msg: ConversationMessage): JSONObject {
        val isUser = msg.role.equals("USER", ignoreCase = true)
        val role = if (isUser) "user" else "assistant"

        val trimmedContent = msg.content.trim()
        val hasProtocolTags = !isUser && (
            trimmedContent.startsWith("[POSE:", ignoreCase = true) ||
                trimmedContent.startsWith("[MOOD:", ignoreCase = true) ||
                trimmedContent.contains("{\"tool\":")
            )
        val cleanBody = if (hasProtocolTags) {
            KurisuResponseParser.parse(trimmedContent).spokenText.ifBlank { trimmedContent }
        } else {
            trimmedContent
        }

        val obj = JSONObject().apply {
            put("role", role)
            put("text", sanitizeExportText(cleanBody))
            put("timestamp", formatIsoTimestamp(msg.timestamp))
        }

        if (!isUser) {
            val pose = msg.poseTag.trim().uppercase().ifBlank {
                KurisuResponseParser.POSE_REGEX.find(trimmedContent)
                    ?.groupValues?.getOrNull(1)?.trim()?.uppercase().orEmpty()
            }
            val mood = msg.moodTag.trim().uppercase().ifBlank {
                KurisuResponseParser.MOOD_REGEX.find(trimmedContent)
                    ?.groupValues?.getOrNull(1)?.trim()?.uppercase().orEmpty()
            }
            if (pose.isNotEmpty()) {
                obj.put("pose", sanitizeExportText(pose))
            }
            if (mood.isNotEmpty()) {
                obj.put("mood", sanitizeExportText(mood))
            }
        }

        return obj
    }

    private fun formatFileTimestamp(epochMillis: Long): String {
        val formatter = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US)
        return formatter.format(Date(epochMillis))
    }
}

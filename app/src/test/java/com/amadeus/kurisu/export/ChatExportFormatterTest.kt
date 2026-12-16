package com.amadeus.kurisu.export

import com.amadeus.kurisu.core.export.ChatExportFormatter
import com.amadeus.kurisu.data.database.entities.ChatSessionEntity
import com.amadeus.kurisu.data.database.entities.ConversationMessage
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class ChatExportFormatterTest {

    @Test
    fun testSanitizedFilenamesAndTimestamps() {
        val sampleMillis = 1_765_000_000_000L
        val singleName = ChatExportFormatter.singleChatFileName("Esperimento #004: Caffè & Time Leap!", sampleMillis)
        assertTrue(singleName.startsWith("kurisu_chat_Esperimento_004_Caffe_Time_Leap_"))
        assertTrue(singleName.endsWith(".json"))
        assertFalse(singleName.contains(" "))
        assertFalse(singleName.contains(":"))

        val fallbackName = ChatExportFormatter.singleChatFileName("   ///   ", sampleMillis)
        assertTrue(fallbackName.startsWith("kurisu_chat_chat_"))
        assertTrue(fallbackName.endsWith(".json"))

        val allName = ChatExportFormatter.allChatsFileName(sampleMillis)
        assertTrue(allName.startsWith("kurisu_all_chats_"))
        assertTrue(allName.endsWith(".json"))
    }

    @Test
    fun testSingleAndAllChatsJsonSchemaFormattingAndSecretRedaction() {
        val session = ChatSessionEntity(
            id = "sess_004",
            title = "Test chiave AIzaSyFakeLeakedKey1234567890ABCDEF",
            preview = "Anteprima",
            createdAt = 1_700_000_000_000L,
            updatedAt = 1_700_000_060_000L
        )
        val messages = listOf(
            ConversationMessage(
                id = 1L,
                sessionId = "sess_004",
                role = "USER",
                content = "La mia chiave è AQ.AbCdEfGhIjKlMnOpQrStUvWxYz1234 non salvarla",
                timestamp = 1_700_000_010_000L
            ),
            ConversationMessage(
                id = 2L,
                sessionId = "sess_004",
                role = "ASSISTANT",
                content = "[POSE:CROSSED][MOOD:WINK] Perfetto, non uso AIzaSyAnotherLeakSecret1234567890.",
                moodTag = "WINK",
                poseTag = "CROSSED",
                timestamp = 1_700_000_020_000L
            ),
            ConversationMessage(
                id = 3L,
                sessionId = "sess_004",
                role = "ASSISTANT",
                content = "Risposta semplice senza tag.",
                moodTag = "",
                poseTag = "",
                timestamp = 1_700_000_030_000L
            )
        )

        val exportedAt = 1_700_000_120_000L
        val singleJson = ChatExportFormatter.formatSingleChatJson(session, messages, exportedAt)

        // Pretty-printed multi-line JSON
        assertTrue("Exported JSON must be pretty-printed", singleJson.contains("\n  "))
        // Zero leaked secrets
        assertFalse(singleJson.contains("AIzaSy"))
        assertFalse(singleJson.contains("AQ.AbCdEf"))
        assertTrue(singleJson.contains("[REDACTED_KEY]"))

        val root = JSONObject(singleJson)
        assertEquals(ChatExportFormatter.SCHEMA_VERSION, root.getInt("schemaVersion"))
        assertEquals(Instant.ofEpochMilli(exportedAt).toString(), root.getString("exportedAt"))

        val sessionObj = root.getJSONObject("session")
        assertEquals("sess_004", sessionObj.getString("id"))
        assertFalse(sessionObj.getString("title").contains("AIzaSy"))
        assertEquals(Instant.ofEpochMilli(1_700_000_000_000L).toString(), sessionObj.getString("createdAt"))
        assertEquals(Instant.ofEpochMilli(1_700_000_060_000L).toString(), sessionObj.getString("updatedAt"))

        val arr = sessionObj.getJSONArray("messages")
        assertEquals(3, arr.length())

        val m0 = arr.getJSONObject(0)
        assertEquals("user", m0.getString("role"))
        assertFalse(m0.getString("text").contains("AQ.AbCdEf"))
        assertFalse("User message must omit pose if absent", m0.has("pose"))
        assertFalse("User message must omit mood if absent", m0.has("mood"))

        val m1 = arr.getJSONObject(1)
        assertEquals("assistant", m1.getString("role"))
        assertEquals("CROSSED", m1.getString("pose"))
        assertEquals("WINK", m1.getString("mood"))
        assertFalse(m1.getString("text").contains("[POSE:"))
        assertFalse(m1.getString("text").contains("AIzaSy"))

        val m2 = arr.getJSONObject(2)
        assertEquals("assistant", m2.getString("role"))
        assertEquals("Risposta semplice senza tag.", m2.getString("text"))
        assertFalse("Assistant message without tags must omit pose", m2.has("pose"))
        assertFalse("Assistant message without tags must omit mood", m2.has("mood"))

        // All-chats export
        val secondSession = ChatSessionEntity(
            id = "sess_005",
            title = "Seconda chat",
            createdAt = 1_700_000_200_000L,
            updatedAt = 1_700_000_210_000L
        )
        val allJson = ChatExportFormatter.formatAllChatsJson(
            sessions = listOf(
                ChatExportFormatter.ExportSessionPayload(session, messages),
                ChatExportFormatter.ExportSessionPayload(secondSession, emptyList())
            ),
            exportedAtMillis = exportedAt
        )
        assertFalse(allJson.contains("AIzaSy"))
        assertFalse(allJson.contains("AQ.AbCdEf"))
        val allRoot = JSONObject(allJson)
        assertEquals(1, allRoot.getInt("schemaVersion"))
        assertEquals(2, allRoot.getInt("sessionCount"))
        assertEquals(2, allRoot.getJSONArray("sessions").length())
    }
}

package com.amadeus.kurisu.ui

import com.amadeus.kurisu.data.database.dao.ChatSessionDao
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class ChatHistoryManagementTest {

    @Test
    fun testChatSessionDaoLikeEscapingAndCrossTableSearchQuery() {
        assertEquals("100\\%\\_\\\\test", ChatSessionDao.escapeLikeQuery("100%_\\test"))

        val daoSource = File("src/main/java/com/amadeus/kurisu/data/database/dao/ChatSessionDao.kt").readText()
        assertTrue(
            "Search query must filter chat_sessions title/preview AND conversation_messages content",
            daoSource.contains("LEFT JOIN conversation_messages cm ON cs.id = cm.sessionId") &&
                daoSource.contains("cs.title LIKE") &&
                daoSource.contains("cm.content LIKE")
        )
        assertTrue(
            "Search query must use ESCAPE '\\'",
            daoSource.contains("ESCAPE '\\'")
        )
        assertTrue(
            "Dao must expose renameSession query",
            daoSource.contains("UPDATE chat_sessions SET title = :title WHERE id = :sessionId")
        )
    }
}

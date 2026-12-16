package com.amadeus.kurisu.memory

import androidx.sqlite.db.SupportSQLiteDatabase
import com.amadeus.kurisu.core.audio.AudioSettingsRepository
import com.amadeus.kurisu.core.audio.AudioSettingsState
import com.amadeus.kurisu.core.llm.GeminiApiLlmBackend
import com.amadeus.kurisu.core.llm.GeminiHttpClient
import com.amadeus.kurisu.core.llm.GeminiHttpResult
import com.amadeus.kurisu.core.llm.UserProfile
import com.amadeus.kurisu.core.memory.KurisuMemoryExtractor
import com.amadeus.kurisu.core.memory.KurisuMemoryRepository
import com.amadeus.kurisu.core.security.ApiKeyManager
import com.amadeus.kurisu.data.database.AmadeusDatabase
import com.amadeus.kurisu.data.database.dao.KurisuMemoryDao
import com.amadeus.kurisu.data.database.entities.ConversationMessage
import com.amadeus.kurisu.data.database.entities.KurisuMemoryEntity
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class KurisuMemoryAndMigrationTest {

    private class InMemoryKurisuMemoryDao : KurisuMemoryDao {
        private var nextId = 1L
        private val rows = mutableListOf<KurisuMemoryEntity>()
        private val flow = MutableStateFlow<List<KurisuMemoryEntity>>(emptyList())

        private fun publish() {
            flow.value = rows.sortedWith(
                compareByDescending<KurisuMemoryEntity> { it.createdAt }
                    .thenByDescending { it.id }
            )
        }

        override suspend fun insert(memory: KurisuMemoryEntity): Long {
            val assigned = if (memory.id == 0L) {
                val id = nextId++
                memory.copy(id = id)
            } else {
                rows.removeAll { it.id == memory.id }
                memory
            }
            rows.add(assigned)
            publish()
            return assigned.id
        }

        override suspend fun insertAll(memories: List<KurisuMemoryEntity>): List<Long> =
            memories.map { insert(it) }

        override fun observeAll(): Flow<List<KurisuMemoryEntity>> = flow

        override suspend fun getAllOnce(): List<KurisuMemoryEntity> = flow.value

        override suspend fun getEnabledOnce(): List<KurisuMemoryEntity> =
            flow.value.filter { it.isEnabled }

        override suspend fun setEnabled(id: Long, enabled: Boolean) {
            val idx = rows.indexOfFirst { it.id == id }
            if (idx >= 0) {
                rows[idx] = rows[idx].copy(isEnabled = enabled)
                publish()
            }
        }

        override suspend fun deleteById(id: Long) {
            rows.removeAll { it.id == id }
            publish()
        }

        override suspend fun clearAll() {
            rows.clear()
            publish()
        }
    }

    @Test
    fun testExplicitNonDestructiveRoomMigration3To4PreservesExistingData() {
        val dbSource = File("src/main/java/com/amadeus/kurisu/data/database/AmadeusDatabase.kt").readText()
        assertTrue(
            "AmadeusDatabase must preserve non-destructive version >= 4",
            dbSource.contains("version = 5") || dbSource.contains("version = 4")
        )
        assertTrue(
            "AmadeusDatabase must register KurisuMemoryEntity",
            dbSource.contains("KurisuMemoryEntity::class")
        )
        assertNotNull(
            "AmadeusDatabase must expose kurisuMemoryDao()",
            AmadeusDatabase::class.java.getDeclaredMethod("kurisuMemoryDao")
        )
        assertFalse(
            "fallbackToDestructiveMigration MUST NOT be used so user chats stay intact",
            dbSource.contains("fallbackToDestructiveMigration")
        )
        assertTrue(
            "Explicit migrations MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5 must be registered",
            dbSource.contains("MIGRATION_2_3, MIGRATION_3_4")
        )

        assertEquals(3, AmadeusDatabase.MIGRATION_3_4.startVersion)
        assertEquals(4, AmadeusDatabase.MIGRATION_3_4.endVersion)

        val executedSql = mutableListOf<String>()
        val recordingDb = mockk<SupportSQLiteDatabase>(relaxed = true) {
            every { execSQL(any()) } answers {
                executedSql.add(firstArg())
            }
        }

        AmadeusDatabase.MIGRATION_3_4.migrate(recordingDb)

        assertTrue(executedSql.any { sql ->
            sql.contains("CREATE TABLE IF NOT EXISTS `kurisu_memories`") &&
                sql.contains("`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL") &&
                sql.contains("`content` TEXT NOT NULL") &&
                sql.contains("`category` TEXT NOT NULL") &&
                sql.contains("`createdAt` INTEGER NOT NULL") &&
                sql.contains("`isEnabled` INTEGER NOT NULL")
        })
        assertTrue(executedSql.any { sql ->
            sql.contains("ALTER TABLE `conversation_messages` ADD COLUMN `poseTag` TEXT NOT NULL DEFAULT ''")
        })
        assertTrue(
            "Migration must never DROP or DELETE existing chat tables",
            executedSql.none {
                it.contains("DROP ", ignoreCase = true) ||
                    it.contains("DELETE ", ignoreCase = true)
            }
        )
    }

    @Test
    fun testMemoryRepositoryCrudDeduplicationAndSecretRedaction() = runTest {
        val dao = InMemoryKurisuMemoryDao()
        val repo = KurisuMemoryRepository(dao)

        val add1 = repo.addManualMemory("Programma in Kotlin su Android", KurisuMemoryEntity.CATEGORY_PROJECT, 100L)
        assertTrue(add1.added)
        assertFalse(add1.duplicate)

        // Semantic/prefix duplicate must be rejected
        val dup = repo.addManualMemory("L'utente programma in Kotlin su Android!", KurisuMemoryEntity.CATEGORY_PROJECT, 200L)
        assertFalse(dup.added)
        assertTrue(dup.duplicate)

        // Secret key must never be stored
        val secretAdd = repo.addManualMemory("Chiave AIzaSyLeakedSecretKey1234567890abcd", KurisuMemoryEntity.CATEGORY_GENERAL, 300L)
        assertFalse(secretAdd.added)

        val add2 = repo.addManualMemory("Ama il caffè americano e la Dr Pepper", KurisuMemoryEntity.CATEGORY_PREFERENCE, 400L)
        assertTrue(add2.added)
        assertEquals(2, repo.getEnabledMemories().size)

        // Toggle off disables injection without deleting row
        repo.setMemoryEnabled(add1.entity!!.id, false)
        assertEquals(2, repo.getAllMemories().size)
        assertEquals(1, repo.getEnabledMemories().size)
        assertEquals("Ama il caffè americano e la Dr Pepper", repo.getEnabledMemories().first().content)

        // Delete removes permanently
        repo.deleteMemory(add2.entity!!.id)
        assertEquals(1, repo.getAllMemories().size)
        assertEquals(0, repo.getEnabledMemories().size)
    }

    @Test
    fun testGeminiMemoryExtractorParsesJsonDeduplicatesAndProtectsSecrets() = runTest {
        val dao = InMemoryKurisuMemoryDao()
        val repo = KurisuMemoryRepository(dao)
        repo.addManualMemory("Lavora a Kurisu Online", KurisuMemoryEntity.CATEGORY_PROJECT, 10L)

        val apiKeyManager = mockk<ApiKeyManager>(relaxed = true) {
            every { getApiKey() } returns "TestUnitKey_NonSecret_12345"
        }
        val settingsRepo = mockk<AudioSettingsRepository>(relaxed = true) {
            coEvery { getSnapshot() } returns AudioSettingsState()
        }

        val geminiJsonPayload = JSONObject().put(
            "memories",
            JSONArray()
                .put(JSONObject().put("content", "Lavora al progetto Kurisu Online").put("category", "PROJECT")) // duplicate!
                .put(JSONObject().put("content", "Studia neuroscienze computazionali").put("category", "IDENTITY"))
                .put(JSONObject().put("content", "La sua chiave è AQ.AbCdEfGhIjKlMnOpQrStUvWxYz1234").put("category", "GENERAL")) // secret!
                .put(JSONObject().put("content", "Preferisce spiegazioni tecniche sintetiche").put("category", "PREFERENCE"))
        ).toString()

        val geminiEnvelope = JSONObject().put(
            "candidates",
            JSONArray().put(
                JSONObject().put(
                    "content",
                    JSONObject().put(
                        "parts",
                        JSONArray().put(JSONObject().put("text", geminiJsonPayload))
                    )
                )
            )
        ).toString()

        var capturedHeaderKey = ""
        val fakeClient = object : GeminiHttpClient {
            override fun postStream(url: String, apiKey: String, jsonBody: String, onCancelHook: ((() -> Unit) -> Unit)?) =
                GeminiHttpResult(200)
            override fun postJson(url: String, apiKey: String, jsonBody: String): GeminiHttpResult {
                capturedHeaderKey = apiKey
                return GeminiHttpResult(statusCode = 200, errorBody = geminiEnvelope)
            }
            override fun getJson(url: String, apiKey: String) = GeminiHttpResult(200)
        }

        val backend = GeminiApiLlmBackend(apiKeyManager, settingsRepo, fakeClient)
        val extractor = KurisuMemoryExtractor(backend, repo)

        val messages = listOf(
            ConversationMessage(sessionId = "s1", role = "USER", content = "Sto studiando neuroscienze computazionali e voglio risposte sintetiche."),
            ConversationMessage(sessionId = "s1", role = "ASSISTANT", content = "Ricevuto, sarò diretta e precisa.")
        )

        val savedResult = extractor.extractAndSave(
            messages = messages,
            existingMemories = repo.getAllMemories(),
            userProfile = UserProfile("Marco", "")
        )

        assertTrue(savedResult.isSuccess)
        assertEquals("TestUnitKey_NonSecret_12345", capturedHeaderKey)
        val newlySaved = savedResult.getOrThrow()
        assertEquals(2, newlySaved.size)
        assertEquals(
            listOf("Studia neuroscienze computazionali", "Preferisce spiegazioni tecniche sintetiche"),
            newlySaved.map { it.content }
        )
        assertEquals(3, repo.getAllMemories().size)
    }
}

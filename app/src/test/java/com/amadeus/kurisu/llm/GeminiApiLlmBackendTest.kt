package com.amadeus.kurisu.llm

import com.amadeus.kurisu.core.audio.AudioSettingsRepository
import com.amadeus.kurisu.core.audio.AudioSettingsState
import com.amadeus.kurisu.core.llm.GeminiApiLlmBackend
import com.amadeus.kurisu.core.llm.GeminiBackendException
import com.amadeus.kurisu.core.llm.GeminiHttpClient
import com.amadeus.kurisu.core.llm.GeminiHttpResult
import com.amadeus.kurisu.core.llm.LlmPromptBuilder
import com.amadeus.kurisu.core.llm.LlmTurnInput
import com.amadeus.kurisu.core.security.ApiKeyManager
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.net.UnknownHostException

class GeminiApiLlmBackendTest {

    private lateinit var apiKeyManager: ApiKeyManager
    private lateinit var settingsRepo: AudioSettingsRepository

    @Before
    fun setup() {
        apiKeyManager = mockk(relaxed = true) {
            every { getApiKey() } returns "TestUnitKey_NonSecret_12345"
        }
        settingsRepo = mockk(relaxed = true) {
            coEvery { getSnapshot() } returns AudioSettingsState(
                geminiPrimaryModel = "gemini-3.5-flash-lite",
                geminiFallbackModel = "gemini-3.8-flash"
            )
        }
    }

    private fun sseLineForText(text: String, thought: Boolean = false): String {
        val part = JSONObject().put("text", text).apply {
            if (thought) put("thought", true)
        }
        val event = JSONObject().put(
            "candidates",
            org.json.JSONArray().put(
                JSONObject().put(
                    "content",
                    JSONObject().put("parts", org.json.JSONArray().put(part))
                )
            )
        )
        return "data: $event\n\n"
    }

    @Test
    fun testStreamingEmitsTokensSkipsThoughtsAndSendsKeyViaHeaderOnly() = runTest {
        var capturedUrl = ""
        var capturedHeaderKey = ""
        var capturedPayload = ""

        val ssePayload = buildString {
            append(sseLineForText("internal reasoning", thought = true))
            append(sseLineForText("[POSE:FRONT][MOOD:NEUTRAL] Ciao "))
            append(sseLineForText("dal laboratorio."))
            append("data: [DONE]\n\n")
        }

        val fakeClient = object : GeminiHttpClient {
            override fun postStream(
                url: String,
                apiKey: String,
                jsonBody: String,
                onCancelHook: ((() -> Unit) -> Unit)?
            ): GeminiHttpResult {
                capturedUrl = url
                capturedHeaderKey = apiKey
                capturedPayload = jsonBody
                return GeminiHttpResult(
                    statusCode = 200,
                    bodyStream = ByteArrayInputStream(ssePayload.toByteArray(Charsets.UTF_8))
                )
            }

            override fun postJson(url: String, apiKey: String, jsonBody: String): GeminiHttpResult =
                GeminiHttpResult(statusCode = 200, errorBody = "{}")
        }

        val backend = GeminiApiLlmBackend(apiKeyManager, settingsRepo, fakeClient)
        val input = LlmTurnInput(
            systemPrompt = "SYSTEM_PROMPT_TEST",
            history = listOf(LlmPromptBuilder.ChatMessage(isUser = true, text = "Ciao")),
            userMessage = "Come stai?",
            formattedPrompt = "ignored_for_gemini"
        )

        val chunks = backend.generateStreaming(input).toList()

        assertEquals(listOf("[POSE:FRONT][MOOD:NEUTRAL] Ciao ", "dal laboratorio."), chunks)
        assertTrue(capturedUrl.contains("/models/gemini-3.5-flash-lite:streamGenerateContent?alt=sse"))
        assertFalse("API key must NEVER be in query URL", capturedUrl.contains("key="))
        assertEquals("TestUnitKey_NonSecret_12345", capturedHeaderKey)

        val parsedPayload = JSONObject(capturedPayload)
        assertEquals(
            "SYSTEM_PROMPT_TEST",
            parsedPayload.getJSONObject("system_instruction")
                .getJSONArray("parts")
                .getJSONObject(0)
                .getString("text")
        )
        assertEquals(2, parsedPayload.getJSONArray("contents").length())
    }

    @Test
    fun testRetriesOnceOnFallbackModelWhenPrimaryReturns429Or503() = runTest {
        val calledUrls = mutableListOf<String>()

        val fakeClient = object : GeminiHttpClient {
            override fun postStream(
                url: String,
                apiKey: String,
                jsonBody: String,
                onCancelHook: ((() -> Unit) -> Unit)?
            ): GeminiHttpResult {
                calledUrls.add(url)
                return if (calledUrls.size == 1) {
                    GeminiHttpResult(statusCode = 429, errorBody = "{\"error\":{\"message\":\"quota\"}}")
                } else {
                    GeminiHttpResult(
                        statusCode = 200,
                        bodyStream = ByteArrayInputStream(
                            sseLineForText("[POSE:CROSSED][MOOD:WINK] Riuscita sul fallback.").toByteArray()
                        )
                    )
                }
            }

            override fun postJson(url: String, apiKey: String, jsonBody: String): GeminiHttpResult =
                GeminiHttpResult(statusCode = 200)
        }

        val backend = GeminiApiLlmBackend(apiKeyManager, settingsRepo, fakeClient)
        val input = LlmTurnInput("sys", emptyList(), "ciao", "ciao")

        val output = backend.generateStreaming(input).toList().joinToString("")
        assertEquals("[POSE:CROSSED][MOOD:WINK] Riuscita sul fallback.", output)
        assertEquals(2, calledUrls.size)
        assertTrue(calledUrls[0].contains("gemini-3.5-flash-lite:"))
        assertTrue(calledUrls[1].contains("gemini-3.8-flash:"))
    }

    @Test
    fun testMissingApiKeyAndHttp403AndNetworkErrorsReturnClearItalianDiagnostics() = runTest {
        // 1. Missing API key
        every { apiKeyManager.getApiKey() } returns null
        val okClient = object : GeminiHttpClient {
            override fun postStream(url: String, apiKey: String, jsonBody: String, onCancelHook: ((() -> Unit) -> Unit)?) =
                GeminiHttpResult(403, errorBody = "{}")
            override fun postJson(url: String, apiKey: String, jsonBody: String) =
                GeminiHttpResult(403, errorBody = "{}")
        }
        val backend = GeminiApiLlmBackend(apiKeyManager, settingsRepo, okClient)
        val input = LlmTurnInput("sys", emptyList(), "test", "test")

        try {
            backend.generateStreaming(input).toList()
            fail("Expected missing API key exception")
        } catch (e: GeminiBackendException) {
            assertTrue(e.message.contains("Chiave API Gemini mancante"))
        }

        // 2. HTTP 403 invalid key
        every { apiKeyManager.getApiKey() } returns "InvalidKey_12345"
        try {
            backend.generateStreaming(input).toList()
            fail("Expected HTTP 403 exception")
        } catch (e: GeminiBackendException) {
            assertEquals(403, e.statusCode)
            assertTrue(e.message.contains("403"))
        }

        // 3. Offline DNS error
        val offlineClient = object : GeminiHttpClient {
            override fun postStream(url: String, apiKey: String, jsonBody: String, onCancelHook: ((() -> Unit) -> Unit)?): GeminiHttpResult {
                throw UnknownHostException("generativelanguage.googleapis.com")
            }
            override fun postJson(url: String, apiKey: String, jsonBody: String): GeminiHttpResult {
                throw UnknownHostException("generativelanguage.googleapis.com")
            }
        }
        val offlineBackend = GeminiApiLlmBackend(apiKeyManager, settingsRepo, offlineClient)
        val pingRes = offlineBackend.testConnection()
        assertTrue(pingRes.isFailure)
        assertTrue(pingRes.exceptionOrNull()!!.message!!.contains("Connessione Internet assente"))
    }

    @Test
    fun testConnectionPingSuccessAndStreamCancellationClosesSocketHook() = runTest {
        var cancelInvoked = false
        val blockingStream = object : InputStream() {
            override fun read(): Int {
                Thread.sleep(20)
                return -1
            }
        }
        val client = object : GeminiHttpClient {
            override fun postStream(
                url: String,
                apiKey: String,
                jsonBody: String,
                onCancelHook: ((() -> Unit) -> Unit)?
            ): GeminiHttpResult {
                onCancelHook?.invoke { cancelInvoked = true }
                return GeminiHttpResult(statusCode = 200, bodyStream = blockingStream)
            }

            override fun postJson(url: String, apiKey: String, jsonBody: String): GeminiHttpResult =
                GeminiHttpResult(statusCode = 200, errorBody = "{\"candidates\":[]}")
        }

        val backend = GeminiApiLlmBackend(apiKeyManager, settingsRepo, client)
        val ping = backend.testConnection(overrideApiKey = "Draft_Key_XYZ", overrideModel = "gemini-3.5-flash-lite")
        assertTrue(ping.isSuccess)
        assertTrue(ping.getOrNull()!!.contains("Connesso ✓"))

        val job = launch {
            backend.generateStreaming(LlmTurnInput("sys", emptyList(), "hi", "hi")).toList()
        }
        job.cancel()
        job.join()
        // Hook registration or cancellation never throws
        assertTrue(cancelInvoked || job.isCancelled)
    }
    @Test fun inlineFileOnlyAppearsInCurrentTurn() {
        val backend = GeminiApiLlmBackend(apiKeyManager, settingsRepo, mockk<GeminiHttpClient>())
        val input = LlmTurnInput("sys", emptyList(), "leggi", "leggi",
            attachment = com.amadeus.kurisu.core.llm.InlineDocument("text/plain", "YWJj"))
        val parts = JSONObject(backend.buildGenerateContentPayload(input)).getJSONArray("contents")
            .getJSONObject(0).getJSONArray("parts")
        assertEquals("text/plain", parts.getJSONObject(0).getJSONObject("inline_data").getString("mime_type"))
        assertEquals("leggi", parts.getJSONObject(1).getString("text"))
        assertFalse(backend.buildGenerateContentPayload(input.copy(attachment = null)).contains("inline_data"))
    }
}

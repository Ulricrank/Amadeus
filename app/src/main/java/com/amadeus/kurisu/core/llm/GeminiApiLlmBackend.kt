package com.amadeus.kurisu.core.llm

import android.util.Log
import com.amadeus.kurisu.core.audio.AudioSettingsRepository
import com.amadeus.kurisu.core.security.ApiKeyManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder
import java.net.UnknownHostException
import java.nio.charset.StandardCharsets
import javax.inject.Inject
import javax.inject.Singleton

class GeminiBackendException(
    val statusCode: Int?,
    override val message: String,
    cause: Throwable? = null
) : RuntimeException(message, cause)

internal data class GeminiHttpResult(
    val statusCode: Int,
    val bodyStream: InputStream? = null,
    val errorBody: String? = null,
    val closeable: () -> Unit = {}
)

internal interface GeminiHttpClient {
    fun postStream(
        url: String,
        apiKey: String,
        jsonBody: String,
        onCancelHook: ((() -> Unit) -> Unit)? = null
    ): GeminiHttpResult

    fun postJson(
        url: String,
        apiKey: String,
        jsonBody: String
    ): GeminiHttpResult

    fun getJson(
        url: String,
        apiKey: String
    ): GeminiHttpResult = GeminiHttpResult(statusCode = 404, errorBody = "Not implemented")
}

internal object HttpUrlConnectionGeminiClient : GeminiHttpClient {
    private const val CONNECT_TIMEOUT_MS = 12_000
    private const val STREAM_READ_TIMEOUT_MS = 45_000
    private const val PING_READ_TIMEOUT_MS = 15_000

    override fun postStream(
        url: String,
        apiKey: String,
        jsonBody: String,
        onCancelHook: ((() -> Unit) -> Unit)?
    ): GeminiHttpResult = executePost(
        url = url,
        apiKey = apiKey,
        jsonBody = jsonBody,
        acceptHeader = "text/event-stream",
        readTimeoutMs = STREAM_READ_TIMEOUT_MS,
        streaming = true,
        onCancelHook = onCancelHook
    )

    override fun postJson(
        url: String,
        apiKey: String,
        jsonBody: String
    ): GeminiHttpResult = executePost(
        url = url,
        apiKey = apiKey,
        jsonBody = jsonBody,
        acceptHeader = "application/json",
        readTimeoutMs = PING_READ_TIMEOUT_MS,
        streaming = false,
        onCancelHook = null
    )

    override fun getJson(
        url: String,
        apiKey: String
    ): GeminiHttpResult {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            doInput = true
            useCaches = false
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = PING_READ_TIMEOUT_MS
            setRequestProperty("Accept", "application/json")
            // SECURITY: API key strictly in header, never in URL query parameters
            setRequestProperty("x-goog-api-key", apiKey)
        }
        val status = conn.responseCode
        val body = runCatching {
            val stream = if (status in 200..299) conn.inputStream else conn.errorStream
            stream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }
        }.getOrNull()
        conn.disconnect()
        return GeminiHttpResult(statusCode = status, errorBody = body)
    }

    private fun executePost(
        url: String,
        apiKey: String,
        jsonBody: String,
        acceptHeader: String,
        readTimeoutMs: Int,
        streaming: Boolean,
        onCancelHook: ((() -> Unit) -> Unit)?
    ): GeminiHttpResult {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            doInput = true
            useCaches = false
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = readTimeoutMs
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", acceptHeader)
            // SECURITY: API key strictly in header, never in URL query parameters
            setRequestProperty("x-goog-api-key", apiKey)
        }

        onCancelHook?.invoke { runCatching { conn.disconnect() } }

        conn.outputStream.use { out ->
            out.write(jsonBody.toByteArray(StandardCharsets.UTF_8))
            out.flush()
        }

        val status = conn.responseCode
        return if (status in 200..299) {
            if (streaming) {
                GeminiHttpResult(
                    statusCode = status,
                    bodyStream = conn.inputStream,
                    closeable = { runCatching { conn.disconnect() } }
                )
            } else {
                val okText = conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                conn.disconnect()
                GeminiHttpResult(statusCode = status, errorBody = okText)
            }
        } else {
            val errText = runCatching {
                conn.errorStream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }
            }.getOrNull()
            conn.disconnect()
            GeminiHttpResult(statusCode = status, errorBody = errText)
        }
    }
}

/**
 * Real Gemini Cloud API SSE streaming backend implementing [LlmBackend].
 * - Calls `https://generativelanguage.googleapis.com/v1beta/models/{model}:streamGenerateContent?alt=sse`
 *   passing the BYOK key exclusively via the `x-goog-api-key` HTTP header.
 * - Automatically retries once on the configured fallback model when receiving HTTP 429 or 503.
 * - Supports instant coroutine / socket cancellation on Tap-to-Interrupt.
 * - Never prints or logs the API key.
 */
@Singleton
class GeminiApiLlmBackend internal constructor(
    private val apiKeyManager: ApiKeyManager,
    private val audioSettingsRepository: AudioSettingsRepository,
    private val httpClient: GeminiHttpClient
) : LlmBackend {

    @Inject
    constructor(
        apiKeyManager: ApiKeyManager,
        audioSettingsRepository: AudioSettingsRepository
    ) : this(
        apiKeyManager = apiKeyManager,
        audioSettingsRepository = audioSettingsRepository,
        httpClient = HttpUrlConnectionGeminiClient
    )

    companion object {
        private const val TAG = "GeminiApiLlmBackend"
        private const val BASE_URL = "https://generativelanguage.googleapis.com/v1beta/models"
    }

    override val mode: AiEngineMode = AiEngineMode.CLOUD_API

    override fun generateStreaming(input: LlmTurnInput): Flow<String> = flow {
        val apiKey = apiKeyManager.getApiKey()
            ?: throw GeminiBackendException(
                statusCode = null,
                message = "Chiave API Gemini mancante. Configurala nelle Impostazioni (BYOK)."
            )

        val settings = audioSettingsRepository.getSnapshot()
        val primaryModel = settings.effectiveGeminiPrimaryModel()
        val fallbackModel = settings.effectiveGeminiFallbackModel()

        val payload = buildGenerateContentPayload(input)

        val job = currentCoroutineContext().job
        var cancelSocket: (() -> Unit)? = null
        val cancellationHandle = job.invokeOnCompletion { cause ->
            if (cause != null) {
                cancelSocket?.invoke()
            }
        }

        try {
            var activeModel = primaryModel
            var result = openStreamSafely(activeModel, apiKey, payload) { hook ->
                cancelSocket = hook
            }

            // Automatic single retry on fallback model when hitting HTTP 429 or 503
            if ((result.statusCode == 429 || result.statusCode == 503) &&
                !fallbackModel.equals(primaryModel, ignoreCase = true)
            ) {
                result.closeable()
                Log.w(TAG, "Primary model $primaryModel returned HTTP ${result.statusCode}; retrying once on fallback $fallbackModel")
                activeModel = fallbackModel
                result = openStreamSafely(activeModel, apiKey, payload) { hook ->
                    cancelSocket = hook
                }
            }

            if (result.statusCode !in 200..299) {
                result.closeable()
                throw GeminiBackendException(
                    statusCode = result.statusCode,
                    message = mapHttpErrorMessage(result.statusCode, activeModel, result.errorBody)
                )
            }

            val stream = result.bodyStream ?: run {
                result.closeable()
                throw GeminiBackendException(result.statusCode, "Stream SSE vuoto da Gemini.")
            }

            try {
                readSseEvents(stream) { jsonLine ->
                    currentCoroutineContext().ensureActive()
                    val obj = JSONObject(jsonLine)
                    if (obj.has("error")) {
                        val errObj = obj.optJSONObject("error")
                        val errCode = errObj?.optInt("code", -1)?.takeIf { it > 0 }
                        val errMsg = errObj?.optString("message").orEmpty()
                        throw GeminiBackendException(
                            statusCode = errCode,
                            message = mapHttpErrorMessage(errCode ?: 500, activeModel, errMsg)
                        )
                    }
                    for (chunkText in extractTextParts(obj)) {
                        emit(chunkText)
                    }
                }
            } finally {
                runCatching { stream.close() }
                result.closeable()
            }
        } catch (ce: CancellationException) {
            cancelSocket?.invoke()
            throw ce
        } catch (gbe: GeminiBackendException) {
            throw gbe
        } catch (e: Exception) {
            throw mapNetworkException(e)
        } finally {
            cancellationHandle.dispose()
        }
    }.flowOn(Dispatchers.IO)

    suspend fun testConnection(
        overrideApiKey: String? = null,
        overrideModel: String? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        val key = overrideApiKey?.trim()?.takeIf { it.isNotEmpty() } ?: apiKeyManager.getApiKey()
        if (key.isNullOrBlank()) {
            return@withContext Result.failure(
                GeminiBackendException(null, "Inserisci prima una chiave API Gemini valida.")
            )
        }

        val settings = audioSettingsRepository.getSnapshot()
        val model = overrideModel?.trim()?.takeIf { it.isNotEmpty() }
            ?: settings.effectiveGeminiPrimaryModel()

        val testPayload = JSONObject().apply {
            put("contents", JSONArray().apply {
                put(JSONObject().apply {
                    put("role", "user")
                    put("parts", JSONArray().apply {
                        put(JSONObject().put("text", "Rispondi solo con OK."))
                    })
                })
            })
            put("generationConfig", JSONObject().apply {
                put("maxOutputTokens", 8)
                put("temperature", 0.0)
            })
        }.toString()

        return@withContext try {
            val url = buildEndpointUrl(model, streaming = false)
            val res = httpClient.postJson(url, key, testPayload)
            if (res.statusCode in 200..299) {
                Result.success("Connesso ✓ ($model)")
            } else {
                Result.failure(
                    GeminiBackendException(
                        res.statusCode,
                        mapHttpErrorMessage(res.statusCode, model, res.errorBody)
                    )
                )
            }
        } catch (e: Exception) {
            Result.failure(mapNetworkException(e))
        }
    }

    suspend fun generateJsonCompletion(
        systemPrompt: String,
        userPrompt: String,
        maxTokens: Int = 512,
        temperature: Double = 0.2
    ): Result<String> = withContext(Dispatchers.IO) {
        val apiKey = apiKeyManager.getApiKey()
            ?: return@withContext Result.failure(
                GeminiBackendException(
                    statusCode = null,
                    message = "Chiave API Gemini mancante. Configurala nelle Impostazioni (BYOK)."
                )
            )

        val settings = audioSettingsRepository.getSnapshot()
        val primaryModel = settings.effectiveGeminiPrimaryModel()
        val fallbackModel = settings.effectiveGeminiFallbackModel()

        val payload = JSONObject().apply {
            if (systemPrompt.isNotBlank()) {
                put("system_instruction", JSONObject().apply {
                    put("parts", JSONArray().apply {
                        put(JSONObject().put("text", systemPrompt))
                    })
                })
            }
            put("contents", JSONArray().apply {
                put(JSONObject().apply {
                    put("role", "user")
                    put("parts", JSONArray().apply {
                        put(JSONObject().put("text", userPrompt))
                    })
                })
            })
            put("generationConfig", JSONObject().apply {
                put("temperature", temperature.coerceIn(0.0, 2.0))
                put("maxOutputTokens", maxTokens.coerceIn(64, 4096))
                put("responseMimeType", "application/json")
            })
        }.toString()

        return@withContext try {
            var activeModel = primaryModel
            var res = httpClient.postJson(
                buildEndpointUrl(activeModel, streaming = false),
                apiKey,
                payload
            )

            if ((res.statusCode == 429 || res.statusCode == 503) &&
                !fallbackModel.equals(primaryModel, ignoreCase = true)
            ) {
                Log.w(TAG, "JSON completion primary $primaryModel returned HTTP ${res.statusCode}; retrying once on fallback $fallbackModel")
                activeModel = fallbackModel
                res = httpClient.postJson(
                    buildEndpointUrl(activeModel, streaming = false),
                    apiKey,
                    payload
                )
            }

            if (res.statusCode !in 200..299) {
                return@withContext Result.failure(
                    GeminiBackendException(
                        res.statusCode,
                        mapHttpErrorMessage(res.statusCode, activeModel, res.errorBody)
                    )
                )
            }

            val rawBody = res.errorBody.orEmpty()
            val text = if (rawBody.isBlank()) {
                ""
            } else {
                extractTextParts(JSONObject(rawBody)).joinToString("")
            }
            if (text.isBlank()) {
                Result.failure(GeminiBackendException(res.statusCode, "Risposta JSON vuota da Gemini."))
            } else {
                Result.success(text)
            }
        } catch (e: Exception) {
            Result.failure(mapNetworkException(e))
        }
    }

    private fun openStreamSafely(
        model: String,
        apiKey: String,
        payload: String,
        onCancelHook: ((() -> Unit) -> Unit)
    ): GeminiHttpResult {
        val url = buildEndpointUrl(model, streaming = true)
        return try {
            httpClient.postStream(url, apiKey, payload, onCancelHook)
        } catch (e: Exception) {
            throw mapNetworkException(e)
        }
    }

    internal fun buildEndpointUrl(model: String, streaming: Boolean): String {
        val safeModel = URLEncoder.encode(model.trim(), StandardCharsets.UTF_8.name())
            .replace("+", "%20")
        return if (streaming) {
            "$BASE_URL/$safeModel:streamGenerateContent?alt=sse"
        } else {
            "$BASE_URL/$safeModel:generateContent"
        }
    }

    internal fun buildGenerateContentPayload(input: LlmTurnInput): String {
        val root = JSONObject()

        if (input.systemPrompt.isNotBlank()) {
            root.put("system_instruction", JSONObject().apply {
                put("parts", JSONArray().apply {
                    put(JSONObject().put("text", input.systemPrompt))
                })
            })
        }

        val contents = JSONArray()
        for (msg in input.history) {
            if (msg.text.isBlank()) continue
            contents.put(JSONObject().apply {
                put("role", if (msg.isUser) "user" else "model")
                put("parts", JSONArray().apply {
                    put(JSONObject().put("text", msg.text))
                })
            })
        }
        contents.put(JSONObject().apply {
            put("role", "user")
            put("parts", JSONArray().apply {
                input.attachment?.let { doc ->
                    put(JSONObject().put("inline_data", JSONObject()
                        .put("mime_type", doc.mime).put("data", doc.base64)))
                }
                put(JSONObject().put("text", input.userMessage))
            })
        })
        root.put("contents", contents)

        root.put("generationConfig", JSONObject().apply {
            put("temperature", 0.85)
            put("maxOutputTokens", input.maxTokens.coerceIn(128, 2048))
        })

        return root.toString()
    }

    private suspend inline fun readSseEvents(
        stream: InputStream,
        crossinline onEventJson: suspend (String) -> Unit
    ) {
        val reader = BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8))
        val eventDataBuf = StringBuilder()

        while (true) {
            currentCoroutineContext().ensureActive()
            val line = reader.readLine() ?: break
            when {
                line.isEmpty() -> {
                    if (eventDataBuf.isNotEmpty()) {
                        val jsonPayload = eventDataBuf.toString().trim()
                        eventDataBuf.clear()
                        if (jsonPayload.isNotEmpty() && jsonPayload != "[DONE]") {
                            onEventJson(jsonPayload)
                        }
                    }
                }
                line.startsWith("data:") -> {
                    val dataPart = line.removePrefix("data:").trimStart()
                    if (dataPart == "[DONE]") {
                        if (eventDataBuf.isNotEmpty()) {
                            val jsonPayload = eventDataBuf.toString().trim()
                            eventDataBuf.clear()
                            if (jsonPayload.isNotEmpty() && jsonPayload != "[DONE]") {
                                onEventJson(jsonPayload)
                            }
                        }
                        break
                    }
                    if (eventDataBuf.isNotEmpty()) {
                        val current = eventDataBuf.toString().trim()
                        if (looksLikeCompleteJsonObject(current)) {
                            eventDataBuf.clear()
                            onEventJson(current)
                        } else {
                            eventDataBuf.append('\n')
                        }
                    }
                    eventDataBuf.append(dataPart)
                }
            }
        }

        if (eventDataBuf.isNotEmpty()) {
            val remaining = eventDataBuf.toString().trim()
            eventDataBuf.clear()
            if (remaining.isNotEmpty() && remaining != "[DONE]") {
                onEventJson(remaining)
            }
        }
    }

    private fun looksLikeCompleteJsonObject(candidate: String): Boolean {
        if (!candidate.startsWith("{") || !candidate.endsWith("}")) return false
        return try {
            JSONObject(candidate)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun extractTextParts(responseObj: JSONObject): List<String> {
        val candidates = responseObj.optJSONArray("candidates") ?: return emptyList()
        val first = candidates.optJSONObject(0) ?: return emptyList()
        val content = first.optJSONObject("content") ?: return emptyList()
        val parts = content.optJSONArray("parts") ?: return emptyList()

        val texts = mutableListOf<String>()
        for (i in 0 until parts.length()) {
            val part = parts.optJSONObject(i) ?: continue
            if (part.optBoolean("thought", false)) continue
            val text = part.optString("text", "")
            if (text.isNotEmpty()) {
                texts.add(text)
            }
        }
        return texts
    }

    internal fun mapHttpErrorMessage(statusCode: Int, model: String, errorBody: String?): String {
        val detail = extractGoogleErrorMessage(errorBody)
        return when (statusCode) {
            400 -> "Richiesta Gemini non valida (400)${detail?.let { ": $it" } ?: "."}"
            401, 403 -> "Chiave API Gemini non valida o non autorizzata (HTTP $statusCode)."
            404 -> "Modello Gemini '$model' non trovato (HTTP 404)."
            429 -> "Quota o limite richieste Gemini superato (HTTP 429). Attendi qualche secondo o controlla il piano API."
            503 -> "Servizio Gemini temporaneamente sovraccarico (HTTP 503). Riprova tra poco."
            else -> "Errore Gemini HTTP $statusCode${detail?.let { ": $it" } ?: "."}"
        }
    }

    private fun extractGoogleErrorMessage(errorBody: String?): String? {
        if (errorBody.isNullOrBlank()) return null
        return runCatching {
            val root = JSONObject(errorBody)
            root.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    private fun mapNetworkException(e: Exception): GeminiBackendException {
        return when (e) {
            is GeminiBackendException -> e
            is SocketTimeoutException -> GeminiBackendException(
                null,
                "Timeout di rete verso Gemini: il server non ha risposto in tempo.",
                e
            )
            is UnknownHostException -> GeminiBackendException(
                null,
                "Connessione Internet assente o DNS non raggiungibile.",
                e
            )
            is IOException -> GeminiBackendException(
                null,
                "Errore di rete durante la comunicazione con Gemini: ${e.message ?: "I/O error"}",
                e
            )
            else -> GeminiBackendException(
                null,
                "Errore client Gemini: ${e.message ?: e.javaClass.simpleName}",
                e
            )
        }
    }
}

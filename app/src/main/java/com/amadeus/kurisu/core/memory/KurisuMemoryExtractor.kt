package com.amadeus.kurisu.core.memory

import com.amadeus.kurisu.core.llm.GeminiApiLlmBackend
import com.amadeus.kurisu.core.llm.KurisuResponseParser
import com.amadeus.kurisu.core.llm.LlmBackend
import com.amadeus.kurisu.core.llm.LlmTurnInput
import com.amadeus.kurisu.core.llm.UserProfile
import com.amadeus.kurisu.core.security.ApiKeyManager
import com.amadeus.kurisu.data.database.entities.ConversationMessage
import com.amadeus.kurisu.data.database.entities.KurisuMemoryEntity
import kotlinx.coroutines.flow.toList
import org.json.JSONArray
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Extracts 0..4 durable, non-duplicate long-term facts about the user from a chat session
 * via a targeted Gemini JSON call, sanitizing all secrets and deduplicating against saved memories.
 */
@Singleton
class KurisuMemoryExtractor @Inject constructor(
    private val llmBackend: LlmBackend,
    private val memoryRepository: KurisuMemoryRepository
) {

    companion object {
        private const val EXTRACTION_SYSTEM_PROMPT = """Sei un estrattore rigoroso di memoria a lungo termine per Amadeus Makise Kurisu.
Il tuo UNICO compito è analizzare la trascrizione della conversazione e restituire SOLO fatti NUOVI, VERI e DURATURI sull'utente reale (identità, preferenze, interessi, lavoro/studio, progetti ricorrenti, relazioni importanti, abitudini).

REGOLE RIGIDE:
1. Estrai al massimo 2–4 fatti davvero nuovi e utili per conversazioni future. Se non ci sono fatti nuovi e duraturi, restituisci un array vuoto.
2. NON estrarre saluti, battute momentanee, errori temporanei, né tratti o lore di Makise Kurisu.
3. NON duplicare né riformulare fatti già presenti nei ricordi esistenti o nel profilo utente.
4. NON includere MAI chiavi API, password, token, PIN o credenziali segrete.
5. Scrivi ogni fatto in italiano conciso, chiaro e in terza persona (es. "Programma in Kotlin su Android", "Preferisce risposte tecniche dirette").
6. Rispondi ESCLUSIVAMENTE con JSON valido nel formato:
{"memories":[{"content":"...","category":"IDENTITY|PREFERENCE|PROJECT|RELATIONSHIP|GENERAL"}]}"""

        internal fun stripCodeFences(raw: String): String {
            var cleaned = raw.trim()
            if (cleaned.startsWith("```")) {
                cleaned = cleaned
                    .removePrefix("```json")
                    .removePrefix("```JSON")
                    .removePrefix("```")
                    .trim()
                if (cleaned.endsWith("```")) {
                    cleaned = cleaned.removeSuffix("```").trim()
                }
            }
            return cleaned
        }

        fun parseCandidatesFromJson(rawJson: String): List<KurisuMemoryRepository.MemoryCandidate> {
            val cleaned = stripCodeFences(rawJson)
            if (cleaned.isBlank()) return emptyList()

            val array: JSONArray? = runCatching {
                when {
                    cleaned.startsWith("{") -> JSONObject(cleaned).optJSONArray("memories")
                    cleaned.startsWith("[") -> JSONArray(cleaned)
                    else -> {
                        val startObj = cleaned.indexOf('{')
                        val endObj = cleaned.lastIndexOf('}')
                        if (startObj >= 0 && endObj > startObj) {
                            JSONObject(cleaned.substring(startObj, endObj + 1)).optJSONArray("memories")
                        } else {
                            null
                        }
                    }
                }
            }.getOrNull()

            if (array == null) return emptyList()

            val out = mutableListOf<KurisuMemoryRepository.MemoryCandidate>()
            for (i in 0 until array.length()) {
                val item = array.opt(i)
                val (rawContent, rawCategory) = when (item) {
                    is JSONObject -> {
                        val content = item.optString("content", "")
                            .ifBlank { item.optString("fact", "") }
                        val cat = item.optString("category", KurisuMemoryEntity.CATEGORY_GENERAL)
                        content to cat
                    }
                    is String -> item to KurisuMemoryEntity.CATEGORY_GENERAL
                    else -> "" to KurisuMemoryEntity.CATEGORY_GENERAL
                }

                val safe = KurisuMemoryRepository.sanitizeMemoryText(rawContent)
                if (safe.length >= 4 && !safe.contains("[REDACTED_KEY]")) {
                    out.add(
                        KurisuMemoryRepository.MemoryCandidate(
                            content = safe,
                            category = KurisuMemoryEntity.normalizeCategory(rawCategory)
                        )
                    )
                }
            }
            return out
        }
    }

    suspend fun extractNewCandidates(
        messages: List<ConversationMessage>,
        existingMemories: List<KurisuMemoryEntity>,
        userProfile: UserProfile
    ): Result<List<KurisuMemoryRepository.MemoryCandidate>> {
        if (messages.isEmpty()) {
            return Result.success(emptyList())
        }

        val userPrompt = buildExtractionPrompt(messages, existingMemories, userProfile)
        val rawResponseResult: Result<String> = runCatching {
            val gemini = llmBackend as? GeminiApiLlmBackend
            if (gemini != null) {
                gemini.generateJsonCompletion(
                    systemPrompt = EXTRACTION_SYSTEM_PROMPT,
                    userPrompt = userPrompt,
                    maxTokens = 512,
                    temperature = 0.2
                ).getOrThrow()
            } else {
                llmBackend.generateStreaming(
                    LlmTurnInput(
                        systemPrompt = EXTRACTION_SYSTEM_PROMPT,
                        history = emptyList(),
                        userMessage = userPrompt,
                        formattedPrompt = userPrompt,
                        maxTokens = 512
                    )
                ).toList().joinToString("")
            }
        }

        return rawResponseResult.mapCatching { rawText ->
            val parsed = parseCandidatesFromJson(rawText)
            memoryRepository.filterNewCandidates(parsed)
        }
    }

    suspend fun extractAndSave(
        messages: List<ConversationMessage>,
        existingMemories: List<KurisuMemoryEntity>,
        userProfile: UserProfile
    ): Result<List<KurisuMemoryEntity>> {
        val candidatesResult = extractNewCandidates(messages, existingMemories, userProfile)
        return candidatesResult.mapCatching { candidates ->
            if (candidates.isEmpty()) {
                emptyList()
            } else {
                memoryRepository.addExtractedMemories(candidates)
            }
        }
    }

    internal fun buildExtractionPrompt(
        messages: List<ConversationMessage>,
        existingMemories: List<KurisuMemoryEntity>,
        userProfile: UserProfile
    ): String {
        val sb = StringBuilder()

        if (!userProfile.isEmpty()) {
            sb.append("### PROFILO UTENTE GIÀ NOTO\n")
            if (userProfile.userName.isNotBlank()) {
                sb.append("- Nome: ").append(ApiKeyManager.LogRedactor.redact(userProfile.userName.trim())).append('\n')
            }
            if (userProfile.userBio.isNotBlank()) {
                sb.append("- Bio: ").append(ApiKeyManager.LogRedactor.redact(userProfile.userBio.trim().take(1200))).append('\n')
            }
            sb.append('\n')
        }

        sb.append("### RICORDI GIÀ SALVATI (NON DUPLICARE)\n")
        if (existingMemories.isEmpty()) {
            sb.append("(Nessun ricordo salvato finora)\n")
        } else {
            existingMemories.take(40).forEach { mem ->
                sb.append("- [").append(mem.category).append("] ")
                    .append(ApiKeyManager.LogRedactor.redact(mem.content)).append('\n')
            }
        }

        sb.append("\n### TRASCRIZIONE CONVERSAZIONE\n")
        messages.takeLast(60).forEach { msg ->
            val speaker = if (msg.role.equals("USER", ignoreCase = true)) "Utente" else "Kurisu"
            val trimmed = msg.content.trim()
            val cleaned = if (!msg.role.equals("USER", ignoreCase = true) && (
                    trimmed.startsWith("[POSE:", ignoreCase = true) ||
                        trimmed.startsWith("[MOOD:", ignoreCase = true) ||
                        trimmed.contains("{\"tool\":")
                    )
            ) {
                KurisuResponseParser.parse(trimmed).spokenText.ifBlank { trimmed }
            } else {
                trimmed
            }
            val safeBody = ApiKeyManager.LogRedactor.redact(cleaned)
            if (safeBody.isNotBlank()) {
                sb.append(speaker).append(": ").append(safeBody).append('\n')
            }
        }

        sb.append("\nEstrai solo 0-4 fatti nuovi e duraturi sull'utente in formato JSON.")
        return sb.toString()
    }
}

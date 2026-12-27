package com.amadeus.kurisu.core.llm

import kotlinx.coroutines.flow.Flow

enum class AiEngineMode {
    CLOUD_API,
    LOCAL_GGUF
}

data class InlineDocument(val mime: String, val base64: String)
data class LlmTurnInput(
    val systemPrompt: String,
    val history: List<LlmPromptBuilder.ChatMessage>,
    val userMessage: String,
    val formattedPrompt: String = LlmPromptBuilder.formatPrompt(history, userMessage),
    val maxTokens: Int = 512,
    val attachment: InlineDocument? = null
)

/**
 * Unified LLM contract shared by Online (Gemini Cloud API) and future Offline (Local GGUF) backends.
 * Both implementations follow the exact same streaming token protocol:
 * `[POSE:FRONT|CROSSED][MOOD:<TAG>]` + optional single-line JSON tool call + Italian spoken text.
 */
interface LlmBackend {
    val mode: AiEngineMode

    fun generateStreaming(input: LlmTurnInput): Flow<String>

    fun generateStreaming(prompt: String, maxTokens: Int = 512): Flow<String> =
        generateStreaming(
            LlmTurnInput(
                systemPrompt = "",
                history = emptyList(),
                userMessage = prompt,
                formattedPrompt = prompt,
                maxTokens = maxTokens
            )
        )

    suspend fun warmup(): Boolean = true
    suspend fun unload(): Boolean = true
}

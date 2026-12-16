package com.amadeus.kurisu.ui.screens.main

// ── UI state machine for the main conversation screen ────────────────────────
sealed class UiState {
    /** No active session — mic is off, TTS is silent. */
    object Idle : UiState()

    /** Microphone is open; VAD is capturing user speech. */
    object Listening : UiState()

    /** Whisper / LLM inference is running; waiting for a response. */
    object Processing : UiState()

    /** Kurisu is speaking [text] via TTS. */
    data class Speaking(val text: String) : UiState()

    /** A recoverable or fatal error occurred. */
    data class Error(val message: String) : UiState()
}

data class ToolActionBanner(
    val text: String,
    val success: Boolean
)

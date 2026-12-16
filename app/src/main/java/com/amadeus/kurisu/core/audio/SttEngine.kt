package com.amadeus.kurisu.core.audio

import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

sealed class SttEvent {
    object ReadyForSpeech : SttEvent()
    object SpeechStarted : SttEvent()
    data class RmsChanged(val normalizedLevel: Float) : SttEvent()
    data class PartialResult(val text: String) : SttEvent()
    data class FinalResult(val text: String) : SttEvent()
    data class Empty(val reason: String) : SttEvent()
    data class Error(val code: Int, val reason: String) : SttEvent()
}

/**
 * Clean Speech-to-Text engine contract shared across Online (Android SpeechRecognizer)
 * and future Offline local implementations.
 */
interface SttEngine {
    val events: SharedFlow<SttEvent>
    val isListening: StateFlow<Boolean>
    val micAmplitude: StateFlow<Float>

    fun isAvailable(): Boolean
    fun hasRecordPermission(): Boolean
    suspend fun startListening(languageTag: String = "it-IT"): Boolean
    suspend fun stopListening()
    suspend fun cancel()
    fun release()
}

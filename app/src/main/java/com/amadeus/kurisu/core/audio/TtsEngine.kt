package com.amadeus.kurisu.core.audio

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.StateFlow

/**
 * Clean Text-to-Speech engine contract shared across Online (Android TextToSpeech)
 * and future local voice synthesizers.
 */
interface TtsEngine {
    val pcmAmplitude: StateFlow<Float>
    val isSpeaking: StateFlow<Boolean>
    val activeVoiceName: StateFlow<String>

    suspend fun initialize(): Boolean
    fun beginNewSession(): Int
    fun armPlaybackGate(sessionEpoch: Int, gate: CompletableDeferred<Unit>)
    suspend fun enqueueSentence(sentence: String, sessionEpoch: Int = 0)
    fun stopImmediately()
    fun playFarewellClipFast(onComplete: () -> Unit = {})
    fun stopFarewellClip()
    suspend fun release()
}

package com.amadeus.kurisu.core.audio

import android.util.Log
import com.amadeus.kurisu.core.tools.EnginePrivacyPolicy
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Pure policy helper governing the 15-30 minute silence timeout in Open Ears mode.
 */
class OpenEarsSilenceTracker(
    initialTimeMs: Long = 0L,
    timeoutMinutes: Int = AudioSettingsRepository.DEFAULT_OPEN_EARS_TIMEOUT_MIN
) {
    var timeoutMs: Long = timeoutMinutes
        .coerceIn(
            AudioSettingsRepository.MIN_OPEN_EARS_TIMEOUT_MIN,
            AudioSettingsRepository.MAX_OPEN_EARS_TIMEOUT_MIN
        ) * 60_000L
        private set

    var lastSpeechTimestampMs: Long = initialTimeMs
        private set

    fun updateTimeoutMinutes(minutes: Int) {
        timeoutMs = minutes
            .coerceIn(
                AudioSettingsRepository.MIN_OPEN_EARS_TIMEOUT_MIN,
                AudioSettingsRepository.MAX_OPEN_EARS_TIMEOUT_MIN
            ) * 60_000L
    }

    fun onSpeechDetected(nowMs: Long) {
        lastSpeechTimestampMs = nowMs
    }

    fun resetTimer(nowMs: Long) {
        lastSpeechTimestampMs = nowMs
    }

    fun isExpired(nowMs: Long): Boolean {
        if (lastSpeechTimestampMs <= 0L) return false
        return (nowMs - lastSpeechTimestampMs) >= timeoutMs
    }

    fun remainingMillis(nowMs: Long): Long {
        if (lastSpeechTimestampMs <= 0L) return timeoutMs
        return (timeoutMs - (nowMs - lastSpeechTimestampMs)).coerceAtLeast(0L)
    }
}

/**
 * Coordinates the 90-second Echo Ring Buffer (< 3 MB in RAM) for offline-capable modes.
 * Under [com.amadeus.kurisu.core.llm.AiEngineMode.CLOUD_API], [EnginePrivacyPolicy]
 * automatically disables ambient buffer capture and cloud transmission.
 */
@Singleton
class EchoBufferCoordinator @Inject constructor(
    private val audioSettingsRepository: AudioSettingsRepository
) {
    companion object {
        private const val TAG = "EchoBufferCoordinator"
    }

    data class EchoEvent(
        val instruction: String,
        val transcript: String,
        val durationSeconds: Float,
        val hadSpeech: Boolean,
        val triggeredByTile: Boolean
    )

    val ringBuffer = EchoRingBuffer()

    private val _echoEvents = MutableSharedFlow<EchoEvent>(extraBufferCapacity = 8)
    val echoEvents: SharedFlow<EchoEvent> = _echoEvents.asSharedFlow()

    fun appendAudio(samples: ShortArray, count: Int) {
        ringBuffer.write(samples, count)
    }

    fun getBufferedDurationSeconds(): Float = ringBuffer.getBufferedDurationSeconds()

    fun clearBuffer() {
        ringBuffer.clear()
    }

    suspend fun freezeAndTranscribe(
        instruction: String,
        triggeredByTile: Boolean = false
    ): EchoEvent {
        val mode = runCatching { audioSettingsRepository.getSnapshot().aiEngineMode }
            .getOrDefault(com.amadeus.kurisu.core.llm.AiEngineMode.CLOUD_API)

        if (!EnginePrivacyPolicy.allowAmbientEchoCapture(mode)) {
            Log.i(TAG, "Echo 90s buffer disabled by EnginePrivacyPolicy in $mode")
            val blockedEvent = EchoEvent(
                instruction = instruction,
                transcript = "",
                durationSeconds = 0f,
                hadSpeech = false,
                triggeredByTile = triggeredByTile
            )
            _echoEvents.tryEmit(blockedEvent)
            return blockedEvent
        }

        val duration = ringBuffer.getBufferedDurationSeconds()
        val event = EchoEvent(
            instruction = instruction,
            transcript = "",
            durationSeconds = duration,
            hadSpeech = false,
            triggeredByTile = triggeredByTile
        )
        _echoEvents.emit(event)
        return event
    }
}

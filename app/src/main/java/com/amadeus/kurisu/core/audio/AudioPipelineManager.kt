package com.amadeus.kurisu.core.audio

import android.util.Log
import com.amadeus.kurisu.core.llm.AiEngineMode
import com.amadeus.kurisu.core.tools.EnginePrivacyPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

enum class CaptureMode {
    IDLE,
    WAKE_WORD_STANDBY,
    ACTIVE_TURN,
    OPEN_EARS,
    SUSPENDED
}

sealed class AudioPipelineEvent {
    data class WakeWordTriggered(val keyword: String) : AudioPipelineEvent()
    data class TranscriptReady(
        val text: String,
        val speakerName: String?,
        val fromOpenEars: Boolean
    ) : AudioPipelineEvent()
    data class CaptureCompletedEmpty(val reason: String) : AudioPipelineEvent()
    object OpenEarsAutoTimedOut : AudioPipelineEvent()
    object MicPermissionMissing : AudioPipelineEvent()
}

/**
 * Central Hardware Microphone & Audio Routing Coordinator backed by clean [SttEngine] & [TtsEngine]
 * interfaces (lightweight Android SpeechRecognizer + TextToSpeech in Online mode).
 *
 * Guarantees:
 * - Runtime permission check (`RECORD_AUDIO`) before any microphone operation.
 * - Diagnostic STT timeout watchdogs so the UI never stalls in `LISTENING` or `THINKING`.
 * - Immediate hardware release on real phone calls or external AudioFocus loss.
 */
@Singleton
class AudioPipelineManager @Inject constructor(
    private val audioSettingsRepository: AudioSettingsRepository,
    private val audioFocusController: AudioFocusController,
    private val sttEngine: SttEngine,
    private val ttsEngine: TtsEngine
) {
    companion object {
        private const val TAG = "AudioPipelineManager"
        private const val STT_ACTIVE_TIMEOUT_MS = 25_000L
        private const val STT_FINALIZE_TIMEOUT_MS = 6_000L
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _captureMode = MutableStateFlow(CaptureMode.IDLE)
    val captureMode: StateFlow<CaptureMode> = _captureMode.asStateFlow()

    private val _micAmplitude = MutableStateFlow(0f)
    val micAmplitude: StateFlow<Float> = _micAmplitude.asStateFlow()

    private val _isSpeechDetected = MutableStateFlow(false)
    val isSpeechDetected: StateFlow<Boolean> = _isSpeechDetected.asStateFlow()

    private val _lastSpeakerName = MutableStateFlow<String?>(null)
    val lastSpeakerName: StateFlow<String?> = _lastSpeakerName.asStateFlow()

    private val _isMuted = MutableStateFlow(false)
    val isMuted: StateFlow<Boolean> = _isMuted.asStateFlow()

    private val _events = MutableSharedFlow<AudioPipelineEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<AudioPipelineEvent> = _events.asSharedFlow()

    private var sttWatchdogJob: Job? = null

    init {
        wireAudioFocusCallbacks()
        observeSttStreams()
    }

    private fun wireAudioFocusCallbacks() {
        audioFocusController.currentCaptureTargetProvider = {
            AudioFocusStateMachine.CaptureResumeTarget.NONE
        }

        audioFocusController.onSuspendAudioRequested = { reason ->
            Log.i(TAG, "Suspending audio capture ($reason)")
            ttsEngine.stopImmediately()
            suspendCaptureInternal()
        }

        audioFocusController.onResumeAudioRequested = {
            if (_captureMode.value == CaptureMode.SUSPENDED) {
                _captureMode.value = CaptureMode.IDLE
            }
        }
    }

    private fun observeSttStreams() {
        scope.launch {
            sttEngine.micAmplitude.collect { amp ->
                _micAmplitude.value = if (_isMuted.value) 0f else amp
            }
        }

        scope.launch {
            sttEngine.events.collect { event ->
                when (event) {
                    is SttEvent.ReadyForSpeech -> Unit
                    is SttEvent.SpeechStarted -> _isSpeechDetected.value = true
                    is SttEvent.RmsChanged -> Unit
                    is SttEvent.PartialResult -> Unit
                    is SttEvent.FinalResult -> {
                        cancelSttWatchdog()
                        _isSpeechDetected.value = false
                        _micAmplitude.value = 0f
                        _captureMode.value = CaptureMode.IDLE

                        val cleaned = event.text.trim()
                        if (cleaned.isNotEmpty()) {
                            val mode = runCatching { audioSettingsRepository.getSnapshot().aiEngineMode }
                                .getOrDefault(AiEngineMode.CLOUD_API)
                            val safeSpeaker = EnginePrivacyPolicy.sanitizeSpeakerName(_lastSpeakerName.value, mode)
                            _events.emit(
                                AudioPipelineEvent.TranscriptReady(
                                    text = cleaned,
                                    speakerName = safeSpeaker,
                                    fromOpenEars = false
                                )
                            )
                        } else {
                            _events.emit(AudioPipelineEvent.CaptureCompletedEmpty("Nessuna frase riconosciuta."))
                        }
                    }
                    is SttEvent.Empty -> {
                        cancelSttWatchdog()
                        _isSpeechDetected.value = false
                        _micAmplitude.value = 0f
                        _captureMode.value = CaptureMode.IDLE
                        _events.emit(AudioPipelineEvent.CaptureCompletedEmpty(event.reason))
                    }
                    is SttEvent.Error -> {
                        cancelSttWatchdog()
                        _isSpeechDetected.value = false
                        _micAmplitude.value = 0f
                        _captureMode.value = CaptureMode.IDLE
                        if (!hasRecordPermission()) {
                            _events.emit(AudioPipelineEvent.MicPermissionMissing)
                        } else {
                            _events.emit(AudioPipelineEvent.CaptureCompletedEmpty(event.reason))
                        }
                    }
                }
            }
        }
    }

    fun hasRecordPermission(): Boolean = sttEngine.hasRecordPermission()

    fun setMuted(muted: Boolean) {
        _isMuted.value = muted
        if (muted) {
            _micAmplitude.value = 0f
            _isSpeechDetected.value = false
            if (_captureMode.value == CaptureMode.ACTIVE_TURN) {
                scope.launch { sttEngine.cancel() }
                _captureMode.value = CaptureMode.IDLE
            }
        }
    }

    suspend fun startSingleTurnListening() {
        if (!audioFocusController.stateMachine.current.isMicrophoneAllowed) {
            Log.w(TAG, "Microphone currently suspended by active phone call or external audio")
            _events.emit(AudioPipelineEvent.CaptureCompletedEmpty("Microfono sospeso per chiamata o audio esterno."))
            return
        }

        if (_isMuted.value) {
            _events.emit(AudioPipelineEvent.CaptureCompletedEmpty("Microfono disattivato (Muto attivo)."))
            return
        }

        if (!hasRecordPermission()) {
            Log.w(TAG, "RECORD_AUDIO missing; aborting single-turn listening cleanly")
            _captureMode.value = CaptureMode.IDLE
            _events.emit(AudioPipelineEvent.MicPermissionMissing)
            return
        }

        ttsEngine.stopImmediately()
        _isSpeechDetected.value = false
        _captureMode.value = CaptureMode.ACTIVE_TURN
        armSttWatchdog(STT_ACTIVE_TIMEOUT_MS, "Timeout ascolto vocale: nessun parlato rilevato.")

        val started = sttEngine.startListening()
        if (!started) {
            cancelSttWatchdog()
            _captureMode.value = CaptureMode.IDLE
        }
    }

    suspend fun stopSingleTurnAndTranscribe() {
        if (_captureMode.value != CaptureMode.ACTIVE_TURN) return
        armSttWatchdog(STT_FINALIZE_TIMEOUT_MS, "Timeout trascrizione vocale Android.")
        sttEngine.stopListening()
    }

    suspend fun tapToInterrupt(reopenMic: Boolean = false) {
        cancelSttWatchdog()
        ttsEngine.stopImmediately()
        if (reopenMic) {
            startSingleTurnListening()
        } else {
            sttEngine.cancel()
            _micAmplitude.value = 0f
            _isSpeechDetected.value = false
            _captureMode.value = CaptureMode.IDLE
        }
    }

    suspend fun setWakeWordEnabled(enabled: Boolean) {
        val mode = audioSettingsRepository.getSnapshot().aiEngineMode
        if (mode == AiEngineMode.CLOUD_API && enabled) {
            audioSettingsRepository.setWakeWordEnabled(false)
            return
        }
        audioSettingsRepository.setWakeWordEnabled(enabled)
    }

    suspend fun setOpenEarsEnabled(enabled: Boolean) {
        val mode = audioSettingsRepository.getSnapshot().aiEngineMode
        if (mode == AiEngineMode.CLOUD_API && enabled) {
            audioSettingsRepository.setOpenEarsEnabled(false)
            return
        }
        audioSettingsRepository.setOpenEarsEnabled(enabled)
    }

    suspend fun setSilentModeEnabled(enabled: Boolean) {
        audioSettingsRepository.setSilentModeEnabled(enabled)
        if (enabled) {
            ttsEngine.stopImmediately()
        }
    }

    fun onRealCallRinging() {
        audioFocusController.notifyRealCallStarted()
    }

    fun onRealCallOffhook() {
        ttsEngine.stopFarewellClip()
        suspendCaptureInternal()
    }

    fun onRealCallEnded() {
        audioFocusController.notifyRealCallEnded()
    }

    private fun armSttWatchdog(timeoutMs: Long, reason: String) {
        cancelSttWatchdog()
        sttWatchdogJob = scope.launch {
            delay(timeoutMs)
            if (_captureMode.value == CaptureMode.ACTIVE_TURN || sttEngine.isListening.value) {
                Log.w(TAG, "STT watchdog triggered ($timeoutMs ms): $reason")
                runCatching { sttEngine.cancel() }
                _isSpeechDetected.value = false
                _micAmplitude.value = 0f
                _captureMode.value = CaptureMode.IDLE
                _events.emit(AudioPipelineEvent.CaptureCompletedEmpty(reason))
            }
        }
    }

    private fun cancelSttWatchdog() {
        sttWatchdogJob?.cancel()
        sttWatchdogJob = null
    }

    private fun suspendCaptureInternal() {
        cancelSttWatchdog()
        scope.launch {
            runCatching { sttEngine.cancel() }
        }
        _micAmplitude.value = 0f
        _isSpeechDetected.value = false
        _captureMode.value = CaptureMode.SUSPENDED
    }
}

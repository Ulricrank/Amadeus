package com.amadeus.kurisu.core.audio

import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Pure JVM-testable state machine governing audio focus transitions,
 * real phone call overrides, and automatic resume restoration.
 */
class AudioFocusStateMachine {

    enum class CaptureResumeTarget {
        NONE,
        WAKE_WORD,
        OPEN_EARS
    }

    data class FocusState(
        val hasAudioFocus: Boolean = false,
        val isSuspendedByExternalAudio: Boolean = false,
        val isRealCallActive: Boolean = false,
        val resumeTargetAfterRestore: CaptureResumeTarget = CaptureResumeTarget.NONE
    ) {
        val isMicrophoneAllowed: Boolean
            get() = !isSuspendedByExternalAudio && !isRealCallActive
    }

    private val _state = MutableStateFlow(FocusState())
    val state: StateFlow<FocusState> = _state.asStateFlow()

    val current: FocusState get() = _state.value

    fun onFocusGranted(): FocusState {
        val prev = _state.value
        val next = prev.copy(
            hasAudioFocus = true,
            isSuspendedByExternalAudio = false
        )
        _state.value = next
        return next
    }

    fun onFocusLost(
        transient: Boolean,
        activeTargetBeforeLoss: CaptureResumeTarget
    ): FocusState {
        val prev = _state.value
        val savedTarget = if (prev.resumeTargetAfterRestore != CaptureResumeTarget.NONE) {
            prev.resumeTargetAfterRestore
        } else {
            activeTargetBeforeLoss
        }
        val next = prev.copy(
            hasAudioFocus = false,
            isSuspendedByExternalAudio = true,
            resumeTargetAfterRestore = if (transient) savedTarget else activeTargetBeforeLoss
        )
        _state.value = next
        return next
    }

    fun onRealCallStarted(activeTargetBeforeCall: CaptureResumeTarget): FocusState {
        val prev = _state.value
        val savedTarget = if (prev.resumeTargetAfterRestore != CaptureResumeTarget.NONE) {
            prev.resumeTargetAfterRestore
        } else {
            activeTargetBeforeCall
        }
        val next = prev.copy(
            isRealCallActive = true,
            resumeTargetAfterRestore = savedTarget
        )
        _state.value = next
        return next
    }

    fun onRealCallEnded(): FocusState {
        val next = _state.value.copy(isRealCallActive = false)
        _state.value = next
        return next
    }

    fun consumeResumeTarget(): CaptureResumeTarget {
        val current = _state.value
        if (!current.isMicrophoneAllowed) return CaptureResumeTarget.NONE
        val target = current.resumeTargetAfterRestore
        _state.value = current.copy(resumeTargetAfterRestore = CaptureResumeTarget.NONE)
        return target
    }
}

@Singleton
class AudioFocusController @Inject constructor(
    private val audioManager: AudioManager
) {
    companion object {
        private const val TAG = "AudioFocusController"
    }

    val stateMachine = AudioFocusStateMachine()
    val focusState: StateFlow<AudioFocusStateMachine.FocusState> = stateMachine.state

    var onSuspendAudioRequested: ((reason: String) -> Unit)? = null
    var onResumeAudioRequested: ((target: AudioFocusStateMachine.CaptureResumeTarget) -> Unit)? = null
    var currentCaptureTargetProvider: (() -> AudioFocusStateMachine.CaptureResumeTarget)? = null

    private var focusRequest: AudioFocusRequest? = null

    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                val transient = focusChange != AudioManager.AUDIOFOCUS_LOSS
                val currentTarget = currentCaptureTargetProvider?.invoke()
                    ?: AudioFocusStateMachine.CaptureResumeTarget.NONE
                stateMachine.onFocusLost(transient = transient, activeTargetBeforeLoss = currentTarget)
                Log.i(TAG, "AudioFocus lost ($focusChange): suspending mic & TTS cleanly")
                onSuspendAudioRequested?.invoke("audio_focus_lost_$focusChange")
            }

            AudioManager.AUDIOFOCUS_GAIN -> {
                val next = stateMachine.onFocusGranted()
                Log.i(TAG, "AudioFocus regained (callActive=${next.isRealCallActive})")
                if (next.isMicrophoneAllowed) {
                    val target = stateMachine.consumeResumeTarget()
                    if (target != AudioFocusStateMachine.CaptureResumeTarget.NONE) {
                        onResumeAudioRequested?.invoke(target)
                    }
                }
            }
        }
    }

    fun requestPlaybackFocus(): Boolean {
        return try {
            val res = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
                val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(attrs)
                    .setAcceptsDelayedFocusGain(true)
                    .setOnAudioFocusChangeListener(focusChangeListener)
                    .build()
                focusRequest = req
                audioManager.requestAudioFocus(req)
            } else {
                @Suppress("DEPRECATION")
                audioManager.requestAudioFocus(
                    focusChangeListener,
                    AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
                )
            }
            val granted = res == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            if (granted) {
                stateMachine.onFocusGranted()
            }
            granted
        } catch (e: Exception) {
            Log.w(TAG, "Failed requesting AudioFocus: ${e.message}")
            true
        }
    }

    fun abandonFocus() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
                focusRequest = null
            } else {
                @Suppress("DEPRECATION")
                audioManager.abandonAudioFocus(focusChangeListener)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed abandoning AudioFocus: ${e.message}")
        }
    }

    fun notifyRealCallStarted() {
        val currentTarget = currentCaptureTargetProvider?.invoke()
            ?: AudioFocusStateMachine.CaptureResumeTarget.NONE
        stateMachine.onRealCallStarted(currentTarget)
        onSuspendAudioRequested?.invoke("real_phone_call")
    }

    fun notifyRealCallEnded() {
        val next = stateMachine.onRealCallEnded()
        if (next.isMicrophoneAllowed) {
            val target = stateMachine.consumeResumeTarget()
            if (target != AudioFocusStateMachine.CaptureResumeTarget.NONE) {
                onResumeAudioRequested?.invoke(target)
            }
        }
    }
}

package com.amadeus.kurisu.core.mood

import com.amadeus.kurisu.core.audio.AudioSettingsRepository
import com.amadeus.kurisu.core.llm.KurisuMood
import com.amadeus.kurisu.core.llm.KurisuPose
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Orchestrates the 5-state Kurisu visual machine + post-speech hold:
 *
 *  IDLE -> LISTENING -> THINKING (>400ms before [POSE:][MOOD:])
 *       -> REACTING (configurable REACTION_DELAY_MS, parallel TTS pre-synthesis gate)
 *       -> SPEAKING -> POST_SPEAK_HOLD (3500ms) -> IDLE
 *
 * Tap-to-Interrupt and incoming real phone calls preempt every timer with 0ms delay.
 */
class KurisuVisualStateMachine(
    private val scope: CoroutineScope,
    private val controller: KurisuPoseAndMoodController = KurisuPoseAndMoodController()
) {
    companion object {
        const val THINKING_THRESHOLD_MS = 400L
        const val DEFAULT_REACTION_DELAY_MS = AudioSettingsRepository.DEFAULT_REACTION_DELAY_MS
        const val POST_SPEAK_HOLD_MS = 3_500L
    }

    private val _visualState = MutableStateFlow(KurisuVisualState.IDLE)
    val visualState: StateFlow<KurisuVisualState> = _visualState.asStateFlow()

    private val _currentPose = MutableStateFlow(KurisuPose.FRONT)
    val currentPose: StateFlow<KurisuPose> = _currentPose.asStateFlow()

    private val _currentMood = MutableStateFlow(KurisuMood.NEUTRAL)
    val currentMood: StateFlow<KurisuMood> = _currentMood.asStateFlow()

    private val _visualTarget = MutableStateFlow(
        controller.resolve(KurisuVisualState.IDLE, KurisuPose.FRONT, KurisuMood.NEUTRAL)
    )
    val visualTarget: StateFlow<KurisuVisualTarget> = _visualTarget.asStateFlow()

    private var thinkingTimerJob: Job? = null
    private var reactionDelayJob: Job? = null
    private var postSpeakHoldJob: Job? = null
    private var activeReactionGate: CompletableDeferred<Unit>? = null

    @Volatile
    private var tagsReceivedForTurn = false

    @Volatile
    private var reactionWindowMsForTurn = DEFAULT_REACTION_DELAY_MS

    private fun refreshTarget() {
        _visualTarget.value = controller.resolve(
            visualState = _visualState.value,
            pose = _currentPose.value,
            mood = _currentMood.value
        )
    }

    private fun cancelAllTimers() {
        thinkingTimerJob?.cancel()
        thinkingTimerJob = null
        reactionDelayJob?.cancel()
        reactionDelayJob = null
        postSpeakHoldJob?.cancel()
        postSpeakHoldJob = null
    }

    fun onListeningStarted() {
        cancelAllTimers()
        activeReactionGate?.cancel()
        activeReactionGate = null
        _currentPose.value = KurisuPose.FRONT
        _currentMood.value = KurisuMood.CURIOUS
        _visualState.value = KurisuVisualState.LISTENING
        refreshTarget()
    }

    fun onListeningCancelledToIdle() {
        if (_visualState.value == KurisuVisualState.LISTENING) {
            resetToIdle()
        }
    }

    /**
     * Called when user text/transcript starts Gemma-3 inference.
     * Returns a [CompletableDeferred] playback gate that completes once `reactionDelayMs`
     * has elapsed after `[POSE:...][MOOD:...]` is emitted (allowing parallel TTS pre-synthesis).
     */
    fun onInferenceStarted(reactionDelayMs: Long = DEFAULT_REACTION_DELAY_MS): CompletableDeferred<Unit> {
        cancelAllTimers()
        activeReactionGate?.cancel()

        val clampedDelay = reactionDelayMs.coerceIn(
            AudioSettingsRepository.MIN_REACTION_DELAY_MS,
            AudioSettingsRepository.MAX_REACTION_DELAY_MS
        )
        reactionWindowMsForTurn = clampedDelay
        tagsReceivedForTurn = false

        val gate = CompletableDeferred<Unit>()
        activeReactionGate = gate

        thinkingTimerJob = scope.launch {
            delay(THINKING_THRESHOLD_MS)
            if (!tagsReceivedForTurn) {
                _currentPose.value = KurisuPose.FRONT
                _currentMood.value = KurisuMood.THINKING
                _visualState.value = KurisuVisualState.THINKING
                refreshTarget()
            }
        }

        return gate
    }

    /**
     * Enters THINKING state immediately (used during STT / network processing watchdog phases
     * when we want immediate visual feedback or before token streaming begins).
     */
    fun onThinkingImmediate() {
        thinkingTimerJob?.cancel()
        thinkingTimerJob = null
        if (!tagsReceivedForTurn) {
            _currentPose.value = KurisuPose.FRONT
            _currentMood.value = KurisuMood.THINKING
            _visualState.value = KurisuVisualState.THINKING
            refreshTarget()
        }
    }

    /**
     * Called as soon as `[POSE:...][MOOD:...]` (or content fallback) is emitted by [SentenceStreamBuffer].
     */
    fun onPoseAndMoodParsed(pose: KurisuPose, mood: KurisuMood) {
        if (tagsReceivedForTurn) return
        tagsReceivedForTurn = true
        thinkingTimerJob?.cancel()
        thinkingTimerJob = null

        _currentPose.value = pose
        _currentMood.value = mood
        _visualState.value = KurisuVisualState.REACTING
        refreshTarget()

        val gate = activeReactionGate
        val delayMs = reactionWindowMsForTurn
        if (delayMs <= 0L) {
            gate?.complete(Unit)
        } else {
            reactionDelayJob?.cancel()
            reactionDelayJob = scope.launch {
                delay(delayMs)
                gate?.complete(Unit)
            }
        }
    }

    /**
     * Called when `TtsEngine.isSpeaking` becomes true (`onStart`).
     */
    fun onTtsStart() {
        postSpeakHoldJob?.cancel()
        postSpeakHoldJob = null
        thinkingTimerJob?.cancel()
        thinkingTimerJob = null
        activeReactionGate?.complete(Unit)
        if (_visualState.value != KurisuVisualState.SPEAKING) {
            _visualState.value = KurisuVisualState.SPEAKING
            refreshTarget()
        }
    }

    /**
     * Called when `TtsEngine.isSpeaking` becomes false (`onDone`).
     * Holds the static `(pose, mood)` expression for [POST_SPEAK_HOLD_MS] = 3500ms,
     * then transitions back to [KurisuVisualState.IDLE] unless preempted by mic activation.
     */
    fun onTtsDone() {
        if (_visualState.value == KurisuVisualState.IDLE ||
            _visualState.value == KurisuVisualState.LISTENING
        ) {
            return
        }
        postSpeakHoldJob?.cancel()
        _visualState.value = KurisuVisualState.POST_SPEAK_HOLD
        refreshTarget()

        postSpeakHoldJob = scope.launch {
            delay(POST_SPEAK_HOLD_MS)
            if (_visualState.value == KurisuVisualState.POST_SPEAK_HOLD) {
                _visualState.value = KurisuVisualState.IDLE
                refreshTarget()
            }
        }
    }

    /**
     * Called if an LLM turn finishes without invoking TTS speaker output (e.g. silent mode
     * or empty text). Respects remaining reaction window if active, then holds post-speak and idles.
     */
    fun onTurnFinishedWithoutSpeech() {
        if (_visualState.value == KurisuVisualState.LISTENING ||
            _visualState.value == KurisuVisualState.SPEAKING
        ) {
            return
        }
        val remainingReactionJob = reactionDelayJob
        postSpeakHoldJob?.cancel()
        postSpeakHoldJob = scope.launch {
            if (remainingReactionJob != null && remainingReactionJob.isActive) {
                remainingReactionJob.join()
            } else {
                activeReactionGate?.complete(Unit)
            }
            if (_visualState.value == KurisuVisualState.REACTING ||
                _visualState.value == KurisuVisualState.THINKING
            ) {
                _visualState.value = KurisuVisualState.POST_SPEAK_HOLD
                refreshTarget()
                delay(POST_SPEAK_HOLD_MS)
                if (_visualState.value == KurisuVisualState.POST_SPEAK_HOLD) {
                    _visualState.value = KurisuVisualState.IDLE
                    refreshTarget()
                }
            }
        }
    }

    /**
     * Immediate zero-delay preemption for Tap-to-Interrupt or incoming real phone calls.
     */
    fun interruptImmediately(reopenMic: Boolean = false) {
        cancelAllTimers()
        activeReactionGate?.cancel()
        activeReactionGate = null
        tagsReceivedForTurn = false

        if (reopenMic) {
            _currentPose.value = KurisuPose.FRONT
            _currentMood.value = KurisuMood.CURIOUS
            _visualState.value = KurisuVisualState.LISTENING
        } else {
            _visualState.value = KurisuVisualState.IDLE
        }
        refreshTarget()
    }

    fun applyDirectMoodAndState(pose: KurisuPose, mood: KurisuMood, state: KurisuVisualState) {
        cancelAllTimers()
        activeReactionGate?.complete(Unit)
        _currentPose.value = pose
        _currentMood.value = mood
        _visualState.value = state
        refreshTarget()
    }

    fun resetToIdle() {
        cancelAllTimers()
        activeReactionGate?.cancel()
        activeReactionGate = null
        tagsReceivedForTurn = false
        _currentPose.value = KurisuPose.FRONT
        _currentMood.value = KurisuMood.NEUTRAL
        _visualState.value = KurisuVisualState.IDLE
        refreshTarget()
    }
}

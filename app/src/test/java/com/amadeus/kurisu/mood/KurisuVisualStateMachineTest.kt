package com.amadeus.kurisu.mood

import com.amadeus.kurisu.core.llm.KurisuMood
import com.amadeus.kurisu.core.llm.KurisuPose
import com.amadeus.kurisu.core.mood.KurisuVisualState
import com.amadeus.kurisu.core.mood.KurisuVisualStateMachine
import com.amadeus.kurisu.core.mood.KurisuVisualTarget
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class KurisuVisualStateMachineTest {

    @Test
    fun testFullFiveStateLifecycleWithThinkingAndReactionAndPostSpeakHold() = runTest {
        val sm = KurisuVisualStateMachine(backgroundScope)

        // 1. Starts IDLE -> kurisu_front_neutral
        assertEquals(KurisuVisualState.IDLE, sm.visualState.value)
        assertEquals("kurisu_front_neutral", (sm.visualTarget.value as KurisuVisualTarget.Static).drawableName)

        // 2. User speaks -> LISTENING -> kurisu_listening
        sm.onListeningStarted()
        assertEquals(KurisuVisualState.LISTENING, sm.visualState.value)
        assertEquals("kurisu_listening", (sm.visualTarget.value as KurisuVisualTarget.Static).drawableName)

        // 3. Gemma-3 starts -> stays non-THINKING before 400ms, enters THINKING after >400ms
        val gate = sm.onInferenceStarted(reactionDelayMs = 2_200L)
        advanceTimeBy(350L)
        runCurrent()
        assertNotEquals(KurisuVisualState.THINKING, sm.visualState.value)

        advanceTimeBy(60L) // total 410ms > 400ms
        runCurrent()
        assertEquals(KurisuVisualState.THINKING, sm.visualState.value)
        assertEquals("kurisu_eyes_closed_serious", (sm.visualTarget.value as KurisuVisualTarget.Static).drawableName)

        // 4. [POSE:CROSSED][MOOD:BLUSH] parsed -> enters REACTING immediately; gate waits remaining 2200ms
        sm.onPoseAndMoodParsed(KurisuPose.CROSSED, KurisuMood.BLUSH)
        assertEquals(KurisuVisualState.REACTING, sm.visualState.value)
        assertEquals("kurisu_crossed_neutral", (sm.visualTarget.value as KurisuVisualTarget.Static).drawableName)
        assertFalse("Gate must still hold during REACTION_DELAY_MS", gate.isCompleted)

        // Suppose parallel TTS synthesis finishes in 500ms (< 2200ms): gate still holds remaining 1700ms
        advanceTimeBy(2_100L)
        runCurrent()
        assertFalse(gate.isCompleted)

        advanceTimeBy(100L) // 2200ms reached -> gate opens immediately
        runCurrent()
        assertTrue(gate.isCompleted)

        // 5. TTS onStart -> SPEAKING with crossed talking frames
        sm.onTtsStart()
        assertEquals(KurisuVisualState.SPEAKING, sm.visualState.value)
        val speakingTarget = sm.visualTarget.value as KurisuVisualTarget.Talking
        assertEquals("kurisu_talk_crossed_01", speakingTarget.frameNames.first())

        // 6. TTS onDone -> POST_SPEAK_HOLD (same pose/mood) for 3500ms -> IDLE
        sm.onTtsDone()
        assertEquals(KurisuVisualState.POST_SPEAK_HOLD, sm.visualState.value)
        assertEquals("kurisu_crossed_neutral", (sm.visualTarget.value as KurisuVisualTarget.Static).drawableName)

        advanceTimeBy(3_400L)
        runCurrent()
        assertEquals(KurisuVisualState.POST_SPEAK_HOLD, sm.visualState.value)

        advanceTimeBy(100L) // 3500ms elapsed
        runCurrent()
        assertEquals(KurisuVisualState.IDLE, sm.visualState.value)
        assertEquals("kurisu_front_neutral", (sm.visualTarget.value as KurisuVisualTarget.Static).drawableName)
    }

    @Test
    fun testFastTagsBefore400msSkipThinkingAndSlowSynthesisHasZeroExtraDelay() = runTest {
        val sm = KurisuVisualStateMachine(backgroundScope)
        val gate = sm.onInferenceStarted(reactionDelayMs = 2_200L)

        // Tags arrive in 120ms (< 400ms) -> never enters THINKING
        advanceTimeBy(120L)
        sm.onPoseAndMoodParsed(KurisuPose.FRONT, KurisuMood.CURIOUS)
        assertEquals(KurisuVisualState.REACTING, sm.visualState.value)
        assertEquals("kurisu_curious", (sm.visualTarget.value as KurisuVisualTarget.Static).drawableName)

        // Even after 400ms total, stays REACTING (thinking timer cancelled)
        advanceTimeBy(350L)
        runCurrent()
        assertEquals(KurisuVisualState.REACTING, sm.visualState.value)

        // If synthesis took 2600ms (> 2200ms), gate is ALREADY completed at 2200ms -> 0ms extra wait
        advanceTimeBy(2_200L)
        runCurrent()
        assertTrue(gate.isCompleted)

        // Zero-ms reaction delay completes gate immediately
        val zeroGate = sm.onInferenceStarted(reactionDelayMs = 0L)
        sm.onPoseAndMoodParsed(KurisuPose.FRONT, KurisuMood.HAPPY)
        assertTrue(zeroGate.isCompleted)
    }

    @Test
    fun testImmediateZeroDelayInterruptionFromReactingAndPostSpeakHold() = runTest {
        val sm = KurisuVisualStateMachine(backgroundScope)
        val gate = sm.onInferenceStarted(reactionDelayMs = 2_200L)
        sm.onPoseAndMoodParsed(KurisuPose.CROSSED, KurisuMood.ANNOYED)
        assertEquals(KurisuVisualState.REACTING, sm.visualState.value)

        // Tap-to-Interrupt during REACTING -> jumps straight to LISTENING with 0ms delay & cancels gate
        sm.interruptImmediately(reopenMic = true)
        assertEquals(KurisuVisualState.LISTENING, sm.visualState.value)
        assertEquals("kurisu_listening", (sm.visualTarget.value as KurisuVisualTarget.Static).drawableName)
        assertTrue(gate.isCancelled)

        // Real call interruption during POST_SPEAK_HOLD -> jumps straight to IDLE with 0ms delay
        sm.onInferenceStarted(1_000L)
        sm.onPoseAndMoodParsed(KurisuPose.FRONT, KurisuMood.SAD)
        sm.onTtsStart()
        sm.onTtsDone()
        assertEquals(KurisuVisualState.POST_SPEAK_HOLD, sm.visualState.value)

        sm.interruptImmediately(reopenMic = false)
        assertEquals(KurisuVisualState.IDLE, sm.visualState.value)
        assertEquals("kurisu_front_neutral", (sm.visualTarget.value as KurisuVisualTarget.Static).drawableName)
    }
}

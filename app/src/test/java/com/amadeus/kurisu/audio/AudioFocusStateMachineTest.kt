package com.amadeus.kurisu.audio

import com.amadeus.kurisu.core.audio.AudioFocusStateMachine
import org.junit.Assert.*
import org.junit.Test

class AudioFocusStateMachineTest {

    @Test
    fun testExternalAudioFocusLossSuspendsAndRestoresOnGain() {
        val sm = AudioFocusStateMachine()
        sm.onFocusGranted()
        assertTrue(sm.current.isMicrophoneAllowed)

        // Another app (e.g. voice note / player) temporarily takes focus while Wake Word was active
        sm.onFocusLost(
            transient = true,
            activeTargetBeforeLoss = AudioFocusStateMachine.CaptureResumeTarget.WAKE_WORD
        )
        assertFalse(sm.current.isMicrophoneAllowed)
        assertTrue(sm.current.isSuspendedByExternalAudio)

        // Focus returns
        sm.onFocusGranted()
        assertTrue(sm.current.isMicrophoneAllowed)
        assertEquals(
            AudioFocusStateMachine.CaptureResumeTarget.WAKE_WORD,
            sm.consumeResumeTarget()
        )
        // Consumed once
        assertEquals(
            AudioFocusStateMachine.CaptureResumeTarget.NONE,
            sm.consumeResumeTarget()
        )
    }

    @Test
    fun testRealCallTakesPrecedenceOverFocusGainUntilCallEnds() {
        val sm = AudioFocusStateMachine()
        sm.onRealCallStarted(AudioFocusStateMachine.CaptureResumeTarget.OPEN_EARS)
        sm.onFocusLost(
            transient = true,
            activeTargetBeforeLoss = AudioFocusStateMachine.CaptureResumeTarget.OPEN_EARS
        )
        assertFalse(sm.current.isMicrophoneAllowed)

        // Even if focus gain event fires mid-call, mic must stay suspended!
        sm.onFocusGranted()
        assertFalse(sm.current.isMicrophoneAllowed)
        assertEquals(
            AudioFocusStateMachine.CaptureResumeTarget.NONE,
            sm.consumeResumeTarget()
        )

        // Once the real call actually ends, Open Ears is restored automatically
        sm.onRealCallEnded()
        assertTrue(sm.current.isMicrophoneAllowed)
        assertEquals(
            AudioFocusStateMachine.CaptureResumeTarget.OPEN_EARS,
            sm.consumeResumeTarget()
        )
    }
}

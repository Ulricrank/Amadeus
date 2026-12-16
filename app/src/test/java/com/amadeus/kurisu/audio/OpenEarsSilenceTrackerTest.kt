package com.amadeus.kurisu.audio

import com.amadeus.kurisu.core.audio.OpenEarsSilenceTracker
import org.junit.Assert.*
import org.junit.Test

class OpenEarsSilenceTrackerTest {

    @Test
    fun testTimeoutBoundsAreClampedBetween15And30Minutes() {
        val tooLow = OpenEarsSilenceTracker(timeoutMinutes = 3)
        assertEquals(15L * 60_000L, tooLow.timeoutMs)

        val valid = OpenEarsSilenceTracker(timeoutMinutes = 20)
        assertEquals(20L * 60_000L, valid.timeoutMs)

        val tooHigh = OpenEarsSilenceTracker(timeoutMinutes = 90)
        assertEquals(30L * 60_000L, tooHigh.timeoutMs)
    }

    @Test
    fun testSilenceExpirationAndSpeechReset() {
        val t0 = 1_000_000L
        val tracker = OpenEarsSilenceTracker(initialTimeMs = t0, timeoutMinutes = 15)

        // At 14m 59s -> NOT expired
        assertFalse(tracker.isExpired(t0 + (15L * 60_000L) - 1L))

        // Speech detected at t = t0 + 10 min -> resets silence clock
        val tSpeech = t0 + 10L * 60_000L
        tracker.onSpeechDetected(tSpeech)
        assertFalse(tracker.isExpired(t0 + 20L * 60_000L)) // only 10 min since speech

        // At tSpeech + 15 min -> expires cleanly
        assertTrue(tracker.isExpired(tSpeech + 15L * 60_000L))
        assertEquals(0L, tracker.remainingMillis(tSpeech + 15L * 60_000L))
    }
}

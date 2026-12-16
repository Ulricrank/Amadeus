package com.amadeus.kurisu.ui

import com.amadeus.kurisu.ui.screens.splash.ConnectionPhase
import com.amadeus.kurisu.ui.screens.splash.ConnectionStateMachine
import org.junit.Assert.*
import org.junit.Test

class ConnectionStateMachineTest {

    @Test
    fun testIntroToReadyToConnectingToConnectedLifecycle() {
        val sm = ConnectionStateMachine()
        assertEquals(ConnectionPhase.INTRO, sm.phase.value)

        // Clicking connect while still in INTRO is ignored
        assertFalse(sm.onConnectClicked())
        assertEquals(ConnectionPhase.INTRO, sm.phase.value)

        // Intro finishes -> READY
        sm.onIntroAnimationComplete()
        assertEquals(ConnectionPhase.READY, sm.phase.value)

        // Connect clicked -> CONNECTING -> CONNECTED
        assertTrue(sm.onConnectClicked())
        assertEquals(ConnectionPhase.CONNECTING, sm.phase.value)

        sm.onConnectionEstablished()
        assertEquals(ConnectionPhase.CONNECTED, sm.phase.value)
    }

    @Test
    fun testCancelAndLiveSessionCloseTransitionToDisconnectedAndAllowReconnect() {
        val sm = ConnectionStateMachine()
        sm.onIntroAnimationComplete()
        assertEquals(ConnectionPhase.READY, sm.phase.value)

        // Pressing CANCEL -> DISCONNECTED
        sm.onCancelClicked()
        assertEquals(ConnectionPhase.DISCONNECTED, sm.phase.value)

        // User can reconnect cleanly from DISCONNECTED
        assertTrue(sm.onConnectClicked())
        assertEquals(ConnectionPhase.CONNECTING, sm.phase.value)
        sm.onConnectionEstablished()
        assertEquals(ConnectionPhase.CONNECTED, sm.phase.value)

        // Closing live dialogue session returns to DISCONNECTED
        sm.onLiveSessionClosed()
        assertEquals(ConnectionPhase.DISCONNECTED, sm.phase.value)
    }
}

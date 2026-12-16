package com.amadeus.kurisu.ui.screens.splash

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Connection screen state machine:
 * Intro -> Ready -> Connecting -> Connected / Disconnected.
 */
enum class ConnectionPhase {
    INTRO,
    READY,
    CONNECTING,
    CONNECTED,
    DISCONNECTED
}

class ConnectionStateMachine(
    initialPhase: ConnectionPhase = ConnectionPhase.INTRO
) {
    private val _phase = MutableStateFlow(initialPhase)
    val phase: StateFlow<ConnectionPhase> = _phase.asStateFlow()

    fun onIntroAnimationComplete() {
        if (_phase.value == ConnectionPhase.INTRO) {
            _phase.value = ConnectionPhase.READY
        }
    }

    fun onConnectClicked(): Boolean {
        return when (_phase.value) {
            ConnectionPhase.READY,
            ConnectionPhase.DISCONNECTED -> {
                _phase.value = ConnectionPhase.CONNECTING
                true
            }
            else -> false
        }
    }

    fun onConnectionEstablished() {
        if (_phase.value == ConnectionPhase.CONNECTING) {
            _phase.value = ConnectionPhase.CONNECTED
        }
    }

    fun onCancelClicked() {
        _phase.value = ConnectionPhase.DISCONNECTED
    }

    fun onLiveSessionClosed() {
        _phase.value = ConnectionPhase.DISCONNECTED
    }

    fun resetToIntro() {
        _phase.value = ConnectionPhase.INTRO
    }
}

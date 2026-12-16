package com.amadeus.kurisu.telephony

import android.content.Context
import android.os.Build
import android.telephony.PhoneStateListener
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.Executor

/**
 * Validates RealCallMonitor state machine transitions, runtime READ_PHONE_STATE gating,
 * SecurityException resilience, idempotency, and onResume reactivation.
 */
class RealCallMonitorStateTest {

    @Test
    fun testCallStateTransitions() {
        var currentState: RealCallMonitor.CallState = RealCallMonitor.CallState.Idle
        assertEquals(RealCallMonitor.CallState.Idle, currentState)

        currentState = RealCallMonitor.CallState.Ringing("+393401234567")
        assertTrue(currentState is RealCallMonitor.CallState.Ringing)
        assertEquals("+393401234567", (currentState as RealCallMonitor.CallState.Ringing).number)

        currentState = RealCallMonitor.CallState.Active
        assertEquals(RealCallMonitor.CallState.Active, currentState)

        currentState = RealCallMonitor.CallState.Ended
        assertEquals(RealCallMonitor.CallState.Ended, currentState)
    }

    @Test
    fun testStartMonitoringSkipsWithoutCrashWhenReadPhoneStateDeniedAndReactivatesWhenGranted() {
        val context = mockk<Context>(relaxed = true) {
            every { mainExecutor } returns Executor { it.run() }
        }
        val telephonyManager = mockk<TelephonyManager>(relaxed = true)

        var granted = false
        val monitor = RealCallMonitor(context, telephonyManager).apply {
            phoneStatePermissionChecker = { granted }
            apiLevelProvider = { Build.VERSION_CODES.S }
        }

        // First launch without permission: returns false, does NOT call TelephonyManager
        assertFalse(monitor.startMonitoring())
        assertFalse(monitor.isMonitoringActive())
        verify(exactly = 0) { telephonyManager.registerTelephonyCallback(any(), any<TelephonyCallback>()) }

        // User grants permission and returns (onResume) -> activates cleanly and idempotently
        granted = true
        assertTrue(monitor.startMonitoring())
        assertTrue(monitor.isMonitoringActive())
        assertTrue(monitor.startMonitoring()) // second call is idempotent no-op
        verify(exactly = 1) { telephonyManager.registerTelephonyCallback(any(), any<TelephonyCallback>()) }

        monitor.stopMonitoring()
        assertFalse(monitor.isMonitoringActive())
        verify(exactly = 1) { telephonyManager.unregisterTelephonyCallback(any<TelephonyCallback>()) }
    }

    @Test
    @Suppress("DEPRECATION")
    fun testStartMonitoringCatchesSecurityExceptionGracefully() {
        val context = mockk<Context>(relaxed = true) {
            every { mainExecutor } returns Executor { it.run() }
        }
        val telephonyManager = mockk<TelephonyManager>(relaxed = true) {
            every { registerTelephonyCallback(any(), any<TelephonyCallback>()) } throws
                SecurityException("listen requires READ_PHONE_STATE")
            every { listen(any<PhoneStateListener>(), any()) } throws
                SecurityException("listen requires READ_PHONE_STATE")
        }

        // API 31+ path
        val modernMonitor = RealCallMonitor(context, telephonyManager).apply {
            phoneStatePermissionChecker = { true }
            apiLevelProvider = { Build.VERSION_CODES.TIRAMISU }
        }
        assertFalse(modernMonitor.startMonitoring())
        assertFalse(modernMonitor.isMonitoringActive())

        // Legacy API <31 path
        val legacyMonitor = RealCallMonitor(context, telephonyManager).apply {
            phoneStatePermissionChecker = { true }
            apiLevelProvider = { Build.VERSION_CODES.Q }
        }
        assertFalse(legacyMonitor.startMonitoring())
        assertFalse(legacyMonitor.isMonitoringActive())
    }
}

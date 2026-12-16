package com.amadeus.kurisu.telephony

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.PhoneStateListener
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.CopyOnWriteArrayList
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RealCallMonitor @Inject constructor(
    @ApplicationContext private val context: Context,
    private val telephonyManager: TelephonyManager
) {
    companion object {
        private const val TAG = "RealCallMonitor"
    }

    internal var phoneStatePermissionChecker: (Context) -> Boolean = { ctx ->
        ContextCompat.checkSelfPermission(
            ctx,
            Manifest.permission.READ_PHONE_STATE
        ) == PackageManager.PERMISSION_GRANTED
    }

    internal var apiLevelProvider: () -> Int = { Build.VERSION.SDK_INT }

    @Volatile
    private var isMonitoring: Boolean = false

    fun isMonitoringActive(): Boolean = isMonitoring

    // ── Sealed state ──────────────────────────────────────────────────────────
    sealed class CallState {
        object Idle : CallState()
        data class Ringing(val number: String) : CallState()
        object Active : CallState()
        object Ended : CallState()
    }

    private val _callState = MutableStateFlow<CallState>(CallState.Idle)
    val callState: StateFlow<CallState> = _callState

    // ── Listener interface ────────────────────────────────────────────────────
    interface CallStateListener {
        fun onRinging(number: String)
        fun onActive()
        fun onIdle()
    }

    private val listeners = CopyOnWriteArrayList<CallStateListener>()

    fun addListener(listener: CallStateListener) {
        listeners.addIfAbsent(listener)
    }

    fun removeListener(listener: CallStateListener) {
        listeners.remove(listener)
    }

    // ── Internal state dispatcher ─────────────────────────────────────────────
    private fun dispatchState(state: CallState) {
        _callState.value = state
        when (state) {
            is CallState.Ringing -> listeners.forEach { it.onRinging(state.number) }
            is CallState.Active  -> listeners.forEach { it.onActive() }
            is CallState.Idle,
            is CallState.Ended   -> listeners.forEach { it.onIdle() }
        }
    }

    // ── API 31+ implementation ────────────────────────────────────────────────
    @RequiresApi(Build.VERSION_CODES.S)
    private inner class ModernTelephonyCallback : TelephonyCallback(),
        TelephonyCallback.CallStateListener {

        override fun onCallStateChanged(state: Int) {
            // On API 31+, the number is not passed to TelephonyCallback for privacy reasons.
            // READ_CALL_LOG or READ_PHONE_STATE at runtime gives access via other APIs.
            val newState: CallState = when (state) {
                TelephonyManager.CALL_STATE_RINGING -> CallState.Ringing("")
                TelephonyManager.CALL_STATE_OFFHOOK -> CallState.Active
                TelephonyManager.CALL_STATE_IDLE    -> CallState.Idle
                else                                -> CallState.Idle
            }
            dispatchState(newState)
        }
    }

    private var modernCallback: ModernTelephonyCallback? = null

    // ── API <31 implementation ────────────────────────────────────────────────
    @Suppress("DEPRECATION")
    private val legacyListener = object : PhoneStateListener() {
        override fun onCallStateChanged(state: Int, phoneNumber: String?) {
            val newState: CallState = when (state) {
                TelephonyManager.CALL_STATE_RINGING ->
                    CallState.Ringing(phoneNumber.orEmpty())
                TelephonyManager.CALL_STATE_OFFHOOK -> CallState.Active
                TelephonyManager.CALL_STATE_IDLE    -> CallState.Idle
                else                                -> CallState.Idle
            }
            dispatchState(newState)
        }
    }

    // ── Lifecycle ─────────────────────────────────────────────────────────────
    @Synchronized
    @Suppress("DEPRECATION")
    fun startMonitoring(): Boolean {
        if (isMonitoring) return true
        if (!phoneStatePermissionChecker(context)) {
            Log.w(TAG, "READ_PHONE_STATE permission missing; deferring call monitoring until granted")
            return false
        }

        return try {
            if (apiLevelProvider() >= Build.VERSION_CODES.S) {
                val cb = ModernTelephonyCallback()
                telephonyManager.registerTelephonyCallback(
                    context.mainExecutor,
                    cb
                )
                modernCallback = cb
            } else {
                telephonyManager.listen(
                    legacyListener,
                    PhoneStateListener.LISTEN_CALL_STATE
                )
            }
            isMonitoring = true
            true
        } catch (se: SecurityException) {
            Log.w(TAG, "SecurityException starting call monitoring: ${se.message}")
            modernCallback = null
            isMonitoring = false
            false
        } catch (e: Exception) {
            Log.e(TAG, "Unexpected error starting call monitoring: ${e.message}", e)
            modernCallback = null
            isMonitoring = false
            false
        }
    }

    @Synchronized
    @Suppress("DEPRECATION")
    fun stopMonitoring() {
        if (!isMonitoring && modernCallback == null) return
        try {
            if (apiLevelProvider() >= Build.VERSION_CODES.S) {
                modernCallback?.let { telephonyManager.unregisterTelephonyCallback(it) }
            } else {
                telephonyManager.listen(legacyListener, PhoneStateListener.LISTEN_NONE)
            }
        } catch (se: SecurityException) {
            Log.w(TAG, "SecurityException stopping call monitoring: ${se.message}")
        } catch (e: Exception) {
            Log.w(TAG, "Error stopping call monitoring: ${e.message}")
        } finally {
            modernCallback = null
            isMonitoring = false
        }
    }
}

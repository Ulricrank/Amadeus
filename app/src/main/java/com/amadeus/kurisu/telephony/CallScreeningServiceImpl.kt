package com.amadeus.kurisu.telephony

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.telecom.Call
import android.telecom.CallScreeningService
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.amadeus.kurisu.R
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 100% Offline CallScreeningService.
 * Intercepts incoming calls and queries the local encrypted SpamBlacklist.
 * If blacklisted:
 *  - Automatically rejects/hangs up the call before it rings
 *  - Logs the event and increments the block counter
 *  - Dispatches an announcement notification from Kurisu
 * If unknown:
 *  - Allows the phone to ring normally so user can evaluate
 */
class CallScreeningServiceImpl : CallScreeningService() {

    companion object {
        private const val TAG = "CallScreeningService"
        private const val CHANNEL_ID = "amadeus_spam_screening"
        private const val NOTIFICATION_ID = 2001
    }

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface CallScreeningEntryPoint {
        fun spamBlacklistRepository(): SpamBlacklistRepository
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val spamRepo: SpamBlacklistRepository by lazy {
        EntryPointAccessors.fromApplication(
            applicationContext,
            CallScreeningEntryPoint::class.java
        ).spamBlacklistRepository()
    }

    override fun onScreenCall(callDetails: Call.Details) {
        val number: String = callDetails.handle?.schemeSpecificPart.orEmpty()
        Log.i(TAG, "Screening incoming call from: $number")

        serviceScope.launch {
            val isBlocked = number.isNotEmpty() && spamRepo.isBlacklisted(number)

            if (isBlocked) {
                Log.w(TAG, "Spam detected! Rejecting call from $number")
                respondToCall(
                    callDetails,
                    CallResponse.Builder()
                        .setDisallowCall(true)
                        .setRejectCall(true)
                        .setSkipCallLog(false)
                        .setSkipNotification(false)
                        .build()
                )
                logBlockedCall(number)
                sendBlockedNotification(number)
            } else {
                Log.i(TAG, "Number not in spam blacklist. Allowing call to ring.")
                respondToCall(
                    callDetails,
                    CallResponse.Builder()
                        .setDisallowCall(false)
                        .build()
                )
                logAllowedCall(number)
            }
        }
    }

    private suspend fun logBlockedCall(number: String) {
        try {
            spamRepo.logCallBlocked(number)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to log blocked call for $number", e)
        }
    }

    private suspend fun logAllowedCall(number: String) {
        try {
            spamRepo.logCallAllowed(number)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to log allowed call for $number", e)
        }
    }

    private fun sendBlockedNotification(number: String) {
        val notificationManager =
            getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val channel = NotificationChannel(
            CHANNEL_ID,
            "Chiamate Bloccate da Kurisu",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Notifiche per chiamate intercettate e bloccate dal filtro anti-spam"
        }
        notificationManager.createNotificationChannel(channel)

        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_mic_tile)
            .setContentTitle("Kurisu: Chiamata spam bloccata!")
            .setContentText("Ho riagganciato in faccia al numero spam $number prima che squillasse.")
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText("Numero $number presente nella blacklist locale. Chiamata rifiutata automaticamente con successo.")
            )
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            Log.d(TAG, "POST_NOTIFICATIONS not granted; skipping spam-blocked notification")
            return
        }

        try {
            notificationManager.notify(NOTIFICATION_ID, notification)
        } catch (se: SecurityException) {
            Log.w(TAG, "SecurityException posting spam-blocked notification: ${se.message}")
        }
    }
}

package com.amadeus.kurisu.receiver

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import com.amadeus.kurisu.R
import com.amadeus.kurisu.core.notes.MyNotesRepository
import com.amadeus.kurisu.core.tools.AmadeusCallScheduler
import com.amadeus.kurisu.telephony.RealCallMonitor
import com.amadeus.kurisu.ui.screens.call.IncomingAmadeusCallActivity
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Triggered by [AmadeusCallScheduler] when an "Amadeus Calling" reminder fires.
 * - Checks [RealCallMonitor] first: if the user is already in a real phone call (Ringing/Active),
 *   NEVER interrupts and automatically postpones Kurisu's simulated call by 3 minutes.
 * - Otherwise surfaces [IncomingAmadeusCallActivity] via high-priority `FullScreenIntent` notification.
 */
@AndroidEntryPoint
class AmadeusCallAlarmReceiver : BroadcastReceiver() {

    @Inject
    lateinit var realCallMonitor: RealCallMonitor

    @Inject
    lateinit var callScheduler: AmadeusCallScheduler

    @Inject
    lateinit var myNotesRepository: MyNotesRepository

    internal var nowProvider: () -> Long = { System.currentTimeMillis() }

    internal var notificationPoster: (Context, Int, Long, String, String, Long) -> Unit =
        { ctx, notifId, eventIdForNotification, title, notes, eventEpochMillis ->
            postIncomingCallNotification(
                ctx,
                notifId,
                eventIdForNotification = eventIdForNotification,
                title = title,
                notes = notes,
                eventEpochMillis = eventEpochMillis
            )
        }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != AmadeusCallScheduler.ACTION_AMADEUS_CALL_ALARM) return
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                handleAlarmReceive(context, intent)
            } catch (failure: Exception) {
                Log.e(TAG, "Promemoria non disponibile", failure)
            } finally {
                pending.finish()
            }
        }
    }

    internal suspend fun handleAlarmReceive(context: Context, intent: Intent) {
        if (intent.action != AmadeusCallScheduler.ACTION_AMADEUS_CALL_ALARM) return

        val eventId = intent.getLongExtra(AmadeusCallScheduler.EXTRA_EVENT_ID, -1L)
        val current = if (eventId > 0) {
            val event = myNotesRepository.getEventById(eventId) ?: return
            val scheduled = event.scheduledCallEpochMillis ?: return
            if (event.isCompleted || event.callNotified || !event.callReminderEnabled ||
                scheduled > nowProvider() || event.eventEpochMillis !=
                    intent.getLongExtra(AmadeusCallScheduler.EXTRA_EVENT_EPOCH_MILLIS, -1L)) return
            event
        } else {
            if (eventId != AmadeusCallScheduler.TEST_SIMULATED_EVENT_ID) return
            null
        }
        val title = current?.title ?: intent.getStringExtra(AmadeusCallScheduler.EXTRA_EVENT_TITLE)
            ?.takeIf { it.isNotBlank() }
            ?: "Impegno Amadeus"
        val notes = current?.notes ?: intent.getStringExtra(AmadeusCallScheduler.EXTRA_EVENT_NOTES).orEmpty()
        val eventEpochMillis = intent.getLongExtra(
            AmadeusCallScheduler.EXTRA_EVENT_EPOCH_MILLIS,
            nowProvider()
        )

        if (eventEpochMillis <= nowProvider()) return
        val currentRealState = realCallMonitor.callState.value
        val isRealCallBusy = currentRealState is RealCallMonitor.CallState.Ringing ||
            currentRealState is RealCallMonitor.CallState.Active

        if (isRealCallBusy) {
            runCatching {
                Log.i(TAG, "Telefono occupato, verifica rinvio promemoria.")
            }
            val nextMillis = callScheduler.rescheduleInThreeMinutes(
                eventId = eventId,
                title = title,
                notes = notes,
                eventEpochMillis = eventEpochMillis,
                nowMillis = nowProvider()
            )
            if (current != null) {
                myNotesRepository.updateScheduledCall(eventId, nextMillis)
            }
            return
        }

        val notifId = if (eventId > 0L) (eventId and 0x7FFF_FFFFL).toInt() else 99099
        notificationPoster(
            context,
            notifId,
            eventId,
            title,
            notes,
            eventEpochMillis
        )

        runCatching {
            val activityIntent = IncomingAmadeusCallActivity.createIntent(
                context = context,
                eventId = eventId,
                title = title,
                notes = notes,
                eventEpochMillis = eventEpochMillis,
                notificationId = notifId
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(activityIntent)
        }
    }

    private fun postIncomingCallNotification(
        context: Context,
        notifId: Int,
        eventIdForNotification: Long,
        title: String,
        notes: String,
        eventEpochMillis: Long
    ) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Amadeus Calling (Chiamate Promemoria)",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Schermata chiamata in arrivo simulata da Kurisu"
                setSound(null, null)
                enableVibration(true)
            }
            nm.createNotificationChannel(channel)
        }

        val fullScreenIntent = IncomingAmadeusCallActivity.createIntent(
            context = context,
            eventId = eventIdForNotification,
            title = title,
            notes = notes,
            eventEpochMillis = eventEpochMillis,
            notificationId = notifId
        )
        val fullScreenPi = PendingIntent.getActivity(
            context,
            notifId,
            fullScreenIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("AMADEUS SYSTEM — INCOMING CALL")
            .setContentText("Makise Kurisu: $title")
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setOngoing(true)
            .setAutoCancel(true)
            .setContentIntent(fullScreenPi)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setTimeoutAfter((eventEpochMillis - nowProvider()).coerceIn(1000L, 120_000L))
            .setFullScreenIntent(fullScreenPi, true)
            .build()

        runCatching { nm.notify(notifId, notification) }
    }

    companion object {
        private const val TAG = "AmadeusCallAlarmRecv"
        const val CHANNEL_ID = "amadeus_incoming_call_channel"
    }
}

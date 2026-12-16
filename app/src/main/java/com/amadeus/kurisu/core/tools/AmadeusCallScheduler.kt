package com.amadeus.kurisu.core.tools

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import com.amadeus.kurisu.core.audio.AudioSettingsRepository
import com.amadeus.kurisu.data.database.entities.AmadeusEventEntity
import com.amadeus.kurisu.receiver.AmadeusCallAlarmReceiver
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.random.Random

/**
 * Computes randomized "Amadeus Calling" reminder windows and schedules them via [AlarmManager].
 * Also handles safe SAF ringtone import into `filesDir/ringtones/` and 5-second test simulation.
 */
@Singleton
class AmadeusCallScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val audioSettingsRepository: AudioSettingsRepository
) {
    internal var alarmSetter: (exact: Boolean, triggerAtMillis: Long, pendingIntent: PendingIntent) -> Unit =
        { exact, triggerAtMillis, pendingIntent ->
            val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
            if (am != null) {
                if (exact) {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
                } else {
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
                }
            }
        }

    internal var exactAlarmCapabilityChecker: () -> Boolean = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
            am?.canScheduleExactAlarms() == true
        } else {
            true
        }
    }

    internal var pendingIntentFactory: (Long, String, String, Long) -> PendingIntent =
        { eventId, title, notes, eventEpochMillis ->
            buildAlarmPendingIntent(eventId, title, notes, eventEpochMillis)
        }

    fun canScheduleExactAlarms(): Boolean = exactAlarmCapabilityChecker()

    fun scheduleEventCall(
        event: AmadeusEventEntity,
        triggerAtMillisOverride: Long? = null
    ): Long? {
        if (!event.callReminderEnabled && triggerAtMillisOverride == null) return null
        val triggerAt = triggerAtMillisOverride
            ?: event.scheduledCallEpochMillis
            ?: computeScheduledCallMillis(event)

        val pi = pendingIntentFactory(
            event.id,
            event.title,
            event.notes,
            event.eventEpochMillis
        )
        val exact = canScheduleExactAlarms()
        runCatching {
            alarmSetter(exact, triggerAt, pi)
        }
        return triggerAt
    }

    fun cancelEventCall(eventId: Long) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pi = pendingIntentFactory(eventId, "", "", 0L)
        runCatching { am.cancel(pi) }
    }

    fun rescheduleInThreeMinutes(
        eventId: Long,
        title: String,
        notes: String,
        eventEpochMillis: Long,
        nowMillis: Long = System.currentTimeMillis()
    ): Long {
        val nextMillis = nowMillis + REAL_CALL_DEFER_MS
        val pi = pendingIntentFactory(
            eventId,
            title,
            notes,
            eventEpochMillis
        )
        runCatching {
            alarmSetter(canScheduleExactAlarms(), nextMillis, pi)
        }
        return nextMillis
    }

    fun scheduleTestCallInFiveSeconds(nowMillis: Long = System.currentTimeMillis()): Long {
        val triggerAt = nowMillis + 5_000L
        val pi = pendingIntentFactory(
            TEST_SIMULATED_EVENT_ID,
            "Simulazione Amadeus Calling",
            "Verifica suoneria, blocco schermo e sintesi vocale di Kurisu.",
            triggerAt + 15 * 60_000L
        )
        runCatching {
            alarmSetter(canScheduleExactAlarms(), triggerAt, pi)
        }
        return triggerAt
    }

    suspend fun importCustomRingtone(uri: Uri): Result<Pair<String, String>> = runCatching {
        val resolver = context.contentResolver
        val displayName = resolveDisplayName(uri) ?: "suoneria_amadeus"
        val ext = displayName.substringAfterLast('.', "mp3")
            .lowercase()
            .takeIf { it in setOf("mp3", "wav", "ogg", "m4a") }
            ?: "mp3"

        val ringtoneDir = File(context.filesDir, "ringtones").apply { mkdirs() }
        // Keep only the latest custom ringtone to avoid storage bloat
        ringtoneDir.listFiles()?.forEach { old -> if (old.isFile) old.delete() }

        val destFile = File(ringtoneDir, "kurisu_ringtone_${System.currentTimeMillis()}.$ext")
        val stream = resolver.openInputStream(uri)
            ?: throw IllegalStateException("Impossibile aprire il file audio selezionato.")
        stream.use { input ->
            FileOutputStream(destFile).use { out ->
                input.copyTo(out)
            }
        }
        if (destFile.length() == 0L) {
            destFile.delete()
            throw IllegalStateException("File audio vuoto.")
        }

        audioSettingsRepository.setCustomRingtone(destFile.absolutePath, displayName)
        destFile.absolutePath to displayName
    }

    private fun resolveDisplayName(uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && cursor.moveToFirst()) cursor.getString(idx) else null
            }
        }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')
    }

    private fun buildAlarmPendingIntent(
        eventId: Long,
        title: String,
        notes: String,
        eventEpochMillis: Long
    ): PendingIntent {
        val requestCode = ((eventId and 0x7FFF_FFFFL).toInt()).let { if (it == 0) 99001 else it }
        val intent = Intent(context, AmadeusCallAlarmReceiver::class.java).apply {
            action = ACTION_AMADEUS_CALL_ALARM
            putExtra(EXTRA_EVENT_ID, eventId)
            putExtra(EXTRA_EVENT_TITLE, title)
            putExtra(EXTRA_EVENT_NOTES, notes)
            putExtra(EXTRA_EVENT_EPOCH_MILLIS, eventEpochMillis)
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    companion object {
        const val ACTION_AMADEUS_CALL_ALARM = "com.amadeus.kurisu.ACTION_AMADEUS_CALL_ALARM"
        const val EXTRA_EVENT_ID = "extra_event_id"
        const val EXTRA_EVENT_TITLE = "extra_event_title"
        const val EXTRA_EVENT_NOTES = "extra_event_notes"
        const val EXTRA_EVENT_EPOCH_MILLIS = "extra_event_epoch_millis"
        const val TEST_SIMULATED_EVENT_ID = -999L
        const val DEFAULT_LEAD_MINUTES = 15
        const val REAL_CALL_DEFER_MS = 3 * 60_000L

        /**
         * Calculates exact randomized trigger epoch for "Amadeus Calling":
         * - When `callWindowStartEpochMillis` is provided (e.g. "finisco alle 18:00, app alle 19:30"),
         *   picks a random offset between `callRandomMinMinutes` and `callRandomMaxMinutes` (default 1..10 min).
         * - Otherwise uses [DEFAULT_LEAD_MINUTES] before `eventEpochMillis`.
         */
        fun computeScheduledCallMillis(
            event: AmadeusEventEntity,
            random: Random = Random.Default,
            nowMillis: Long = System.currentTimeMillis()
        ): Long {
            val windowStart = event.callWindowStartEpochMillis
            if (windowStart != null && windowStart > 0L) {
                val minM = event.callRandomMinMinutes.coerceIn(0, 120)
                val maxM = event.callRandomMaxMinutes.coerceIn(minM, 180)
                val delayMinutes = if (maxM <= minM) minM else random.nextInt(minM, maxM + 1)
                return windowStart + delayMinutes * 60_000L
            }
            val leadTarget = event.eventEpochMillis - DEFAULT_LEAD_MINUTES * 60_000L
            return maxOf(nowMillis + 10_000L, leadTarget)
        }
    }
}

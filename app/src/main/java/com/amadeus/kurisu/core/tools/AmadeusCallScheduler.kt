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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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
            checkNotNull(am) { "AlarmManager non disponibile" }
            if (exact) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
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

    internal var nowProvider: () -> Long = { System.currentTimeMillis() }

    private fun register(id: Long, title: String, notes: String, eventAt: Long, at: Long): Long? {
        return try {
            val pi = pendingIntentFactory(id, title, notes, eventAt)
            val exact = canScheduleExactAlarms()
            try {
                alarmSetter(exact, at, pi)
            } catch (denied: SecurityException) {
                if (!exact) throw denied
                alarmSetter(false, at, pi)
            }
            at
        } catch (failure: Exception) {
            runCatching { android.util.Log.e("AmadeusAlarm", "Cannot register alarm $id", failure) }
            null
        }
    }

    fun scheduleEventCall(
        event: AmadeusEventEntity,
        triggerAtMillisOverride: Long? = null
    ): Long? {
        if (!event.callReminderEnabled || event.isCompleted || event.callNotified) return null
        val now = nowProvider()
        val at = triggerAtMillisOverride ?: event.scheduledCallEpochMillis
            ?: computeScheduledCallMillis(event, nowMillis = now) ?: return null
        if (at <= now || at >= event.eventEpochMillis) return null
        return register(event.id, event.title, event.notes, event.eventEpochMillis, at)
    }

    fun cancelEventCall(eventId: Long): Boolean = try {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        am.cancel(pendingIntentFactory(eventId, "", "", 0L))
        true
    } catch (failure: Exception) {
        runCatching { android.util.Log.e("AmadeusAlarm", "Cannot cancel alarm $eventId", failure) }
        false
    }

    fun rescheduleInThreeMinutes(
        eventId: Long,
        title: String,
        notes: String,
        eventEpochMillis: Long,
        nowMillis: Long = nowProvider()
    ): Long? {
        val next = nowMillis + REAL_CALL_DEFER_MS
        if (next >= eventEpochMillis) return null
        return register(eventId, title, notes, eventEpochMillis, next)
    }

    fun scheduleTestCallInFiveSeconds(nowMillis: Long = nowProvider()): Long? {
        val at = nowMillis + 5_000L
        return register(TEST_SIMULATED_EVENT_ID, "Simulazione Amadeus Calling",
            "Verifica suoneria, blocco schermo e sintesi vocale di Kurisu.", at + 900_000L, at)
    }

    private val ringtoneLock = Mutex()

    suspend fun importCustomRingtone(uri: Uri): Result<Pair<String, String>> = withContext(Dispatchers.IO) {
        ringtoneLock.withLock {
            try {
                val name = resolveDisplayName(uri) ?: "suoneria_amadeus"
                val ext = name.substringAfterLast('.', "mp3").lowercase()
                    .takeIf { it in setOf("mp3", "wav", "ogg", "m4a") } ?: "mp3"
                val dir = File(context.filesDir, "ringtones").apply { mkdirs() }
                val file = replaceRingtone(dir, ext, {
                    checkNotNull(context.contentResolver.openInputStream(uri)) {
                        "Impossibile aprire il file audio selezionato."
                    }
                }) { audioSettingsRepository.setCustomRingtone(it.absolutePath, name) }
                Result.success(file.absolutePath to name)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Result.failure<Pair<String, String>>(failure)
            }
        }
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
        ): Long? {
            val end = event.eventEpochMillis
            if (end <= nowMillis) return null
            val start = event.callWindowStartEpochMillis
            if (start != null) {
                if (start >= end || start < 0L) return null
                val min = event.callRandomMinMinutes.coerceIn(0, 120)
                val max = event.callRandomMaxMinutes.coerceIn(min, 180)
                val slots = (min..max).map { start + it * 60_000L }
                    .filter { it > nowMillis && it < end }
                return slots.randomOrNull(random)
            }
            return maxOf(nowMillis + 10_000L, end - DEFAULT_LEAD_MINUTES * 60_000L)
                .takeIf { it < end }
        }

        internal suspend fun replaceRingtone(
            dir: File, ext: String, open: () -> java.io.InputStream, persist: suspend (File) -> Unit
        ): File {
            val previous = dir.listFiles()?.filter { it.isFile && it.name.startsWith("kurisu_ringtone_") }
            val candidate = File.createTempFile("kurisu_ringtone_", ".$ext", dir)
            try {
                open().use { input -> FileOutputStream(candidate).use { input.copyTo(it) } }
                check(candidate.length() > 0) { "File audio vuoto." }
                persist(candidate)
            } catch (failure: Throwable) {
                candidate.delete()
                throw failure
            }
            previous?.forEach { old -> runCatching { old.delete() } }
            return candidate
        }
    }
}

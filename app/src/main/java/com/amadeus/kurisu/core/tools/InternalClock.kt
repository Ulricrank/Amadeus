package com.amadeus.kurisu.core.tools

import android.app.*
import android.content.*
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.os.SystemClock
import com.amadeus.kurisu.ui.MainActivity
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.UUID

/** Persist only type, ID and deadline in private storage. No message or label on disk. */
class InternalClock(private val context: Context) {
    data class Entry(val id: String, val timer: Boolean, val at: Long) {
        val title get() = if (timer) "Timer" else "Sveglia"
        fun display() = title + " · " + Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("dd/MM HH:mm:ss"))
    }
    private val store get() = context.getSharedPreferences("kurisu_clock_v1", Context.MODE_PRIVATE)
    private val alarms get() = context.getSystemService(AlarmManager::class.java)
    private val notifications get() = context.getSystemService(NotificationManager::class.java)

    fun list(): List<Entry> = store.all.mapNotNull { (id, value) ->
        (value as? Long)?.let { Entry(id, id.startsWith("t-"), it) }
    }.sortedBy { it.at }

    private fun pending(entry: Entry, label: String = ""): PendingIntent {
        val intent = Intent(context, ClockReceiver::class.java).apply {
            action = entry.id
            putExtra("label", label.take(100))
        }
        return PendingIntent.getBroadcast(context, 0, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun channel(): NotificationChannel {
        val sound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
        val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build()
        val manager = checkNotNull(notifications)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Sveglie e timer",
            NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(sound, attributes)
            enableVibration(true)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        })
        return checkNotNull(manager.getNotificationChannel(CHANNEL))
    }

    private fun arm(entry: Entry, label: String) {
        val manager = checkNotNull(alarms)
        val pi = pending(entry, label)
        if (entry.timer) {
            val remaining = (entry.at - System.currentTimeMillis()).coerceAtLeast(1)
            manager.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + remaining, pi)
        } else {
            manager.setAlarmClock(AlarmManager.AlarmClockInfo(entry.at, openApp()), pi)
        }
    }

    fun schedule(timer: Boolean, at: Long, label: String): String? = synchronized(lock) {
        try {
            if (at <= System.currentTimeMillis()) return "Orario già trascorso."
            if (Build.VERSION.SDK_INT >= 31 && alarms?.canScheduleExactAlarms() != true)
                return "Abilita Sveglie e promemoria per Amadeus."
            if (notifications?.areNotificationsEnabled() != true ||
                channel().let { it.importance < NotificationManager.IMPORTANCE_DEFAULT || it.sound == null })
                return "Abilita le notifiche sonore per Sveglie e timer."
            val entry = Entry((if (timer) "t-" else "a-") + UUID.randomUUID(), timer, at)
            if (!store.edit().putLong(entry.id, at).commit()) return "Salvataggio non riuscito."
            try {
                arm(entry, label)
                null
            } catch (e: Exception) {
                store.edit().remove(entry.id).commit()
                throw e
            }
        } catch (_: Exception) {
            "Impossibile programmare l’avviso. Controlla i permessi."
        }
    }

    fun cancel(entry: Entry): Boolean = synchronized(lock) {
        runCatching {
            checkNotNull(alarms).cancel(pending(entry))
            notifications?.cancel(entry.id, 1)
            store.edit().remove(entry.id).commit()
        }.getOrDefault(false)
    }

    fun reboot() = synchronized(lock) {
        for (entry in list()) {
            if (entry.at <= System.currentTimeMillis()) cancel(entry)
            else if (runCatching { arm(entry, "") }.isFailure) cancel(entry)
        }
    }

    private fun openApp() = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    fun fire(id: String, label: String) {
        synchronized(lock) {
            val entry = list().firstOrNull { it.id == id } ?: return
            channel()
            val n = Notification.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setCategory(Notification.CATEGORY_ALARM)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setContentTitle(entry.title + " Amadeus")
                .setContentText(label.ifBlank { entry.display() })
                .setAutoCancel(true).setContentIntent(openApp()).setTimeoutAfter(120_000L).build()
            n.flags = n.flags or Notification.FLAG_INSISTENT
            checkNotNull(notifications).notify(id, 1, n)
            store.edit().remove(id).apply()
        }
    }

    companion object {
        private const val CHANNEL = "kurisu_clock_v1"
        private val lock = Any()
        fun nextAlarm(hour: Int, minute: Int, now: ZonedDateTime = ZonedDateTime.now()): Long {
            val time = LocalTime.of(hour, minute)
            val today = now.toLocalDate().atTime(time).atZone(now.zone)
            val next = if (today.isAfter(now)) today else now.toLocalDate().plusDays(1).atTime(time).atZone(now.zone)
            return next.toInstant().toEpochMilli()
        }
    }
}

class ClockReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.action ?: return
        runCatching { InternalClock(context).fire(id, intent.getStringExtra("label").orEmpty()) }
            .onFailure { android.util.Log.e("KurisuClock", "Avviso non disponibile", it) }
    }
}

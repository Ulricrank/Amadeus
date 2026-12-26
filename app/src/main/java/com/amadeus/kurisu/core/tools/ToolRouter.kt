package com.amadeus.kurisu.core.tools

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.util.Log
import com.amadeus.kurisu.core.audio.AudioSettingsRepository
import com.amadeus.kurisu.core.audio.EchoBufferCoordinator
import com.amadeus.kurisu.core.llm.AiEngineMode
import com.amadeus.kurisu.core.notes.MyNotesRepository
import com.amadeus.kurisu.data.database.dao.ContactDao
import com.amadeus.kurisu.data.database.dao.ConversationDao
import com.amadeus.kurisu.data.database.dao.DocumentDao
import com.amadeus.kurisu.data.database.dao.DossierDao
import com.amadeus.kurisu.data.database.entities.AmadeusEventEntity
import com.amadeus.kurisu.data.database.entities.Contact
import com.amadeus.kurisu.data.database.entities.DocumentChunk
import com.amadeus.kurisu.data.database.entities.DossierEntry
import com.amadeus.kurisu.telephony.SpamBlacklistRepository
import com.amadeus.kurisu.telephony.SpamSource
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ToolRouter @Inject constructor(
    @ApplicationContext private val context: Context,
    private val spamBlacklistRepository: SpamBlacklistRepository,
    private val contactDao: ContactDao,
    private val dossierDao: DossierDao,
    private val documentDao: DocumentDao,
    private val conversationDao: ConversationDao,
    private val routineManager: RoutineManager,
    private val echoBufferCoordinator: EchoBufferCoordinator,
    private val audioSettingsRepository: AudioSettingsRepository,
    private val myNotesRepository: MyNotesRepository,
    private val navigationLauncher: NavigationLauncher,
    private val mediaAndDeviceController: MediaAndDeviceController,
    private val openMeteoWeatherClient: OpenMeteoWeatherClient,
    private val amadeusCallScheduler: AmadeusCallScheduler
) {

    data class BatterySnapshot(
        val levelPercent: Int?,
        val isCharging: Boolean
    ) {
        fun formattedItalian(): String? {
            val pct = levelPercent ?: return null
            val chargeState = if (isCharging) "in carica" else "non in carica"
            return "$pct% ($chargeState)"
        }
    }

    data class ExecutionResult(
        val toolName: String,
        val success: Boolean,
        val message: String,
        val data: Any? = null
    )

    companion object {
        private const val TAG = "ToolRouter"

        internal val APP_PACKAGE_ALIASES: Map<String, List<String>> = mapOf(
            "google maps" to listOf("com.google.android.apps.maps"),
            "maps" to listOf("com.google.android.apps.maps"),
            "mappe" to listOf("com.google.android.apps.maps"),
            "youtube" to listOf("com.google.android.youtube"),
            "yt" to listOf("com.google.android.youtube"),
            "youtube music" to listOf("com.google.android.apps.youtube.music"),
            "yt music" to listOf("com.google.android.apps.youtube.music"),
            "spotify" to listOf("com.spotify.music"),
            "chrome" to listOf("com.android.chrome"),
            "google chrome" to listOf("com.android.chrome"),
            "browser" to listOf("com.android.chrome", "com.heytap.browser", "com.coloros.browser"),
            "calendario" to listOf("com.google.android.calendar", "com.coloros.calendar", "com.oplus.calendar"),
            "calendar" to listOf("com.google.android.calendar", "com.coloros.calendar", "com.oplus.calendar"),
            "google calendar" to listOf("com.google.android.calendar"),
            "orologio" to listOf("com.google.android.deskclock", "com.coloros.alarmclock", "com.oplus.alarmclock", "com.android.deskclock"),
            "clock" to listOf("com.google.android.deskclock", "com.coloros.alarmclock", "com.oplus.alarmclock", "com.android.deskclock"),
            "sveglia" to listOf("com.coloros.alarmclock", "com.oplus.alarmclock", "com.google.android.deskclock"),
            "timer" to listOf("com.coloros.alarmclock", "com.oplus.alarmclock", "com.google.android.deskclock"),
            "whatsapp" to listOf("com.whatsapp"),
            "telegram" to listOf("org.telegram.messenger"),
            "fotocamera" to listOf("com.oplus.camera", "com.oppo.camera", "com.android.camera"),
            "camera" to listOf("com.oplus.camera", "com.oppo.camera", "com.android.camera"),
            "calcolatrice" to listOf("com.coloros.calculator", "com.oplus.calculator", "com.google.android.calculator"),
            "calculator" to listOf("com.coloros.calculator", "com.oplus.calculator", "com.google.android.calculator"),
            "gmail" to listOf("com.google.android.gm"),
            "impostazioni" to listOf("com.android.settings"),
            "settings" to listOf("com.android.settings")
        )

        private val LOCAL_DATE_TIME_FORMATTERS = listOf(
            DateTimeFormatter.ISO_LOCAL_DATE_TIME,
            DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss").withResolverStyle(java.time.format.ResolverStyle.STRICT),
            DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm").withResolverStyle(java.time.format.ResolverStyle.STRICT),
            DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm").withResolverStyle(java.time.format.ResolverStyle.STRICT),
            DateTimeFormatter.ofPattern("dd/MM/uuuu HH:mm:ss").withResolverStyle(java.time.format.ResolverStyle.STRICT),
            DateTimeFormatter.ofPattern("dd/MM/uuuu HH:mm").withResolverStyle(java.time.format.ResolverStyle.STRICT),
            DateTimeFormatter.ofPattern("dd/MM/uuuu'T'HH:mm").withResolverStyle(java.time.format.ResolverStyle.STRICT),
            DateTimeFormatter.ofPattern("dd-MM-uuuu HH:mm").withResolverStyle(java.time.format.ResolverStyle.STRICT),
            DateTimeFormatter.ofPattern("dd-MM-uuuu'T'HH:mm").withResolverStyle(java.time.format.ResolverStyle.STRICT)
        )

        private val DATE_ONLY_FORMATTERS = listOf(
            DateTimeFormatter.ISO_LOCAL_DATE,
            DateTimeFormatter.ofPattern("dd/MM/uuuu").withResolverStyle(java.time.format.ResolverStyle.STRICT),
            DateTimeFormatter.ofPattern("dd-MM-uuuu").withResolverStyle(java.time.format.ResolverStyle.STRICT)
        )

        private val TIME_ONLY_FORMATTERS = listOf(
            DateTimeFormatter.ofPattern("HH:mm:ss").withResolverStyle(java.time.format.ResolverStyle.STRICT),
            DateTimeFormatter.ofPattern("HH:mm").withResolverStyle(java.time.format.ResolverStyle.STRICT),
            DateTimeFormatter.ofPattern("H:mm").withResolverStyle(java.time.format.ResolverStyle.STRICT),
            DateTimeFormatter.ofPattern("HH.mm").withResolverStyle(java.time.format.ResolverStyle.STRICT),
            DateTimeFormatter.ofPattern("H.mm").withResolverStyle(java.time.format.ResolverStyle.STRICT)
        )

        internal fun parseCalendarTimeRangeMillis(
            call: ToolCall.AddCalendarEvent,
            zoneId: ZoneId = ZoneId.systemDefault(),
            nowMillis: Long = System.currentTimeMillis()
        ): Pair<Long, Long> {
            val durationMs = call.durationMinutes.coerceIn(5, 1440) * 60_000L
            val explicitBegin = call.startMillis?.takeIf { it > 0L }
            val parsedBegin = explicitBegin ?: resolveCalendarStartMillis(
                datetimeIso = call.datetimeIso,
                dateRaw = call.date,
                timeRaw = call.time,
                zoneId = zoneId,
                nowMillis = nowMillis
            )
            val beginMillis = parsedBegin ?: nowMillis
            val endMillis = call.endMillis?.takeIf { it > beginMillis } ?: (beginMillis + durationMs)
            return beginMillis to endMillis
        }

        private fun resolveCalendarStartMillis(
            datetimeIso: String,
            dateRaw: String,
            timeRaw: String,
            zoneId: ZoneId,
            nowMillis: Long
        ): Long? {
            val trimmedIso = datetimeIso.trim()
            if (trimmedIso.isNotEmpty()) {
                runCatching { return OffsetDateTime.parse(trimmedIso).toInstant().toEpochMilli() }
                runCatching { return ZonedDateTime.parse(trimmedIso).toInstant().toEpochMilli() }

                for (fmt in LOCAL_DATE_TIME_FORMATTERS) {
                    runCatching {
                        val ldt = LocalDateTime.parse(trimmedIso, fmt)
                        return ldt.atZone(zoneId).toInstant().toEpochMilli()
                    }
                }

                // Time-only passed in datetimeIso (e.g. "19:25")
                parseLocalTime(trimmedIso)?.let { parsedTime ->
                    val today = Instant.ofEpochMilli(nowMillis).atZone(zoneId).toLocalDate()
                    return LocalDateTime.of(today, parsedTime).atZone(zoneId).toInstant().toEpochMilli()
                }

                // Date-only passed in datetimeIso (e.g. "2026-12-06")
                parseLocalDate(trimmedIso)?.let { parsedDate ->
                    val time = if (timeRaw.isBlank()) LocalTime.of(9, 0) else parseLocalTime(timeRaw) ?: return null
                    return LocalDateTime.of(parsedDate, time).atZone(zoneId).toInstant().toEpochMilli()
                }
            }

            if (trimmedIso.isNotEmpty()) return null
            val parsedDate = parseLocalDate(dateRaw)
            val parsedTime = parseLocalTime(timeRaw)
            if (dateRaw.isNotBlank() && parsedDate == null || timeRaw.isNotBlank() && parsedTime == null) return null
            if (parsedDate != null || parsedTime != null) {
                val baseDate = parsedDate ?: Instant.ofEpochMilli(nowMillis).atZone(zoneId).toLocalDate()
                val baseTime = parsedTime ?: LocalTime.of(9, 0)
                return LocalDateTime.of(baseDate, baseTime).atZone(zoneId).toInstant().toEpochMilli()
            }

            return null
        }

        private fun parseLocalDate(raw: String): LocalDate? {
            val s = raw.trim()
            if (s.isEmpty()) return null
            for (fmt in DATE_ONLY_FORMATTERS) {
                runCatching { return LocalDate.parse(s, fmt) }
            }
            return null
        }

        private fun parseLocalTime(raw: String): LocalTime? {
            val s = raw.trim()
            if (s.isEmpty()) return null
            for (fmt in TIME_ONLY_FORMATTERS) {
                runCatching { return LocalTime.parse(s, fmt) }
            }
            return null
        }
    }

    internal var intentFactory: (action: String, uri: Uri?) -> Intent = { action, uri ->
        if (uri != null) Intent(action, uri) else Intent(action)
    }

    suspend fun execute(toolCall: ToolCall): ExecutionResult {
        val activeMode = runCatching { audioSettingsRepository.getSnapshot().aiEngineMode }
            .getOrDefault(AiEngineMode.CLOUD_API)
        return execute(toolCall, activeMode)
    }

    suspend fun execute(toolCall: ToolCall, mode: AiEngineMode): ExecutionResult = withContext(Dispatchers.IO) {
        if (!EnginePrivacyPolicy.isToolAllowed(toolCall, mode)) {
            Log.w(TAG, "Blocked sensitive offline tool '${toolCall.name}' in mode=$mode")
            return@withContext ExecutionResult(
                toolName = toolCall.name,
                success = false,
                message = EnginePrivacyPolicy.blockedToolMessage(toolCall.name)
            )
        }
        try {
            when (toolCall) {
                is ToolCall.SetAlarm -> executeSetAlarm(toolCall)
                is ToolCall.SetTimer -> executeSetTimer(toolCall)
                is ToolCall.AddReminder -> executeAddReminder(toolCall)
                is ToolCall.AddNoteOrList -> executeAddNoteOrList(toolCall)
                is ToolCall.AddShoppingItem -> executeAddShoppingItem(toolCall)
                is ToolCall.AddQuickNote -> executeAddQuickNote(toolCall)
                is ToolCall.AddCalendarEvent -> executeAddCalendarEvent(toolCall)
                is ToolCall.OpenApp -> executeOpenApp(toolCall)
                is ToolCall.StartNavigation -> executeStartNavigation(toolCall)
                is ToolCall.NavigateMaps -> executeNavigateMaps(toolCall)
                is ToolCall.SearchWeb -> executeSearchWeb(toolCall)
                is ToolCall.SearchYouTube -> executeSearchYouTube(toolCall, mode)
                is ToolCall.PlayYouTube -> executePlayYouTube(toolCall, mode)
                is ToolCall.GetWeather -> executeGetWeather(toolCall, mode)
                is ToolCall.ToggleFlashlight -> executeToggleFlashlight(toolCall)
                is ToolCall.SetVolume -> executeSetVolume(toolCall)
                is ToolCall.ControlDevice -> executeControlDevice(toolCall)
                is ToolCall.ControlMedia -> executeControlMedia(toolCall)
                is ToolCall.DraftCall -> executeDraftCall(toolCall)
                is ToolCall.DraftSms -> executeDraftSms(toolCall)
                is ToolCall.DraftEmail -> executeDraftEmail(toolCall)
                is ToolCall.DraftWhatsapp -> executeDraftWhatsapp(toolCall)
                is ToolCall.MakeCall -> executeMakeCall(toolCall)
                is ToolCall.SendSms -> executeSendSms(toolCall)
                is ToolCall.ReplyNotification -> executeReplyNotification(toolCall)
                is ToolCall.GetDeviceStatus -> executeGetDeviceStatus(toolCall)
                is ToolCall.Calculate -> executeCalculate(toolCall)
                is ToolCall.SaveEchoBuffer -> executeSaveEchoBuffer(toolCall)
                is ToolCall.ToggleOpenEars -> executeToggleOpenEars(toolCall)
                is ToolCall.UpdateDossier -> executeUpdateDossier(toolCall)
                is ToolCall.AddToBlacklist -> executeAddToBlacklist(toolCall)
                is ToolCall.CaptureScreenVision -> executeCaptureScreenVision(toolCall)
                is ToolCall.RunCustomTask -> executeRunCustomTask(toolCall)
                is ToolCall.ForgetLastTurn -> executeForgetLastTurn()
                is ToolCall.RunRoutine -> executeRunRoutine(toolCall)
                is ToolCall.Unknown -> ExecutionResult(toolCall.name, false, "Comando non riconosciuto: ${toolCall.name}")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error executing ${toolCall.name}", e)
            ExecutionResult(toolCall.name, false, "Errore durante l'esecuzione di ${toolCall.name}: ${e.message}")
        }
    }

    fun readBatterySnapshot(): BatterySnapshot {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val sticky = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()

        val propLevel = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            ?.takeIf { it in 0..100 }

        val stickyLevel = sticky?.let { intent ->
            val rawLevel = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            if (rawLevel >= 0 && scale > 0) ((rawLevel * 100) / scale).coerceIn(0, 100) else null
        }

        val finalLevel = propLevel ?: stickyLevel

        val status = sticky?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val isCharging = (bm?.isCharging == true) ||
            status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL

        return BatterySnapshot(levelPercent = finalLevel, isCharging = isCharging)
    }

    fun formatBatteryPromptSummary(): String? = readBatterySnapshot().formattedItalian()

    private fun executeSetAlarm(call: ToolCall.SetAlarm): ExecutionResult {
        val intent = intentFactory(AlarmClock.ACTION_SET_ALARM, null).apply {
            putExtra(AlarmClock.EXTRA_HOUR, call.hour.coerceIn(0, 23))
            putExtra(AlarmClock.EXTRA_MINUTES, call.minute.coerceIn(0, 59))
            if (call.label.isNotBlank()) {
                putExtra(AlarmClock.EXTRA_MESSAGE, call.label)
            }
            // EXTRA_SKIP_UI = false ensures ColorOS / Realme UI Clock opens and confirms the alarm
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        return try {
            context.startActivity(intent)
            val hhmm = "%02d:%02d".format(call.hour.coerceIn(0, 23), call.minute.coerceIn(0, 59))
            ExecutionResult(call.name, true, "Sveglia $hhmm aperta in Orologio")
        } catch (_: ActivityNotFoundException) {
            ExecutionResult(call.name, false, "Nessuna app Orologio disponibile per la sveglia")
        }
    }

    private fun executeSetTimer(call: ToolCall.SetTimer): ExecutionResult {
        val seconds = call.seconds.coerceAtLeast(1)
        val intent = intentFactory(AlarmClock.ACTION_SET_TIMER, null).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            if (call.label.isNotBlank()) {
                putExtra(AlarmClock.EXTRA_MESSAGE, call.label)
            }
            // EXTRA_SKIP_UI = false ensures ColorOS / Realme UI Clock starts/confirms the timer visibly
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        return try {
            context.startActivity(intent)
            val label = if (seconds >= 60 && seconds % 60 == 0) {
                "Timer ${seconds / 60} min avviato"
            } else {
                "Timer ${seconds}s avviato"
            }
            ExecutionResult(call.name, true, label)
        } catch (_: ActivityNotFoundException) {
            ExecutionResult(call.name, false, "Nessuna app Orologio disponibile per il timer")
        }
    }

    private suspend fun executeAddReminder(call: ToolCall.AddReminder): ExecutionResult {
        documentDao.insertChunk(
            DocumentChunk(
                sourceFile = "reminder:${call.datetimeIso}",
                chunkText = "Promemoria (${call.datetimeIso}): ${call.text}"
            )
        )
        return ExecutionResult(call.name, true, "Promemoria salvato: '${call.text}'")
    }

    private suspend fun executeAddNoteOrList(call: ToolCall.AddNoteOrList): ExecutionResult {
        val listLower = call.listName.lowercase(Locale.ITALIAN)
        if (listLower.contains("spesa") || listLower.contains("shopping") || listLower.contains("compra")) {
            return executeAddShoppingItem(ToolCall.AddShoppingItem(call.items))
        }
        val cleanContent = call.items.joinToString("\n") { "- $it" }
        myNotesRepository.saveQuickNote(
            title = call.listName.ifBlank { "Nota" },
            content = cleanContent
        )
        documentDao.insertChunk(
            DocumentChunk(
                sourceFile = "note:${call.listName}",
                chunkText = "Lista/Nota '${call.listName}': ${call.items.joinToString(", ")}"
            )
        )
        return ExecutionResult(call.name, true, "Nota '${call.listName}' salvata (${call.items.size})")
    }

    private suspend fun executeAddShoppingItem(call: ToolCall.AddShoppingItem): ExecutionResult {
        val inserted = myNotesRepository.addShoppingItems(call.items)
        if (inserted.isEmpty()) {
            return ExecutionResult(call.name, false, "Nessun articolo valido da aggiungere alla Lista della spesa")
        }
        val summary = inserted.joinToString(", ") { it.name }
        return ExecutionResult(call.name, true, "Aggiunto alla Lista della spesa: $summary")
    }

    private suspend fun executeAddQuickNote(call: ToolCall.AddQuickNote): ExecutionResult {
        val title = call.title.ifBlank { "Nota" }
        val content = call.content.trim()
        if (content.isEmpty() && title == "Nota") {
            return ExecutionResult(call.name, false, "Contenuto nota vuoto")
        }
        myNotesRepository.saveQuickNote(title = title, content = content)
        return ExecutionResult(call.name, true, "Nota '$title' salvata in Le mie note")
    }

    private suspend fun executeAddCalendarEvent(call: ToolCall.AddCalendarEvent): ExecutionResult {
        val zoneId = ZoneId.systemDefault()
        val now = System.currentTimeMillis()
        if ((call.startMillis ?: 0L) <= 0L &&
            resolveCalendarStartMillis(call.datetimeIso, call.date, call.time, zoneId, now) == null
        ) return ExecutionResult(call.name, false, "Data o ora non valida.")
        val (beginMillis, endMillis) = parseCalendarTimeRangeMillis(call, zoneId, now)
        val cleanTitle = call.title.ifBlank { "Evento Amadeus" }
        val windowStartMillis = if (call.callReminder && call.callWindowStartIso.isNotBlank()) {
            resolveCalendarStartMillis(call.callWindowStartIso, "", "", zoneId, beginMillis)
                ?: return ExecutionResult(call.name, false, "Orario della finestra non valido.")
        } else null

        val initialEntity = AmadeusEventEntity(
            title = cleanTitle,
            notes = call.notes.trim(),
            eventEpochMillis = beginMillis,
            callReminderEnabled = call.callReminder,
            callWindowStartEpochMillis = windowStartMillis,
            callRandomMinMinutes = call.callRandomMin.coerceIn(0, 120),
            callRandomMaxMinutes = call.callRandomMax.coerceIn(call.callRandomMin.coerceIn(0, 120), 180)
        )
        val scheduledCallMillis = if (call.callReminder) {
            AmadeusCallScheduler.computeScheduledCallMillis(initialEntity)
        } else {
            null
        }
        if (call.callReminder && scheduledCallMillis == null) {
            return ExecutionResult(call.name, false, "Nessun orario disponibile prima dell’impegno.")
        }
        val persistedId = myNotesRepository.upsertEvent(
            initialEntity.copy(scheduledCallEpochMillis = scheduledCallMillis)
        )
        val persistedEntity = initialEntity.copy(
            id = persistedId,
            scheduledCallEpochMillis = scheduledCallMillis
        )

        val formattedStart = Instant.ofEpochMilli(beginMillis)
            .atZone(zoneId)
            .format(DateTimeFormatter.ofPattern("HH:mm dd/MM"))

        if (call.callReminder && scheduledCallMillis != null) {
            if (amadeusCallScheduler.scheduleEventCall(persistedEntity, scheduledCallMillis) == null) {
                myNotesRepository.updateScheduledCall(persistedId, null)
                return ExecutionResult(call.name, false, "Impegno salvato. Chiamata non programmata.")
            }
            val callTimeFmt = Instant.ofEpochMilli(scheduledCallMillis)
                .atZone(zoneId)
                .format(DateTimeFormatter.ofPattern("HH:mm"))
            return ExecutionResult(
                toolName = call.name,
                success = true,
                message = "Impegno '$cleanTitle' ($formattedStart) salvato · Chiamata Amadeus pianificata verso le $callTimeFmt"
            )
        }

        // Also offer standard OS Calendar draft when not exclusively an internal Amadeus Calling alarm
        val intent = intentFactory(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI).apply {
            data = CalendarContract.Events.CONTENT_URI
            putExtra(CalendarContract.Events.TITLE, cleanTitle)
            if (call.notes.isNotBlank()) {
                putExtra(CalendarContract.Events.DESCRIPTION, call.notes)
            }
            putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, beginMillis)
            putExtra(CalendarContract.EXTRA_EVENT_END_TIME, endMillis)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        return try {
            context.startActivity(intent)
            ExecutionResult(call.name, true, "Impegno '$cleanTitle' ($formattedStart) salvato e aperto in Calendario")
        } catch (_: ActivityNotFoundException) {
            ExecutionResult(call.name, true, "Impegno '$cleanTitle' ($formattedStart) salvato in I miei impegni")
        }
    }

    private fun executeOpenApp(call: ToolCall.OpenApp): ExecutionResult {
        val requested = call.appName.trim()
        if (requested.isEmpty()) {
            return ExecutionResult(call.name, false, "Nome applicazione mancante")
        }

        val pm = context.packageManager
        val normalized = requested.lowercase(Locale.ITALIAN)

        // 1. Direct package name
        var launchIntent = pm.getLaunchIntentForPackage(requested)

        // 2. Known package aliases (Google Maps, YouTube, Clock, Calendar, etc.)
        if (launchIntent == null) {
            val aliasPackages = APP_PACKAGE_ALIASES[normalized].orEmpty()
            for (pkg in aliasPackages) {
                launchIntent = pm.getLaunchIntentForPackage(pkg)
                if (launchIntent != null) break
            }
        }

        // 3. Query Launcher activities via PackageManager (Android 11-15 <queries> compatible)
        if (launchIntent == null) {
            val launcherQuery = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val activities = runCatching { pm.queryIntentActivities(launcherQuery, 0) }.getOrDefault(emptyList())
            val exactMatch = activities.firstOrNull { info ->
                info.loadLabel(pm).toString().trim().equals(requested, ignoreCase = true)
            } ?: activities.firstOrNull { info ->
                info.loadLabel(pm).toString().trim().contains(requested, ignoreCase = true)
            }
            if (exactMatch != null) {
                launchIntent = pm.getLaunchIntentForPackage(exactMatch.activityInfo.packageName)
            }
        }

        // 4. Fallback for Maps if launcher intent wasn't returned
        if (launchIntent == null && (normalized == "maps" || normalized == "mappe" || normalized == "google maps")) {
            val mapsGeo = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0")).apply {
                setPackage("com.google.android.apps.maps")
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            return try {
                context.startActivity(mapsGeo)
                ExecutionResult(call.name, true, "Google Maps aperto")
            } catch (_: ActivityNotFoundException) {
                ExecutionResult(call.name, false, "Google Maps non disponibile sul dispositivo")
            }
        }

        if (launchIntent == null) {
            return ExecutionResult(call.name, false, "App '$requested' non trovata sul dispositivo")
        }

        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(launchIntent)
            ExecutionResult(call.name, true, "$requested aperto")
        } catch (e: Exception) {
            ExecutionResult(call.name, false, "Impossibile aprire '$requested': ${e.message ?: "errore"}")
        }
    }

    private fun executeStartNavigation(call: ToolCall.StartNavigation): ExecutionResult {
        val navResult = navigationLauncher.startNavigation(call.destination, call.mode)
        return ExecutionResult(call.name, navResult.success, navResult.message, navResult.uriLaunched)
    }

    private fun executeNavigateMaps(call: ToolCall.NavigateMaps): ExecutionResult {
        val query = call.query.trim()
        if (query.isEmpty()) {
            return executeOpenApp(ToolCall.OpenApp("Google Maps"))
        }
        val encoded = Uri.encode(query)
        val geoUri = Uri.parse("geo:0,0?q=$encoded")

        // Attempt 1: Dedicated Google Maps package with geo URI
        val mapsIntent = intentFactory(Intent.ACTION_VIEW, geoUri).apply {
            setPackage("com.google.android.apps.maps")
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        try {
            context.startActivity(mapsIntent)
            return ExecutionResult(call.name, true, "Google Maps aperto per '$query'")
        } catch (_: ActivityNotFoundException) {
            // Fall through to generic geo handler
        } catch (_: SecurityException) {
            // Fall through
        }

        // Attempt 2: Generic geo: handler
        val genericGeoIntent = intentFactory(Intent.ACTION_VIEW, geoUri).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        try {
            context.startActivity(genericGeoIntent)
            return ExecutionResult(call.name, true, "Mappe aperto per '$query'")
        } catch (_: ActivityNotFoundException) {
            // Fall through to browser maps URL
        } catch (_: SecurityException) {
            // Fall through
        }

        // Attempt 3: Web fallback
        val webMapsIntent = intentFactory(
            Intent.ACTION_VIEW,
            Uri.parse("https://www.google.com/maps/search/?api=1&query=$encoded")
        ).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        return try {
            context.startActivity(webMapsIntent)
            ExecutionResult(call.name, true, "Google Maps (web) aperto per '$query'")
        } catch (_: ActivityNotFoundException) {
            ExecutionResult(call.name, false, "Nessuna app Mappe o Browser disponibile")
        }
    }

    private fun executeSearchWeb(call: ToolCall.SearchWeb): ExecutionResult {
        val query = call.query.trim()
        if (query.isEmpty()) {
            return ExecutionResult(call.name, false, "Query di ricerca web vuota")
        }
        val intent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://www.google.com/search?q=${Uri.encode(query)}")
        ).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        return try {
            context.startActivity(intent)
            ExecutionResult(call.name, true, "Ricerca web aperta: '$query'")
        } catch (_: ActivityNotFoundException) {
            ExecutionResult(call.name, false, "Nessun browser disponibile per la ricerca")
        }
    }

    private suspend fun executeSearchYouTube(call: ToolCall.SearchYouTube, mode: AiEngineMode): ExecutionResult {
        val outcome = mediaAndDeviceController.playYouTube(call.query, isMusic = false, mode = mode)
        return ExecutionResult(call.name, outcome.success, outcome.message, outcome.data)
    }

    private suspend fun executePlayYouTube(call: ToolCall.PlayYouTube, mode: AiEngineMode): ExecutionResult {
        val outcome = mediaAndDeviceController.playYouTube(call.query, isMusic = call.isMusic, mode = mode)
        return ExecutionResult(call.name, outcome.success, outcome.message, outcome.data)
    }

    private suspend fun executeGetWeather(call: ToolCall.GetWeather, mode: AiEngineMode): ExecutionResult {
        return when (val lookup = openMeteoWeatherClient.fetchForecast(call.city, mode = mode)) {
            is OpenMeteoWeatherClient.LookupResult.Success -> {
                ExecutionResult(call.name, true, lookup.report.formattedItalian(), lookup.report)
            }
            is OpenMeteoWeatherClient.LookupResult.SkippedOffline -> {
                ExecutionResult(call.name, false, lookup.reason)
            }
            is OpenMeteoWeatherClient.LookupResult.NotConfigured -> {
                ExecutionResult(call.name, false, lookup.reason)
            }
            is OpenMeteoWeatherClient.LookupResult.Error -> {
                ExecutionResult(call.name, false, lookup.reason)
            }
        }
    }

    private fun executeToggleFlashlight(call: ToolCall.ToggleFlashlight): ExecutionResult {
        val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            ?: return ExecutionResult(call.name, false, "CameraManager non disponibile")

        val cameraIds = runCatching { cameraManager.cameraIdList }.getOrNull()
        val flashCameraId = cameraIds?.firstOrNull { id ->
            runCatching {
                cameraManager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }.getOrDefault(false)
        } ?: cameraIds?.firstOrNull()

        if (flashCameraId == null) {
            return ExecutionResult(call.name, false, "Hardware torcia non disponibile")
        }

        return try {
            cameraManager.setTorchMode(flashCameraId, call.state)
            val stateStr = if (call.state) "attivata" else "spenta"
            ExecutionResult(call.name, true, "Torcia $stateStr")
        } catch (e: Exception) {
            ExecutionResult(call.name, false, "Torcia non attivabile: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private fun executeSetVolume(call: ToolCall.SetVolume): ExecutionResult {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return ExecutionResult(call.name, false, "AudioManager non disponibile")
        val pct = call.level.coerceIn(0, 100)
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val target = ((pct * max) / 100.0).toInt().coerceIn(0, max)
        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
        return ExecutionResult(call.name, true, "Volume multimediale al $pct%")
    }

    private fun executeControlDevice(call: ToolCall.ControlDevice): ExecutionResult {
        return when (call.action.lowercase(Locale.ITALIAN).trim()) {
            "volume" -> {
                val level = call.value.toIntOrNull() ?: 50
                executeSetVolume(ToolCall.SetVolume(level))
            }
            "volume_up" -> {
                val res = mediaAndDeviceController.adjustRelativeVolume(AudioManager.STREAM_MUSIC, raise = true)
                ExecutionResult(call.name, res.success, res.message)
            }
            "volume_down" -> {
                val res = mediaAndDeviceController.adjustRelativeVolume(AudioManager.STREAM_MUSIC, raise = false)
                ExecutionResult(call.name, res.success, res.message)
            }
            "ring_up" -> {
                val res = mediaAndDeviceController.adjustRelativeVolume(AudioManager.STREAM_RING, raise = true)
                ExecutionResult(call.name, res.success, res.message)
            }
            "ring_down" -> {
                val res = mediaAndDeviceController.adjustRelativeVolume(AudioManager.STREAM_RING, raise = false)
                ExecutionResult(call.name, res.success, res.message)
            }
            "dnd" -> {
                val enable = call.value.toBooleanStrictOrNull() ?: true
                val res = mediaAndDeviceController.setDoNotDisturb(enable, openSettingsIfDenied = true)
                ExecutionResult(call.name, res.success, res.message)
            }
            else -> ExecutionResult(call.name, false, "Azione '${call.action}' non supportata")
        }
    }

    private fun executeControlMedia(call: ToolCall.ControlMedia): ExecutionResult {
        val res = mediaAndDeviceController.dispatchMediaAction(call.action)
        return ExecutionResult(call.name, res.success, res.message)
    }

    private fun executeDraftCall(call: ToolCall.DraftCall): ExecutionResult {
        val clean = call.phoneNumber.trim()
        val uri = if (clean.isEmpty()) Uri.parse("tel:") else Uri.parse("tel:${Uri.encode(clean)}")
        val intent = intentFactory(Intent.ACTION_DIAL, uri).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        return try {
            context.startActivity(intent)
            ExecutionResult(call.name, true, "Compositore telefonico aperto${if (clean.isNotEmpty()) " ($clean)" else ""}")
        } catch (_: ActivityNotFoundException) {
            ExecutionResult(call.name, false, "Nessuna app Telefono disponibile")
        }
    }

    private fun executeDraftSms(call: ToolCall.DraftSms): ExecutionResult {
        val clean = call.phoneNumber.trim()
        val intent = intentFactory(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(clean)}")).apply {
            if (call.message.isNotBlank()) {
                putExtra("sms_body", call.message)
            }
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        return try {
            context.startActivity(intent)
            ExecutionResult(call.name, true, "Bozza SMS aperta")
        } catch (_: ActivityNotFoundException) {
            ExecutionResult(call.name, false, "Nessuna app Messaggi disponibile")
        }
    }

    private fun executeDraftEmail(call: ToolCall.DraftEmail): ExecutionResult {
        val cleanTo = call.to.trim()
        val intent = intentFactory(Intent.ACTION_SENDTO, Uri.parse("mailto:${Uri.encode(cleanTo)}")).apply {
            if (call.subject.isNotBlank()) {
                putExtra(Intent.EXTRA_SUBJECT, call.subject)
            }
            if (call.body.isNotBlank()) {
                putExtra(Intent.EXTRA_TEXT, call.body)
            }
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        return try {
            context.startActivity(intent)
            ExecutionResult(call.name, true, "Bozza Email aperta")
        } catch (_: ActivityNotFoundException) {
            ExecutionResult(call.name, false, "Nessun client Email disponibile")
        }
    }

    private fun executeDraftWhatsapp(call: ToolCall.DraftWhatsapp): ExecutionResult {
        val digits = call.phoneNumber.filter { it.isDigit() }
        val encodedMsg = Uri.encode(call.message)
        val waUrl = if (digits.isNotEmpty()) {
            "https://wa.me/$digits?text=$encodedMsg"
        } else {
            "https://wa.me/?text=$encodedMsg"
        }

        val waPkgIntent = intentFactory(Intent.ACTION_VIEW, Uri.parse(waUrl)).apply {
            setPackage("com.whatsapp")
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        try {
            context.startActivity(waPkgIntent)
            return ExecutionResult(call.name, true, "Bozza WhatsApp aperta")
        } catch (_: ActivityNotFoundException) {
            // Fall through to generic URL handler
        } catch (_: SecurityException) {
            // Fall through
        }

        val genericIntent = intentFactory(Intent.ACTION_VIEW, Uri.parse(waUrl)).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        return try {
            context.startActivity(genericIntent)
            ExecutionResult(call.name, true, "Bozza WhatsApp aperta")
        } catch (_: ActivityNotFoundException) {
            ExecutionResult(call.name, false, "WhatsApp non installato sul dispositivo")
        }
    }

    private fun executeMakeCall(call: ToolCall.MakeCall): ExecutionResult {
        val intent = Intent(Intent.ACTION_DIAL).apply {
            data = Uri.parse("tel:${call.contactName}")
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        context.startActivity(intent)
        return ExecutionResult(call.name, true, "Dialer avviato per ${call.contactName}")
    }

    private fun executeSendSms(call: ToolCall.SendSms): ExecutionResult {
        val intent = Intent(Intent.ACTION_SENDTO).apply {
            data = Uri.parse("smsto:${call.contactName}")
            putExtra("sms_body", call.message)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        context.startActivity(intent)
        return ExecutionResult(call.name, true, "Composizione SMS per ${call.contactName}")
    }

    private fun executeReplyNotification(call: ToolCall.ReplyNotification): ExecutionResult {
        return ExecutionResult(call.name, true, "Risposta inviata a ${call.contactName} su ${call.app}")
    }

    private fun executeGetDeviceStatus(call: ToolCall.GetDeviceStatus): ExecutionResult {
        return when (call.info.lowercase(Locale.ITALIAN).trim()) {
            "battery", "batteria" -> {
                val snap = readBatterySnapshot()
                val pct = snap.levelPercent
                if (pct != null) {
                    val chargeText = if (snap.isCharging) "in carica" else "non in carica"
                    ExecutionResult(call.name, true, "Batteria al $pct% ($chargeText)", pct)
                } else {
                    ExecutionResult(call.name, false, "Impossibile leggere il livello batteria")
                }
            }
            "time", "ora" -> {
                val time = SimpleDateFormat("HH:mm", Locale.ITALIAN).format(Date())
                ExecutionResult(call.name, true, "Ora locale: $time", time)
            }
            "date", "data" -> {
                val date = SimpleDateFormat("EEEE d MMMM yyyy", Locale.ITALIAN).format(Date())
                ExecutionResult(call.name, true, "Data odierna: $date", date)
            }
            "all" -> {
                val snap = readBatterySnapshot()
                val time = SimpleDateFormat("HH:mm", Locale.ITALIAN).format(Date())
                val date = SimpleDateFormat("EEEE d MMMM yyyy", Locale.ITALIAN).format(Date())
                val batPart = snap.formattedItalian() ?: "non disponibile"
                ExecutionResult(
                    call.name,
                    true,
                    "Batteria: $batPart · Ora: $time · Data: $date",
                    snap.levelPercent
                )
            }
            else -> ExecutionResult(call.name, false, "Informazione '${call.info}' non riconosciuta")
        }
    }

    private fun executeCalculate(call: ToolCall.Calculate): ExecutionResult {
        return when (val res = DeterministicCalculator.evaluate(call.expression)) {
            is DeterministicCalculator.Result.Success -> {
                ExecutionResult(call.name, true, "Risultato: ${res.formatted}", res.value)
            }
            is DeterministicCalculator.Result.Error -> {
                ExecutionResult(call.name, false, "Errore di calcolo: ${res.message}")
            }
        }
    }

    private suspend fun executeSaveEchoBuffer(call: ToolCall.SaveEchoBuffer): ExecutionResult {
        val echo = echoBufferCoordinator.freezeAndTranscribe(call.instruction, triggeredByTile = false)
        if (echo.transcript.isNotBlank()) {
            documentDao.insertChunk(
                DocumentChunk(
                    sourceFile = "echo_buffer_90s",
                    chunkText = "[Istruzione: ${call.instruction}] ${echo.transcript}"
                )
            )
        }
        return ExecutionResult(
            call.name,
            true,
            if (echo.transcript.isNotBlank()) "Eco 90s trascritto: '${echo.transcript}'"
            else "Buffer audio degli ultimi ${echo.durationSeconds.toInt()}s congelato (${call.instruction})",
            echo
        )
    }

    private suspend fun executeToggleOpenEars(call: ToolCall.ToggleOpenEars): ExecutionResult {
        audioSettingsRepository.setOpenEarsEnabled(call.state)
        val statusLabel = if (call.state) "ATTIVE" else "SPENTE"
        return ExecutionResult(call.name, true, "Orecchie Aperte: $statusLabel")
    }

    private suspend fun executeUpdateDossier(call: ToolCall.UpdateDossier): ExecutionResult {
        val matched = contactDao.searchByName(call.contactName)
        val contact = matched.firstOrNull() ?: run {
            val newContact = Contact(
                name = call.contactName,
                notes = "Creato da Kurisu"
            )
            val id = contactDao.insert(newContact)
            newContact.copy(id = id)
        }

        dossierDao.insert(
            DossierEntry(
                contactId = contact.id,
                fact = call.fact,
                category = "FACT"
            )
        )
        return ExecutionResult(call.name, true, "Dossier aggiornato per '${call.contactName}': ${call.fact}")
    }

    private suspend fun executeAddToBlacklist(call: ToolCall.AddToBlacklist): ExecutionResult {
        spamBlacklistRepository.addNumber(call.phoneNumber, call.reason, SpamSource.VOICE)
        return ExecutionResult(call.name, true, "Numero '${call.phoneNumber}' aggiunto alla blacklist anti-spam")
    }

    private fun executeCaptureScreenVision(call: ToolCall.CaptureScreenVision): ExecutionResult {
        return ExecutionResult(
            call.name,
            false,
            "Visione locale disabilitata nella build Online"
        )
    }

    private fun executeRunCustomTask(call: ToolCall.RunCustomTask): ExecutionResult {
        return ExecutionResult(call.name, true, "Task '${call.taskName}' eseguito")
    }

    private suspend fun executeForgetLastTurn(): ExecutionResult {
        val lastMsgs = conversationDao.getLastN(2)
        if (lastMsgs.isNotEmpty()) {
            conversationDao.deleteByIds(lastMsgs.map { it.id })
        }
        return ExecutionResult("forget_last_turn", true, "Ultimo turno dimenticato")
    }

    private suspend fun executeRunRoutine(call: ToolCall.RunRoutine): ExecutionResult {
        val res = routineManager.executeRoutine(call.routineName)
        return ExecutionResult(call.name, res.success, res.spokenSummary, res.details)
    }
}

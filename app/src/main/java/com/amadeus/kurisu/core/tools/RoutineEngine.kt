package com.amadeus.kurisu.core.tools

import android.content.Context
import android.os.BatteryManager
import com.amadeus.kurisu.core.audio.AudioSettingsRepository
import com.amadeus.kurisu.core.audio.AudioSettingsState
import com.amadeus.kurisu.core.llm.AiEngineMode
import com.amadeus.kurisu.core.llm.GeminiApiLlmBackend
import com.amadeus.kurisu.core.llm.KurisuResponseParser
import com.amadeus.kurisu.core.llm.UserProfile
import com.amadeus.kurisu.core.llm.UserProfileRepository
import com.amadeus.kurisu.core.memory.MemoryOrchestrator
import com.amadeus.kurisu.core.memory.ModuleType
import com.amadeus.kurisu.core.mood.PatienceCounter
import com.amadeus.kurisu.core.notes.MyNotesRepository
import com.amadeus.kurisu.core.security.ApiKeyManager
import com.amadeus.kurisu.data.database.dao.ChatSessionDao
import com.amadeus.kurisu.data.database.dao.ConversationDao
import com.amadeus.kurisu.data.database.entities.AmadeusEventEntity
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.ZoneId
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Piano A (strictly manual, zero WorkManager) Routine Engine:
 * - "Buongiorno Kurisu": optional DND off, battery snapshot, today's internal events, Open-Meteo forecast + umbrella advice.
 * - "Buonanotte Kurisu": today's chat recap, optional UserProfile bio update proposal (NEVER auto-applied), cache cleanup, optional DND on.
 */
@Singleton
class RoutineEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val myNotesRepository: MyNotesRepository,
    private val openMeteoWeatherClient: OpenMeteoWeatherClient,
    private val mediaAndDeviceController: MediaAndDeviceController,
    private val audioSettingsRepository: AudioSettingsRepository,
    private val userProfileRepository: UserProfileRepository,
    private val chatSessionDao: ChatSessionDao,
    private val conversationDao: ConversationDao,
    private val patienceCounter: PatienceCounter,
    private val memoryOrchestrator: MemoryOrchestrator,
    private val geminiApiLlmBackend: GeminiApiLlmBackend
) {

    data class BuongiornoBrief(
        val dndDisabled: Boolean,
        val batteryPercent: Int?,
        val todayEvents: List<AmadeusEventEntity>,
        val weatherReport: OpenMeteoWeatherClient.WeatherReport?,
        val weatherNote: String,
        val fallbackSpokenText: String,
        val llmBriefingPrompt: String
    )

    data class PendingProfileUpdateProposal(
        val currentUserName: String,
        val currentBio: String,
        val proposedBioUpdate: String,
        val rationale: String
    )

    data class BuonanotteResult(
        val spokenRecap: String,
        val cleanedCacheFiles: Int,
        val dndEnabled: Boolean,
        val profileProposal: PendingProfileUpdateProposal?
    )

    suspend fun runBuongiorno(
        settingsOverride: AudioSettingsState? = null,
        zoneId: ZoneId = ZoneId.systemDefault(),
        nowMillis: Long = System.currentTimeMillis()
    ): BuongiornoBrief = withContext(Dispatchers.IO) {
        patienceCounter.resetDaily()

        val settings = settingsOverride ?: audioSettingsRepository.getSnapshot()
        val sandbox = settings.zeroActionSandboxEnabled || !settings.assistantActionsEnabled

        val dndDisabled = if (!sandbox && settings.dndAutoDisableOnMorning) {
            mediaAndDeviceController.setDoNotDisturb(enable = false, openSettingsIfDenied = false).success
        } else {
            false
        }

        val batteryPct = readBatteryLevel()
        val todayEvents = myNotesRepository.getTodayEvents(zoneId = zoneId, nowMillis = nowMillis)
            .filter { !it.isCompleted }

        val weatherLookup = openMeteoWeatherClient.fetchForecast(
            requestedCity = "",
            mode = settings.aiEngineMode,
            settingsOverride = settings
        )
        val report = (weatherLookup as? OpenMeteoWeatherClient.LookupResult.Success)?.report
        val weatherNote = when (weatherLookup) {
            is OpenMeteoWeatherClient.LookupResult.Success -> weatherLookup.report.formattedItalian()
            is OpenMeteoWeatherClient.LookupResult.SkippedOffline -> weatherLookup.reason
            is OpenMeteoWeatherClient.LookupResult.NotConfigured -> weatherLookup.reason
            is OpenMeteoWeatherClient.LookupResult.Error -> weatherLookup.reason
        }

        val timeFormatter = SimpleDateFormat("HH:mm", Locale.ITALIAN)
        val eventsBlock = if (todayEvents.isEmpty()) {
            "Nessun impegno registrato per oggi."
        } else {
            todayEvents.joinToString("; ") { ev ->
                val hhmm = timeFormatter.format(Date(ev.eventEpochMillis))
                "$hhmm ${ev.title}"
            }
        }

        val fallback = buildString {
            append("Buongiorno! ")
            if (batteryPct != null) append("La batteria è al $batteryPct%. ")
            if (report != null) {
                append(report.formattedItalian()).append(' ')
            }
            if (todayEvents.isEmpty()) {
                append("Oggi non hai impegni segnati in calendario.")
            } else {
                append("Oggi hai in programma: $eventsBlock.")
            }
            append(" Vediamo di non perdere tempo!")
        }.trim()

        val prompt = buildString {
            append("L'utente ha attivato la routine manuale 'Buongiorno Kurisu'. Salutalo brevemente nel tuo stile tsundere ")
            append("(cominciando con [POSE:FRONT][MOOD:HAPPY] o [POSE:CROSSED][MOOD:WINK], senza JSON) includendo questi dati reali:\n")
            if (batteryPct != null) append("- Batteria attuale: $batteryPct%\n")
            append("- Non Disturbare disattivato: ${if (dndDisabled) "Sì" else "No"}\n")
            append("- Meteo: $weatherNote\n")
            append("- Impegni di oggi: $eventsBlock\n")
            if (report != null) {
                append("Ricordagli esplicitamente se portare o meno l'ombrello in base al meteo.")
            }
        }

        BuongiornoBrief(
            dndDisabled = dndDisabled,
            batteryPercent = batteryPct,
            todayEvents = todayEvents,
            weatherReport = report,
            weatherNote = weatherNote,
            fallbackSpokenText = fallback,
            llmBriefingPrompt = prompt
        )
    }

    suspend fun runBuonanotteManual(
        activeSessionId: String,
        settingsOverride: AudioSettingsState? = null,
        zoneId: ZoneId = ZoneId.systemDefault(),
        nowMillis: Long = System.currentTimeMillis(),
        allowCloudRecap: Boolean = false
    ): BuonanotteResult = withContext(Dispatchers.IO) {
        val settings = settingsOverride ?: audioSettingsRepository.getSnapshot()
        val sandbox = settings.zeroActionSandboxEnabled || !settings.assistantActionsEnabled

        val todayStart = Instant.ofEpochMilli(nowMillis).atZone(zoneId).toLocalDate()
            .atStartOfDay(zoneId).toInstant().toEpochMilli()

        val todayTranscript = gatherTodayTranscript(
            activeSessionId = activeSessionId,
            dayStartMillis = todayStart
        )

        val currentProfile = userProfileRepository.getSnapshot()
        var recapText = ""
        var proposal: PendingProfileUpdateProposal? = null

        if (allowCloudRecap && settings.aiEngineMode == AiEngineMode.CLOUD_API && todayTranscript.isNotBlank()) {
            val llmResult = requestNightRecapAndProposal(
                transcript = todayTranscript,
                currentProfile = currentProfile
            )
            if (llmResult != null) {
                recapText = llmResult.first
                proposal = llmResult.second
            }
        }

        if (recapText.isBlank()) {
            recapText = if (todayTranscript.isBlank()) {
                "Giornata tranquilla, nessuna conversazione impegnativa oggi. Ho pulito la cache temporanea: cerca di riposare bene. Buonanotte, El Psy Kongroo."
            } else {
                "Ho rivisto le nostre note di oggi e liberato la cache temporanea. Riposati almeno sette ore stanotte, ok? Buonanotte."
            }
        }

        val cleanedFiles = cleanupCacheDirectoryOnly()
        memoryOrchestrator.purgeHeavyModules()
        memoryOrchestrator.unloadModule(ModuleType.LLM_GEMMA)

        val dndEnabled = if (!sandbox && settings.dndAutoEnableOnNight) {
            mediaAndDeviceController.setDoNotDisturb(enable = true, openSettingsIfDenied = false).success
        } else {
            false
        }

        // CRITICAL: Never silently overwrite UserProfileRepository here — only return proposal for confirmation dialog!
        BuonanotteResult(
            spokenRecap = recapText,
            cleanedCacheFiles = cleanedFiles,
            dndEnabled = dndEnabled,
            profileProposal = proposal
        )
    }

    private suspend fun gatherTodayTranscript(
        activeSessionId: String,
        dayStartMillis: Long
    ): String {
        val sessions = runCatching { chatSessionDao.getAllOnce() }.getOrDefault(emptyList())
        val todaySessions = sessions.filter { it.updatedAt >= dayStartMillis || it.id == activeSessionId }
            .take(5)
        val lines = mutableListOf<String>()
        for (sess in todaySessions) {
            val msgs = runCatching { conversationDao.getBySessionOnce(sess.id) }.getOrDefault(emptyList())
                .filter { it.timestamp >= dayStartMillis }
            msgs.forEach { msg ->
                val clean = ApiKeyManager.LogRedactor.redact(
                    KurisuResponseParser.parse(msg.content).spokenText
                ).trim()
                if (clean.isNotBlank() && !clean.contains("[REDACTED_KEY]")) {
                    val role = if (msg.role.equals("USER", true)) "Utente" else "Kurisu"
                    lines.add("$role: ${clean.take(180)}")
                }
            }
        }
        return lines.takeLast(24).joinToString("\n").take(3_500)
    }

    private suspend fun requestNightRecapAndProposal(
        transcript: String,
        currentProfile: UserProfile
    ): Pair<String, PendingProfileUpdateProposal?>? {
        val sys = """Sei Makise Kurisu (Amadeus). Fai la routine manuale 'Buonanotte Kurisu'.
Rispondi SOLO con un oggetto JSON valido con questi 3 campi:
{
  "recap": "Breve resoconto parlato (2-3 frasi in italiano stile tsundere affettuoso, senza asterischi) e saluto della buonanotte.",
  "proposed_bio_addition": "Opzionale: 1 breve frase sui soli fatti personali nuovi e duraturi emersi oggi per aggiornare il profilo utente, oppure stringa vuota se non c'è nulla di nuovo.",
  "rationale": "Motivo sintetico della proposta di aggiornamento (o vuoto)."
}"""
        val usr = buildString {
            append("Profilo utente attuale:\n")
            append(currentProfile.userBio.ifBlank { "(vuoto)" }.take(UserProfileRepository.MAX_USER_BIO_CHARS))
            append("\n\nConversazioni di oggi:\n")
            append(transcript)
        }

        val raw = geminiApiLlmBackend.generateJsonCompletion(
            systemPrompt = sys,
            userPrompt = usr,
            maxTokens = 450,
            temperature = 0.25
        ).getOrNull() ?: return null

        return parseNightRecapJson(raw, currentProfile)
    }

    fun cleanupCacheDirectoryOnly(): Int {
        var count = 0
        runCatching {
            context.cacheDir.listFiles()?.forEach { file ->
                if (file.isFile) {
                    if (file.delete()) count++
                }
            }
        }
        return count
    }

    private fun readBatteryLevel(): Int? {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        return bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 }
    }

    companion object {
        fun parseNightRecapJson(
            rawJson: String,
            currentProfile: UserProfile
        ): Pair<String, PendingProfileUpdateProposal?>? {
            return runCatching {
                val cleanJson = rawJson.trim()
                    .removePrefix("```json")
                    .removePrefix("```")
                    .removeSuffix("```")
                    .trim()
                val obj = JSONObject(cleanJson)
                val recap = ApiKeyManager.LogRedactor.redact(obj.optString("recap")).trim()
                val rawAddition = ApiKeyManager.LogRedactor.redact(
                    obj.optString("proposed_bio_addition")
                ).trim()
                val rationale = obj.optString("rationale").trim()

                val safeProposal = if (
                    rawAddition.isNotBlank() &&
                    !rawAddition.contains("[REDACTED_KEY]") &&
                    !currentProfile.userBio.contains(rawAddition, ignoreCase = true)
                ) {
                    val combinedBio = if (currentProfile.userBio.isBlank()) {
                        rawAddition
                    } else {
                        "${currentProfile.userBio.trim()}\n- $rawAddition"
                    }
                    PendingProfileUpdateProposal(
                        currentUserName = currentProfile.userName,
                        currentBio = currentProfile.userBio,
                        proposedBioUpdate = UserProfileRepository.sanitizeBio(combinedBio),
                        rationale = rationale.ifBlank { "Fatto emerso nella giornata di oggi." }
                    )
                } else {
                    null
                }
                recap to safeProposal
            }.getOrNull()
        }
    }
}

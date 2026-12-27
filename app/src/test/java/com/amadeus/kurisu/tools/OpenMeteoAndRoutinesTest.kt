package com.amadeus.kurisu.tools

import android.content.Context
import android.net.Uri
import android.os.BatteryManager
import com.amadeus.kurisu.core.audio.AudioSettingsRepository
import com.amadeus.kurisu.core.audio.AudioSettingsState
import com.amadeus.kurisu.core.llm.AiEngineMode
import com.amadeus.kurisu.core.llm.GeminiApiLlmBackend
import com.amadeus.kurisu.core.llm.LlmTurnInput
import com.amadeus.kurisu.core.llm.UserProfile
import com.amadeus.kurisu.core.llm.UserProfileRepository
import com.amadeus.kurisu.core.memory.MemoryOrchestrator
import com.amadeus.kurisu.core.mood.PatienceCounter
import com.amadeus.kurisu.core.notes.MyNotesRepository
import com.amadeus.kurisu.core.tools.MediaAndDeviceController
import com.amadeus.kurisu.core.tools.OpenMeteoWeatherClient
import com.amadeus.kurisu.core.tools.RoutineEngine
import com.amadeus.kurisu.data.database.dao.ChatSessionDao
import com.amadeus.kurisu.data.database.dao.ConversationDao
import com.amadeus.kurisu.data.database.entities.AmadeusEventEntity
import com.amadeus.kurisu.data.database.entities.ChatSessionEntity
import com.amadeus.kurisu.data.database.entities.ConversationMessage
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.LocalDateTime
import java.time.ZoneId

class OpenMeteoAndRoutinesTest {

    @Test
    fun testOpenMeteoGeocodingRainUmbrellaAndOfflineSkip() = runBlocking {
        val settingsRepo = mockk<AudioSettingsRepository>(relaxed = true) {
            coEvery { getSnapshot() } returns AudioSettingsState(
                aiEngineMode = AiEngineMode.CLOUD_API,
                weatherCity = "Milano",
                weatherLatitude = 45.4642,
                weatherLongitude = 9.1900
            )
        }
        val client = OpenMeteoWeatherClient(settingsRepo)

        val rainyJson = """
            {
              "current": {"temperature_2m": 13.4, "weather_code": 61},
              "daily": {
                "weather_code": [61],
                "temperature_2m_min": [9.0],
                "temperature_2m_max": [15.2],
                "precipitation_probability_max": [75]
              }
            }
        """.trimIndent()
        val sunnyJson = """
            {
              "current": {"temperature_2m": 22.8, "weather_code": 0},
              "daily": {
                "weather_code": [0],
                "temperature_2m_min": [14.0],
                "temperature_2m_max": [25.0],
                "precipitation_probability_max": [10]
              }
            }
        """.trimIndent()

        mockkStatic(Uri::class)
        try {
            every { Uri.encode(any()) } answers { firstArg<String>().replace(" ", "%20") }

            var httpCalls = 0
            client.httpGet = { _ ->
                httpCalls++
                """{"results":[{"name":"Milano","country_code":"IT","latitude":45.4642,"longitude":9.19}]}"""
            }
            val geoRes = client.geocodeAndSaveCity("Milano")
            assertTrue(geoRes.isSuccess)
            coVerify(exactly = 1) { settingsRepo.setWeatherLocation("Milano (IT)", 45.4642, 9.19) }

            client.httpGet = { _ ->
                httpCalls++
                rainyJson
            }
            val rainLookup = client.fetchForecast(mode = AiEngineMode.CLOUD_API)
            assertTrue(rainLookup is OpenMeteoWeatherClient.LookupResult.Success)
            val rainReport = (rainLookup as OpenMeteoWeatherClient.LookupResult.Success).report
            assertTrue(rainReport.umbrellaRecommended)
            assertEquals(75, rainReport.rainProbabilityPct)
            assertTrue(rainReport.formattedItalian().contains("ombrello consigliato"))

            client.httpGet = { _ -> sunnyJson }
            val sunnyLookup = client.fetchForecast(mode = AiEngineMode.CLOUD_API)
            val sunnyReport = (sunnyLookup as OpenMeteoWeatherClient.LookupResult.Success).report
            assertFalse(sunnyReport.umbrellaRecommended)
            assertTrue(sunnyReport.formattedItalian().contains("ombrello non necessario"))

            // Offline mode MUST strictly skip network calls
            val callsBeforeOffline = httpCalls
            val offlineLookup = client.fetchForecast(mode = AiEngineMode.LOCAL_GGUF)
            assertTrue(offlineLookup is OpenMeteoWeatherClient.LookupResult.SkippedOffline)
            assertEquals(callsBeforeOffline, httpCalls)
        } finally {
            unmockkStatic(Uri::class)
        }
    }

    @Test
    fun testBuongiornoBriefAndBuonanotteManualCleansOnlyCacheDirWithoutOverwritingProfile() = runBlocking {
        val tempRoot = Files.createTempDirectory("amadeus_routine_test").toFile()
        try {
            val cacheDir = File(tempRoot, "cache").apply { mkdirs() }
            val filesDir = File(tempRoot, "files").apply { mkdirs() }
            val tempCacheFile = File(cacheDir, "audio_tmp_123.wav").apply { writeText("temp") }
            val protectedFile = File(filesDir, "user_important.dat").apply { writeText("keep-me") }

            val bm = mockk<BatteryManager>(relaxed = true) {
                every { getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) } returns 92
            }
            val context = mockk<Context>(relaxed = true) {
                every { getCacheDir() } returns cacheDir
                every { getFilesDir() } returns filesDir
                every { getSystemService(Context.BATTERY_SERVICE) } returns bm
                every { registerReceiver(null, any()) } returns null
            }

            val zone = ZoneId.of("Europe/Rome")
            val morningMs = LocalDateTime.of(2026, 12, 8, 8, 30).atZone(zone).toInstant().toEpochMilli()
            val eventMs = LocalDateTime.of(2026, 12, 8, 17, 0).atZone(zone).toInstant().toEpochMilli()

            val myNotesRepo = mockk<MyNotesRepository>(relaxed = true) {
                coEvery { getTodayEvents(any(), any()) } returns listOf(
                    AmadeusEventEntity(id = 1L, title = "Riunione Lab", eventEpochMillis = eventMs)
                )
            }
            val settingsState = AudioSettingsState(
                aiEngineMode = AiEngineMode.CLOUD_API,
                weatherCity = "Milano",
                weatherLatitude = 45.46,
                weatherLongitude = 9.19,
                dndAutoDisableOnMorning = true,
                dndAutoEnableOnNight = true
            )
            val audioSettingsRepo = mockk<AudioSettingsRepository>(relaxed = true) {
                coEvery { getSnapshot() } returns settingsState
            }
            val weatherClient = OpenMeteoWeatherClient(audioSettingsRepo).apply {
                httpGet = {
                    """{"current":{"temperature_2m":12.0,"weather_code":63},"daily":{"weather_code":[63],"temperature_2m_min":[8.0],"temperature_2m_max":[14.0],"precipitation_probability_max":[80]}}"""
                }
            }
            val mediaCtrl = mockk<MediaAndDeviceController>(relaxed = true) {
                every { setDoNotDisturb(any(), any()) } returns MediaAndDeviceController.ActionOutcome(true, "OK")
            }
            val userProfileRepo = mockk<UserProfileRepository>(relaxed = true) {
                coEvery { getSnapshot() } returns UserProfile("Okabe", "Ricercatore al Future Gadget Lab")
            }
            val chatSessionDao = mockk<ChatSessionDao>(relaxed = true) {
                coEvery { getAllOnce() } returns listOf(ChatSessionEntity(id = "main_session", title = "Oggi", updatedAt = morningMs))
            }
            val conversationDao = mockk<ConversationDao>(relaxed = true) {
                coEvery { getBySessionOnce("main_session") } returns listOf(
                    ConversationMessage(id = 1L, sessionId = "main_session", role = "USER", content = "Ho iniziato a studiare quantum computing!", timestamp = morningMs + 60_000L),
                    ConversationMessage(id = 2L, sessionId = "main_session", role = "ASSISTANT", content = "Ottima scelta.", timestamp = morningMs + 120_000L)
                )
            }
            val patienceCounter = mockk<PatienceCounter>(relaxed = true)
            val memoryOrchestrator = mockk<MemoryOrchestrator>(relaxed = true)
            val geminiBackend = mockk<GeminiApiLlmBackend>(relaxed = true) {
                coEvery { generateJsonCompletion(any(), any(), any(), any()) } returns Result.success(
                    """{"recap":"Giornata produttiva sul quantum computing. Cache ripulita, buonanotte!","proposed_bio_addition":"Sta studiando quantum computing.","rationale":"Interesse emerso oggi"}"""
                )
            }

            val engine = RoutineEngine(
                context = context,
                myNotesRepository = myNotesRepo,
                openMeteoWeatherClient = weatherClient,
                mediaAndDeviceController = mediaCtrl,
                audioSettingsRepository = audioSettingsRepo,
                userProfileRepository = userProfileRepo,
                chatSessionDao = chatSessionDao,
                conversationDao = conversationDao,
                patienceCounter = patienceCounter,
                memoryOrchestrator = memoryOrchestrator,
                geminiApiLlmBackend = geminiBackend
            )

            // 1. Morning brief collects battery + events + Open-Meteo rain/umbrella advice + turns DND off
            val brief = engine.runBuongiorno(settingsOverride = settingsState, zoneId = zone, nowMillis = morningMs)
            assertTrue(brief.dndDisabled)
            assertEquals(92, brief.batteryPercent)
            assertEquals(1, brief.todayEvents.size)
            assertTrue(brief.weatherReport?.umbrellaRecommended == true)
            assertTrue(brief.fallbackSpokenText.contains("ombrello consigliato"))

            // 2. Manual Buonanotte cleans ONLY cacheDir, leaves filesDir intact, and NEVER calls saveProfile automatically
            val localNight = engine.runBuonanotteManual(
                activeSessionId = "main_session", settingsOverride = settingsState,
                zoneId = zone, nowMillis = morningMs + 12 * 3_600_000L
            )
            assertTrue(localNight.profileProposal == null)
            val night = engine.runBuonanotteManual(
                allowCloudRecap = true,
                activeSessionId = "main_session",
                settingsOverride = settingsState,
                zoneId = zone,
                nowMillis = morningMs + 12 * 3_600_000L
            )
            assertFalse("Temporary cache file must be cleaned", tempCacheFile.exists())
            assertTrue("Persistent filesDir data must NEVER be touched", protectedFile.exists())
            assertTrue(night.dndEnabled)
            assertNotNull(night.profileProposal)
            assertTrue(night.profileProposal!!.proposedBioUpdate.contains("quantum computing"))
            coVerify(exactly = 0) { userProfileRepo.saveProfile(any(), any()) }
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}

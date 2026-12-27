package com.amadeus.kurisu.tools

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.BatteryManager
import android.provider.AlarmClock
import android.provider.CalendarContract
import com.amadeus.kurisu.core.audio.AudioSettingsRepository
import com.amadeus.kurisu.core.audio.EchoBufferCoordinator
import com.amadeus.kurisu.core.llm.AiEngineMode
import com.amadeus.kurisu.core.llm.LlmPromptBuilder
import com.amadeus.kurisu.core.notes.MyNotesRepository
import com.amadeus.kurisu.core.tools.AmadeusCallScheduler
import com.amadeus.kurisu.core.tools.EnginePrivacyPolicy
import com.amadeus.kurisu.core.tools.MediaAndDeviceController
import com.amadeus.kurisu.core.tools.NavigationLauncher
import com.amadeus.kurisu.core.tools.OpenMeteoWeatherClient
import com.amadeus.kurisu.core.tools.RoutineManager
import com.amadeus.kurisu.core.tools.ToolCall
import com.amadeus.kurisu.core.tools.ToolRouter
import com.amadeus.kurisu.data.database.dao.ContactDao
import com.amadeus.kurisu.data.database.dao.ConversationDao
import com.amadeus.kurisu.data.database.dao.DocumentDao
import com.amadeus.kurisu.data.database.dao.DossierDao
import com.amadeus.kurisu.telephony.SpamBlacklistRepository
import io.mockk.Runs
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class ToolRouterSimulationTest {

    @Test
    fun testAll23ToolCallsParsingFromJSON() {
        // 1. set_alarm
        val c1 = ToolCall.fromJsonObject(JSONObject().apply {
            put("tool", "set_alarm"); put("hour", 7); put("minute", 30); put("label", "Laboratorio")
        })
        assertTrue(c1 is ToolCall.SetAlarm)
        assertEquals(7, (c1 as ToolCall.SetAlarm).hour)

        // 2. set_timer
        val c2 = ToolCall.fromJsonObject(JSONObject().apply {
            put("tool", "set_timer"); put("seconds", 180); put("label", "Ramen")
        })
        assertTrue(c2 is ToolCall.SetTimer)

        // 3. add_reminder
        val c3 = ToolCall.fromJsonObject(JSONObject().apply {
            put("tool", "add_reminder"); put("text", "Comprare Dr Pepper"); put("datetime_iso", "2026-11-24T10:00:00")
        })
        assertTrue(c3 is ToolCall.AddReminder)

        // 4. add_note_or_list
        val c4 = ToolCall.fromJsonObject(JSONObject().apply {
            put("tool", "add_note_or_list"); put("list_name", "Spesa")
            put("items", JSONArray().apply { put("Ramen"); put("Dr Pepper") })
        })
        assertTrue(c4 is ToolCall.AddNoteOrList)
        assertEquals(2, (c4 as ToolCall.AddNoteOrList).items.size)

        // 5. add_calendar_event
        val c5 = ToolCall.fromJsonObject(JSONObject().apply {
            put("tool", "add_calendar_event"); put("title", "Seminario Neuroscienze"); put("datetime_iso", "2026-11-25T14:00:00")
        })
        assertTrue(c5 is ToolCall.AddCalendarEvent)

        // 6. open_app
        val c6 = ToolCall.fromJsonObject(JSONObject().apply {
            put("tool", "open_app"); put("app_name", "Telegram")
        })
        assertTrue(c6 is ToolCall.OpenApp)

        // 7. search_youtube
        val c7 = ToolCall.fromJsonObject(JSONObject().apply {
            put("tool", "search_youtube"); put("query", "Lismar - Cienes")
        })
        assertTrue(c7 is ToolCall.SearchYouTube)

        // 8. toggle_flashlight
        val c8 = ToolCall.fromJsonObject(JSONObject().apply {
            put("tool", "toggle_flashlight"); put("state", true)
        })
        assertTrue(c8 is ToolCall.ToggleFlashlight)

        // 9. control_device
        val c9 = ToolCall.fromJsonObject(JSONObject().apply {
            put("tool", "control_device"); put("action", "volume"); put("value", "80")
        })
        assertTrue(c9 is ToolCall.ControlDevice)

        // 10. control_media
        val c10 = ToolCall.fromJsonObject(JSONObject().apply {
            put("tool", "control_media"); put("action", "play")
        })
        assertTrue(c10 is ToolCall.ControlMedia)

        // 11. make_call
        val c11 = ToolCall.fromJsonObject(JSONObject().apply {
            put("tool", "make_call"); put("contact_name", "Okabe")
        })
        assertTrue(c11 is ToolCall.MakeCall)

        // 12. send_sms
        val c12 = ToolCall.fromJsonObject(JSONObject().apply {
            put("tool", "send_sms"); put("contact_name", "Daru"); put("message", "Porta il cavo")
        })
        assertTrue(c12 is ToolCall.SendSms)

        // 13. reply_notification
        val c13 = ToolCall.fromJsonObject(JSONObject().apply {
            put("tool", "reply_notification"); put("contact_name", "Maho"); put("app", "WhatsApp"); put("message", "Arrivo subito")
        })
        assertTrue(c13 is ToolCall.ReplyNotification)

        // 14. get_device_status
        val c14 = ToolCall.fromJsonObject(JSONObject().apply {
            put("tool", "get_device_status"); put("info", "battery")
        })
        assertTrue(c14 is ToolCall.GetDeviceStatus)

        // 15. calculate
        val c15 = ToolCall.fromJsonObject(JSONObject().apply {
            put("tool", "calculate"); put("expression", "2 + 2 * 3")
        })
        assertTrue(c15 is ToolCall.Calculate)

        // 16. save_echo_buffer
        val c16 = ToolCall.fromJsonObject(JSONObject().apply {
            put("tool", "save_echo_buffer"); put("instruction", "estrai lista spesa")
        })
        assertTrue(c16 is ToolCall.SaveEchoBuffer)

        // 17. toggle_open_ears
        val c17 = ToolCall.fromJsonObject(JSONObject().apply {
            put("tool", "toggle_open_ears"); put("state", false)
        })
        assertTrue(c17 is ToolCall.ToggleOpenEars)

        // 18. update_dossier
        val c18 = ToolCall.fromJsonObject(JSONObject().apply {
            put("tool", "update_dossier"); put("contact_name", "Gianni"); put("fact", "Parla con Cristina")
            put("relation_target", "Annalisa"); put("relation_type", "fidanzato")
        })
        assertTrue(c18 is ToolCall.UpdateDossier)

        // 19. add_to_blacklist
        val c19 = ToolCall.fromJsonObject(JSONObject().apply {
            put("tool", "add_to_blacklist"); put("phone_number", "+390212345678"); put("reason", "Call center trading")
        })
        assertTrue(c19 is ToolCall.AddToBlacklist)

        // 20. capture_screen_vision
        val c20 = ToolCall.fromJsonObject(JSONObject().apply {
            put("tool", "capture_screen_vision"); put("question", "Guarda la foto")
        })
        assertTrue(c20 is ToolCall.CaptureScreenVision)

        // 21. run_custom_task
        val c21 = ToolCall.fromJsonObject(JSONObject().apply {
            put("tool", "run_custom_task"); put("task_name", "svuota_vasetto_miele")
        })
        assertTrue(c21 is ToolCall.RunCustomTask)

        // 22. forget_last_turn
        val c22 = ToolCall.fromJsonObject(JSONObject().apply {
            put("tool", "forget_last_turn")
        })
        assertEquals(ToolCall.ForgetLastTurn, c22)

        // 23. run_routine
        val c23 = ToolCall.fromJsonObject(JSONObject().apply {
            put("tool", "run_routine"); put("name", "buongiorno")
        })
        assertTrue(c23 is ToolCall.RunRoutine)
        assertEquals("buongiorno", (c23 as ToolCall.RunRoutine).routineName)
    }

    @Test
    fun testEnginePrivacyPolicyBlocksSensitiveOfflineToolsInCloudApiWhileAllowingSafeCommands() = runBlocking {
        val context = mockk<Context>(relaxed = true)
        val spamRepo = mockk<SpamBlacklistRepository>(relaxed = true)
        val contactDao = mockk<ContactDao>(relaxed = true)
        val dossierDao = mockk<DossierDao>(relaxed = true)
        val documentDao = mockk<DocumentDao>(relaxed = true)
        val conversationDao = mockk<ConversationDao>(relaxed = true)
        val routineManager = mockk<RoutineManager>(relaxed = true)
        val echoCoordinator = mockk<EchoBufferCoordinator>(relaxed = true)
        val settingsRepo = mockk<AudioSettingsRepository>(relaxed = true)

        val router = ToolRouter(
            context = context,
            spamBlacklistRepository = spamRepo,
            contactDao = contactDao,
            dossierDao = dossierDao,
            documentDao = documentDao,
            conversationDao = conversationDao,
            routineManager = routineManager,
            echoBufferCoordinator = echoCoordinator,
            audioSettingsRepository = settingsRepo,
            myNotesRepository = mockk(relaxed = true),
            navigationLauncher = NavigationLauncher(context),
            mediaAndDeviceController = MediaAndDeviceController(context),
            openMeteoWeatherClient = OpenMeteoWeatherClient(settingsRepo),
            amadeusCallScheduler = AmadeusCallScheduler(context, settingsRepo)
        )

        val sensitiveTools = listOf(
            ToolCall.UpdateDossier("Gianni", "Fatto privato", "Annalisa", "amico"),
            ToolCall.ReplyNotification("Maho", "WhatsApp", "Ciao"),
            ToolCall.SaveEchoBuffer("salva gli ultimi 90 secondi"),
            ToolCall.ToggleOpenEars(true),
            ToolCall.CaptureScreenVision("Leggi schermo"),
            ToolCall.MakeCall("Okabe"),
            ToolCall.SendSms("Daru", "Messaggio privato")
        )

        for (tool in sensitiveTools) {
            assertFalse("${tool.name} must be blocked in CLOUD_API", EnginePrivacyPolicy.isToolAllowed(tool, AiEngineMode.CLOUD_API))
            assertTrue("${tool.name} must remain allowed in LOCAL_GGUF", EnginePrivacyPolicy.isToolAllowed(tool, AiEngineMode.LOCAL_GGUF))

            val res = router.execute(tool, AiEngineMode.CLOUD_API)
            assertFalse("${tool.name} execution must fail cleanly in CLOUD_API", res.success)
            assertTrue(res.message.contains("disabilitato in modalità Cloud API"))
        }

        // Confirm zero side effects on sensitive DAOs / ambient capture in CLOUD_API
        coVerify(exactly = 0) { dossierDao.insert(any()) }
        coVerify(exactly = 0) { echoCoordinator.freezeAndTranscribe(any(), any()) }
        coVerify(exactly = 0) { settingsRepo.setOpenEarsEnabled(any()) }

        // Safe local commands remain allowed & operational in CLOUD_API
        val safeTools = listOf(
            ToolCall.Calculate("2 + 2 * 3"),
            ToolCall.SetAlarm(7, 30, "Sveglia"),
            ToolCall.SetTimer(180, "Ramen"),
            ToolCall.ToggleFlashlight(true),
            ToolCall.ControlDevice("volume", "60"),
            ToolCall.OpenApp("Calculator"),
            ToolCall.RunRoutine("buongiorno"),
            ToolCall.AddReminder("Studiare", "2026-12-06T09:00:00"),
            ToolCall.AddNoteOrList("Spesa", listOf("Dr Pepper"))
        )

        for (safe in safeTools) {
            assertTrue("${safe.name} must remain allowed in CLOUD_API", EnginePrivacyPolicy.isToolAllowed(safe, AiEngineMode.CLOUD_API))
        }

        val calcResult = router.execute(ToolCall.Calculate("2 + 2 * 3"), AiEngineMode.CLOUD_API)
        assertTrue(calcResult.success)
        assertTrue(calcResult.message.contains("8"))

        router.scheduleClock = { timer, at, label ->
            assertFalse(timer)
            assertTrue(at > System.currentTimeMillis())
            assertEquals("Dr Pepper", label)
            null
        }
        val reminderResult = router.execute(ToolCall.AddReminder("Dr Pepper", java.time.Instant.now().plusSeconds(3600).toString()), AiEngineMode.CLOUD_API)
        assertTrue(reminderResult.success)
    }

    @Test
    fun testCloudPromptSanitizationStripsDossierContactsAndOfflineTools() {
        val rawCtx = LlmPromptBuilder.DynamicContext(
            currentMoodState = "Umore neutro",
            activeDossierContext = "Numero privato di Okabe: +39340000000",
            callModeOverride = "Modalità chiamata"
        )
        val cloudPrompt = LlmPromptBuilder.buildSystemPrompt(rawCtx, AiEngineMode.CLOUD_API)

        assertFalse("Dossier/contacts must NEVER leak to CLOUD_API prompt", cloudPrompt.contains("Numero privato di Okabe"))
        assertFalse(cloudPrompt.contains("\"update_dossier\""))
        assertFalse(cloudPrompt.contains("\"save_echo_buffer\""))
        assertFalse(cloudPrompt.contains("\"reply_notification\""))
        assertTrue("Safe calculator tool must remain documented", cloudPrompt.contains("\"calculate\""))
        assertTrue("Safe timer tool must remain documented", cloudPrompt.contains("\"set_timer\""))
        assertTrue("Privacy-first calendar tool must be documented", cloudPrompt.contains("\"create_calendar_event\""))
        assertTrue("Privacy-first draft_call must be documented", cloudPrompt.contains("\"draft_call\""))
        assertTrue("Anti-backtick instruction must be present", cloudPrompt.contains("backtick"))
    }

    @Test
    fun testCalendar1925TimeParsingIsoDateAndTimeAndLocalDeviceContext() {
        val rome = ZoneId.of("Europe/Rome")
        val now1916 = LocalDateTime.of(2026, 12, 6, 19, 16).atZone(rome).toInstant().toEpochMilli()
        val expected1925 = LocalDateTime.of(2026, 12, 6, 19, 25).atZone(rome).toInstant().toEpochMilli()

        val isoCall = ToolCall.AddCalendarEvent(
            title = "Test Lab",
            datetimeIso = "2026-12-06T19:25:00",
            durationMinutes = 45
        )
        val (isoBegin, isoEnd) = ToolRouter.parseCalendarTimeRangeMillis(isoCall, zoneId = rome, nowMillis = now1916)
        assertEquals(expected1925, isoBegin)
        assertEquals(expected1925 + 45 * 60_000L, isoEnd)

        val splitCall = ToolCall.AddCalendarEvent(
            title = "Controllo Lab",
            date = "06/12/2026",
            time = "19:25"
        )
        val (splitBegin, splitEnd) = ToolRouter.parseCalendarTimeRangeMillis(splitCall, zoneId = rome, nowMillis = now1916)
        assertEquals(expected1925, splitBegin)
        assertEquals(expected1925 + 60 * 60_000L, splitEnd)

        val timeOnlyCall = ToolCall.AddCalendarEvent(title = "Solo Ora", time = "19:25")
        val (timeOnlyBegin, _) = ToolRouter.parseCalendarTimeRangeMillis(timeOnlyCall, zoneId = rome, nowMillis = now1916)
        assertEquals(expected1925, timeOnlyBegin)

        val prompt = LlmPromptBuilder.buildSystemPrompt(
            LlmPromptBuilder.DynamicContext(
                currentDateTimeLocal = "2026-12-06 19:16",
                currentTimezoneId = "Europe/Rome",
                deviceBatteryStatus = "87% (non in carica)"
            ),
            mode = AiEngineMode.CLOUD_API
        )
        assertTrue(prompt.contains("2026-12-06 19:16"))
        assertTrue(prompt.contains("Europe/Rome"))
        assertTrue(prompt.contains("87%"))
    }

    @Test
    fun testNavigateMapsSetTimerBatteryAndPrivacyFirstDraftTools(): Unit = runBlocking {
        val context = mockk<Context>(relaxed = true)
        val batteryManager = mockk<BatteryManager>(relaxed = true) {
            every { getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) } returns 87
        }
        every { context.getSystemService(Context.BATTERY_SERVICE) } returns batteryManager
        every { context.registerReceiver(null, any()) } returns null

        val router = ToolRouter(
            context = context,
            spamBlacklistRepository = mockk(relaxed = true),
            contactDao = mockk(relaxed = true),
            dossierDao = mockk(relaxed = true),
            documentDao = mockk(relaxed = true),
            conversationDao = mockk(relaxed = true),
            routineManager = mockk(relaxed = true),
            echoBufferCoordinator = mockk(relaxed = true),
            audioSettingsRepository = mockk(relaxed = true),
            myNotesRepository = mockk(relaxed = true),
            navigationLauncher = NavigationLauncher(context),
            mediaAndDeviceController = MediaAndDeviceController(context),
            openMeteoWeatherClient = OpenMeteoWeatherClient(mockk(relaxed = true)),
            amadeusCallScheduler = AmadeusCallScheduler(context, mockk(relaxed = true))
        )

        val recordedIntents = mutableListOf<Pair<String, Intent>>()
        router.intentFactory = { action, _ ->
            val intent = mockk<Intent>(relaxed = true)
            recordedIntents.add(action to intent)
            intent
        }

        mockkStatic(Uri::class)
        try {
            every { Uri.encode(any()) } answers { firstArg<String>().replace(" ", "%20") }
            every { Uri.parse(any()) } answers { mockk(relaxed = true) }

            // 1. get_device_status reads real 87% battery
            val batRes = router.execute(ToolCall.GetDeviceStatus("battery"), AiEngineMode.CLOUD_API)
            assertTrue(batRes.success)
            assertTrue(batRes.message.contains("87%"))
            assertEquals(87, batRes.data)

            val now = System.currentTimeMillis()
            var deadline = 0L
            router.scheduleClock = { timer, at, label ->
                assertTrue(timer)
                assertEquals("Tè", label)
                deadline = at
                null
            }
            val timerRes = router.execute(ToolCall.SetTimer(60, "Tè"), AiEngineMode.CLOUD_API)
            assertTrue(timerRes.success)
            assertTrue(deadline in (now + 60000L)..(System.currentTimeMillis() + 60000L))
            router.scheduleClock = { _, _, _ -> "Permesso mancante" }
            assertFalse(router.execute(ToolCall.SetAlarm(7, 0, "Test"), AiEngineMode.CLOUD_API).success)
            assertTrue(recordedIntents.none { it.first == AlarmClock.ACTION_SET_TIMER || it.first == AlarmClock.ACTION_SET_ALARM })

            val calRes = router.execute(
                ToolCall.AddCalendarEvent(title = "SERN Brief", datetimeIso = "2026-12-06T19:25"),
                AiEngineMode.CLOUD_API
            )
            assertTrue(calRes.success)
            assertTrue(calRes.message.contains("calendario interno"))
            assertTrue(recordedIntents.none { it.first == Intent.ACTION_INSERT })

            // 4. navigate_maps falls back from Google Maps package to generic/web if ActivityNotFoundException
            var mapsCalls = 0
            every { context.startActivity(any()) } answers {
                mapsCalls++
                if (mapsCalls == 1) throw ActivityNotFoundException("no maps pkg")
            }
            val mapsRes = router.execute(ToolCall.NavigateMaps("Akihabara"), AiEngineMode.CLOUD_API)
            assertTrue(mapsRes.success)
            assertEquals(2, mapsCalls)
            verify { Uri.parse("geo:0,0?q=Akihabara") }
            verify { recordedIntents.first { it.first == Intent.ACTION_VIEW }.second.setPackage("com.google.android.apps.maps") }

            // 5. Privacy-first drafts (Dialer, SMS, Email, WhatsApp) work in CLOUD_API without CALL_PHONE/SEND_SMS
            every { context.startActivity(any()) } just Runs
            val callDraft = router.execute(ToolCall.DraftCall("+39000111222"), AiEngineMode.CLOUD_API)
            val smsDraft = router.execute(ToolCall.DraftSms("+39000111222", "Ciao"), AiEngineMode.CLOUD_API)
            val mailDraft = router.execute(ToolCall.DraftEmail("okabe@lab.jp", "D-Mail", "Test"), AiEngineMode.CLOUD_API)
            val waDraft = router.execute(ToolCall.DraftWhatsapp("+39000111222", "El Psy Kongroo"), AiEngineMode.CLOUD_API)
            assertTrue(callDraft.success && smsDraft.success && mailDraft.success && waDraft.success)
            verify { Uri.parse(match<String> { it.startsWith("tel:") }) }
            verify { Uri.parse(match<String> { it.startsWith("smsto:") }) }
            verify { Uri.parse(match<String> { it.startsWith("mailto:") }) }
            verify { Uri.parse(match<String> { it.startsWith("https://wa.me/") }) }
            assertTrue(recordedIntents.any { it.first == Intent.ACTION_DIAL })
            assertTrue(recordedIntents.none { it.first == Intent.ACTION_CALL })

            // 6. Wi-Fi and Bluetooth panels are strictly disallowed
            val wifiRes = router.execute(ToolCall.ControlDevice("wifi_panel", ""), AiEngineMode.CLOUD_API)
            val btRes = router.execute(ToolCall.ControlDevice("bluetooth_panel", ""), AiEngineMode.CLOUD_API)
            assertFalse(wifiRes.success)
            assertFalse(btRes.success)
        } finally {
            unmockkStatic(Uri::class)
        }
    }
}

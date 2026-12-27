package com.amadeus.kurisu.tools

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.amadeus.kurisu.core.audio.AudioSettingsRepository
import com.amadeus.kurisu.core.notes.MyNotesRepository
import com.amadeus.kurisu.core.tools.AmadeusCallScheduler
import com.amadeus.kurisu.data.database.entities.AmadeusEventEntity
import com.amadeus.kurisu.receiver.AmadeusCallAlarmReceiver
import com.amadeus.kurisu.telephony.RealCallMonitor
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.random.Random

class AmadeusCallSchedulerTest {

    @Test
    fun testRandomizedCallWindowBetween1And10MinutesAfterWorkEnd() {
        val zone = ZoneId.of("Europe/Rome")
        val workEnd1800 = LocalDateTime.of(2026, 12, 8, 18, 0).atZone(zone).toInstant().toEpochMilli()
        val dentist1930 = LocalDateTime.of(2026, 12, 8, 19, 30).atZone(zone).toInstant().toEpochMilli()

        val event = AmadeusEventEntity(
            id = 42L,
            title = "Dentista",
            eventEpochMillis = dentist1930,
            callReminderEnabled = true,
            callWindowStartEpochMillis = workEnd1800,
            callRandomMinMinutes = 1,
            callRandomMaxMinutes = 10
        )

        val offsets = (0..30).map { seed ->
            val callMs = requireNotNull(AmadeusCallScheduler.computeScheduledCallMillis(
                event, random = Random(seed), nowMillis = workEnd1800
            ))
            ((callMs - workEnd1800) / 60_000L).toInt()
        }

        assertTrue("All randomized offsets must fall inside [1..10] min: $offsets", offsets.all { it in 1..10 })
        assertTrue("Multiple offsets should occur across seeds", offsets.distinct().size > 3)
    }

    @Test
    fun testDefault15MinuteLeadAndExactFallbackBehavior() {
        val now = 1_765_000_000_000L
        val meeting = now + 60 * 60_000L
        val event = AmadeusEventEntity(
            id = 7L,
            title = "Briefing SERN",
            eventEpochMillis = meeting,
            callReminderEnabled = true
        )

        val scheduledLead = requireNotNull(AmadeusCallScheduler.computeScheduledCallMillis(event, nowMillis = now))
        assertEquals(meeting - 15 * 60_000L, scheduledLead)

        val context = mockk<Context>(relaxed = true)
        val settingsRepo = mockk<AudioSettingsRepository>(relaxed = true)
        val scheduler = AmadeusCallScheduler(context, settingsRepo)
        scheduler.nowProvider = { now }
        scheduler.pendingIntentFactory = { _, _, _, _ -> mockk(relaxed = true) }

        val recorded = mutableListOf<Pair<Boolean, Long>>()
        scheduler.alarmSetter = { exact, trigger, _ ->
            recorded.add(exact to trigger)
        }
        scheduler.exactAlarmCapabilityChecker = { true }
        scheduler.scheduleEventCall(event, triggerAtMillisOverride = scheduledLead)

        scheduler.exactAlarmCapabilityChecker = { false }
        scheduler.scheduleEventCall(event, triggerAtMillisOverride = scheduledLead + 5_000L)

        assertEquals(2, recorded.size)
        assertTrue(recorded[0].first)
        assertEquals(scheduledLead, recorded[0].second)
        assertFalse(recorded[1].first)
        assertEquals(scheduledLead + 5_000L, recorded[1].second)
    }

    @Test
    fun testAlarmReceiverNeverInterruptsRealCallAndDefersBy3Minutes() = kotlinx.coroutines.runBlocking {
        val context = mockk<Context>(relaxed = true)
        val intent = mockk<Intent>(relaxed = true) {
            every { action } returns AmadeusCallScheduler.ACTION_AMADEUS_CALL_ALARM
            every { getLongExtra(AmadeusCallScheduler.EXTRA_EVENT_ID, -1L) } returns AmadeusCallScheduler.TEST_SIMULATED_EVENT_ID
            every { getStringExtra(AmadeusCallScheduler.EXTRA_EVENT_TITLE) } returns "Dentista"
            every { getStringExtra(AmadeusCallScheduler.EXTRA_EVENT_NOTES) } returns "Via Torino 12"
            every { getLongExtra(AmadeusCallScheduler.EXTRA_EVENT_EPOCH_MILLIS, any()) } returns 1_765_003_600_000L
        }

        val realCallFlow = MutableStateFlow<RealCallMonitor.CallState>(RealCallMonitor.CallState.Active)
        val monitor = mockk<RealCallMonitor>(relaxed = true) {
            every { callState } returns realCallFlow
        }
        val scheduler = mockk<AmadeusCallScheduler>(relaxed = true) {
            every { rescheduleInThreeMinutes(any(), any(), any(), any(), any()) } returns 1_765_000_180_000L
        }
        val notesRepo = mockk<MyNotesRepository>(relaxed = true)

        var notifPosted = false
        val receiver = AmadeusCallAlarmReceiver().apply {
            realCallMonitor = monitor
            callScheduler = scheduler
            myNotesRepository = notesRepo
            nowProvider = { 1_765_000_000_000L }
            notificationPoster = { _, _, _, _, _, _ -> notifPosted = true }
        }

        // 1. Real call Active -> must NEVER show notification and MUST defer +3 min
        receiver.handleAlarmReceive(context, intent)
        assertFalse("Must NOT interrupt an Active real call", notifPosted)
        verify(exactly = 1) {
            scheduler.rescheduleInThreeMinutes(AmadeusCallScheduler.TEST_SIMULATED_EVENT_ID, "Dentista", "Via Torino 12", 1_765_003_600_000L, 1_765_000_000_000L)
        }

        // 2. Real call Ringing -> also must defer +3 min
        realCallFlow.value = RealCallMonitor.CallState.Ringing("+39000111222")
        receiver.handleAlarmReceive(context, intent)
        assertFalse("Must NOT interrupt a Ringing real call", notifPosted)
        verify(exactly = 2) {
            scheduler.rescheduleInThreeMinutes(AmadeusCallScheduler.TEST_SIMULATED_EVENT_ID, "Dentista", "Via Torino 12", 1_765_003_600_000L, 1_765_000_000_000L)
        }

        // 3. Real call Idle -> posts FullScreenIntent notification cleanly
        realCallFlow.value = RealCallMonitor.CallState.Idle
        receiver.handleAlarmReceive(context, intent)
        assertTrue("When Idle, Amadeus Calling notification must be surfaced", notifPosted)
    }

    @Test
    fun staleRemindersAreSuppressed() = kotlinx.coroutines.runBlocking {
        val ctx = mockk<Context>(relaxed = true)
        val intent = mockk<Intent>(relaxed = true) {
            every { action } returns AmadeusCallScheduler.ACTION_AMADEUS_CALL_ALARM
            every { getLongExtra(AmadeusCallScheduler.EXTRA_EVENT_ID, any()) } returns 1L
            every { getLongExtra(AmadeusCallScheduler.EXTRA_EVENT_EPOCH_MILLIS, any()) } returns 2000L
        }
        val repo = mockk<MyNotesRepository>()
        val monitor = mockk<RealCallMonitor> {
            every { callState } returns MutableStateFlow<RealCallMonitor.CallState>(RealCallMonitor.CallState.Idle)
        }
        val posts = mutableListOf<String>()
        val receiver = AmadeusCallAlarmReceiver().apply {
            nowProvider = { 1000L }
            myNotesRepository = repo
            realCallMonitor = monitor
            notificationPoster = { _, _, _, title, _, _ -> posts.add(title) }
        }
        val event = AmadeusEventEntity(id = 1, title = "Revised", eventEpochMillis = 2000,
            callReminderEnabled = true, scheduledCallEpochMillis = 999)
        for (row in listOf(null, event.copy(isCompleted = true), event.copy(callNotified = true),
            event.copy(callReminderEnabled = false), event.copy(scheduledCallEpochMillis = null),
            event.copy(scheduledCallEpochMillis = 1500), event.copy(eventEpochMillis = 3000), event)) {
            io.mockk.coEvery { repo.getEventById(1L) } returns row
            receiver.handleAlarmReceive(ctx, intent)
        }
        assertEquals(listOf("Revised"), posts)
    }

    @Test
    fun strictDateAndTime() {
        val date = com.amadeus.kurisu.ui.screens.notes.eventDateFormat
        val time = com.amadeus.kurisu.ui.screens.notes.eventTimeFormat
        assertTrue(runCatching { java.time.LocalDate.parse("31/02/2027", date) }.isFailure)
        assertTrue(runCatching { java.time.LocalTime.parse("24:00", time) }.isFailure)
        assertEquals(29, java.time.LocalDate.parse("29/02/2028", date).dayOfMonth)
        assertEquals(9, java.time.LocalTime.parse("9:30", time).hour)
    }

    @Test
    fun onlyFutureSlotsStrictlyBeforeEventAreAllowed() {
        val event = AmadeusEventEntity(title = "Test", eventEpochMillis = 300_000L,
            callReminderEnabled = true, callWindowStartEpochMillis = 0L)
        repeat(30) {
            assertEquals(240_000L, AmadeusCallScheduler.computeScheduledCallMillis(
                event, Random(it), nowMillis = 180_000L))
        }
        assertTrue(AmadeusCallScheduler.computeScheduledCallMillis(event, nowMillis = 240_000L) == null)
        assertTrue(AmadeusCallScheduler.computeScheduledCallMillis(
            event.copy(callWindowStartEpochMillis = null), nowMillis = 299_000L) == null)
    }

    @Test
    fun failedRegistrationCannotReportSuccess() {
        val scheduler = AmadeusCallScheduler(mockk(relaxed = true), mockk(relaxed = true))
        scheduler.nowProvider = { 0L }
        scheduler.pendingIntentFactory = { _, _, _, _ -> mockk(relaxed = true) }
        scheduler.exactAlarmCapabilityChecker = { true }
        val attempts = mutableListOf<Boolean>()
        scheduler.alarmSetter = { exact, _, _ ->
            attempts.add(exact)
            throw SecurityException()
        }
        val event = AmadeusEventEntity(title = "Test", eventEpochMillis = 300_000L, callReminderEnabled = true)
        assertTrue(scheduler.scheduleEventCall(event) == null)
        assertEquals(listOf(true, false), attempts)
        assertTrue(scheduler.rescheduleInThreeMinutes(1L, "", "", 180_000L, 0L) == null)
        assertEquals(2, attempts.size)
    }

    @Test
    fun ringtoneSurvivesFailedImport() = kotlinx.coroutines.runBlocking {
        val dir = java.nio.file.Files.createTempDirectory("ringtone").toFile()
        try {
            val old = java.io.File(dir, "kurisu_ringtone_old.mp3").apply { writeText("old") }
            for (bytes in listOf("", "new")) {
                val result = runCatching {
                    AmadeusCallScheduler.replaceRingtone(dir, "mp3", { bytes.byteInputStream() }) {
                        error("DataStore unavailable")
                    }
                }
                assertTrue(result.isFailure)
                assertEquals("old", old.readText())
                assertEquals(1, dir.listFiles()!!.size)
            }
            val saved = AmadeusCallScheduler.replaceRingtone(dir, "mp3", { "new".byteInputStream() }) {
                assertTrue(old.exists())
            }
            assertEquals("new", saved.readText())
            assertFalse(old.exists())
        } finally {
            dir.deleteRecursively()
        }
    }
}

package com.amadeus.kurisu.ui

import android.content.Context
import android.media.AudioManager
import com.amadeus.kurisu.assets.AssetRepository
import com.amadeus.kurisu.core.audio.AudioPipelineEvent
import com.amadeus.kurisu.core.audio.AudioPipelineManager
import com.amadeus.kurisu.core.audio.AudioSettingsRepository
import com.amadeus.kurisu.core.audio.AudioSettingsState
import com.amadeus.kurisu.core.audio.CaptureMode
import com.amadeus.kurisu.core.audio.EchoBufferCoordinator
import com.amadeus.kurisu.core.audio.OnnxVoiceEntry
import com.amadeus.kurisu.core.audio.OnnxVoiceLibraryManager
import com.amadeus.kurisu.core.audio.TtsEngine
import com.amadeus.kurisu.core.llm.AiEngineMode
import com.amadeus.kurisu.core.llm.KurisuMood
import com.amadeus.kurisu.core.llm.KurisuPose
import com.amadeus.kurisu.core.llm.LlmBackend
import com.amadeus.kurisu.core.llm.LlmTurnInput
import com.amadeus.kurisu.core.llm.UserProfile
import com.amadeus.kurisu.core.llm.UserProfileRepository
import com.amadeus.kurisu.core.memory.MemoryOrchestrator
import com.amadeus.kurisu.core.memory.MemoryStats
import com.amadeus.kurisu.core.memory.MemoryTier
import com.amadeus.kurisu.core.mood.KurisuVisualState
import com.amadeus.kurisu.core.mood.PatienceCounter
import com.amadeus.kurisu.core.notes.MyNotesRepository
import com.amadeus.kurisu.core.security.ApiKeyManager
import com.amadeus.kurisu.core.tools.AmadeusCallScheduler
import com.amadeus.kurisu.core.tools.ToolCall
import com.amadeus.kurisu.core.tools.ToolRouter
import com.amadeus.kurisu.data.database.dao.ChatSessionDao
import com.amadeus.kurisu.data.database.dao.ConversationDao
import com.amadeus.kurisu.data.database.entities.ChatSessionEntity
import com.amadeus.kurisu.data.database.entities.ConversationMessage
import com.amadeus.kurisu.telephony.RealCallMonitor
import com.amadeus.kurisu.ui.screens.main.MainViewModel
import com.amadeus.kurisu.ui.screens.main.UiState
import com.amadeus.kurisu.ui.screens.splash.ConnectionPhase
import io.mockk.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModelEndToEndTest {

    private val testDispatcher = StandardTestDispatcher()

    private lateinit var context: Context
    private lateinit var memoryOrchestrator: MemoryOrchestrator
    private lateinit var assetRepository: AssetRepository
    private lateinit var realCallMonitor: RealCallMonitor
    private lateinit var audioManager: AudioManager
    private lateinit var llmBackend: LlmBackend
    private lateinit var toolRouter: ToolRouter
    private lateinit var patienceCounter: PatienceCounter
    private lateinit var ttsEngine: TtsEngine
    private lateinit var audioPipelineManager: AudioPipelineManager
    private lateinit var echoBufferCoordinator: EchoBufferCoordinator
    private lateinit var audioSettingsRepository: AudioSettingsRepository
    private lateinit var conversationDao: ConversationDao
    private lateinit var apiKeyManager: ApiKeyManager
    private lateinit var userProfileRepository: UserProfileRepository
    private lateinit var chatSessionDao: ChatSessionDao
    private lateinit var onnxVoiceLibraryManager: OnnxVoiceLibraryManager
    private lateinit var myNotesRepository: MyNotesRepository
    private lateinit var amadeusCallScheduler: AmadeusCallScheduler

    private val callStateFlow = MutableStateFlow<RealCallMonitor.CallState>(RealCallMonitor.CallState.Idle)
    private val ttsAmpFlow = MutableStateFlow(0f)
    private val ttsSpeakingFlow = MutableStateFlow(false)
    private val micAmpFlow = MutableStateFlow(0f)
    private val captureModeFlow = MutableStateFlow(CaptureMode.IDLE)
    private val pipelineEventsFlow = MutableSharedFlow<AudioPipelineEvent>(extraBufferCapacity = 8)
    private val echoEventsFlow = MutableSharedFlow<EchoBufferCoordinator.EchoEvent>(extraBufferCapacity = 8)
    private val settingsFlow = MutableStateFlow(AudioSettingsState(aiEngineMode = AiEngineMode.CLOUD_API))
    private val patienceFlow = MutableStateFlow(75)
    private val userProfileFlow = MutableStateFlow(UserProfile())
    private val chatSessionsFlow = MutableStateFlow<List<ChatSessionEntity>>(emptyList())
    private val onnxVoicesFlow = MutableStateFlow<List<OnnxVoiceEntry>>(emptyList())

    private val memoryStatsFlow = MutableStateFlow(
        MemoryStats(
            loadedModules = emptySet(),
            currentRamUsageMB = 140L,
            peakRamUsageMB = 140L,
            availableRamMB = 5000L,
            thermalStatus = 0,
            thermalOk = true,
            batteryLevel = 88,
            isBatteryLow = false,
            currentTier = MemoryTier.STANDBY,
            isLlmLoaded = false,
            isMmprojLoaded = false
        )
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)

        context = mockk(relaxed = true)
        memoryOrchestrator = mockk(relaxed = true) {
            every { memoryStats } returns memoryStatsFlow
        }
        assetRepository = mockk(relaxed = true) {
            every { getRandomFarewellText() } returns "Oh, ti stanno chiamando. Ti lascio rispondere, parliamo dopo."
        }
        realCallMonitor = mockk(relaxed = true) {
            every { callState } returns callStateFlow
        }
        audioManager = mockk(relaxed = true) {
            every { ringerMode } returns AudioManager.RINGER_MODE_NORMAL
        }
        llmBackend = mockk(relaxed = true) {
            every { mode } returns AiEngineMode.CLOUD_API
        }
        toolRouter = mockk(relaxed = true) {
            coEvery { execute(any(), any()) } returns ToolRouter.ExecutionResult("ok", true, "Fatto")
            coEvery { execute(any()) } returns ToolRouter.ExecutionResult("ok", true, "Fatto")
        }
        patienceCounter = mockk(relaxed = true) {
            every { patienceFlow } returns this@MainViewModelEndToEndTest.patienceFlow
            coEvery { processUserMessage(any()) } returns 8
            coEvery { getPatience() } returns 83
            coEvery { getMoodStatePromptDescription() } returns "Livello di pazienza ottimo (83/100)."
        }
        ttsEngine = mockk(relaxed = true) {
            every { pcmAmplitude } returns ttsAmpFlow
            every { isSpeaking } returns ttsSpeakingFlow
            every { activeVoiceName } returns MutableStateFlow("Android TTS (it-IT)")
            every { beginNewSession() } returns 1
        }
        audioPipelineManager = mockk(relaxed = true) {
            every { micAmplitude } returns micAmpFlow
            every { captureMode } returns captureModeFlow
            every { isMuted } returns MutableStateFlow(false)
            every { lastSpeakerName } returns MutableStateFlow(null)
            every { events } returns pipelineEventsFlow
            every { hasRecordPermission() } returns true
        }
        echoBufferCoordinator = mockk(relaxed = true) {
            every { echoEvents } returns echoEventsFlow
        }
        audioSettingsRepository = mockk(relaxed = true) {
            every { settingsFlow } returns this@MainViewModelEndToEndTest.settingsFlow
        }
        conversationDao = mockk(relaxed = true) {
            coEvery { insert(any()) } returns 1L
            every { getBySession(any()) } returns flowOf(emptyList())
            coEvery { getBySessionOnce(any()) } returns emptyList()
        }
        apiKeyManager = mockk(relaxed = true) {
            every { hasApiKey() } returns false
            every { getMaskedPreview() } returns ""
        }
        userProfileRepository = mockk(relaxed = true) {
            every { profileFlow } returns this@MainViewModelEndToEndTest.userProfileFlow
        }
        chatSessionDao = mockk(relaxed = true) {
            every { observeAll() } returns this@MainViewModelEndToEndTest.chatSessionsFlow
            coEvery { getAllOnce() } returns emptyList()
            coEvery { getById(any()) } returns null
        }
        onnxVoiceLibraryManager = mockk(relaxed = true) {
            every { voices } returns this@MainViewModelEndToEndTest.onnxVoicesFlow
            every { hasSharedEspeak } returns MutableStateFlow(false)
        }
        myNotesRepository = mockk(relaxed = true) {
            every { shoppingItems } returns MutableStateFlow(emptyList())
            every { events } returns MutableStateFlow(emptyList())
            every { quickNotes } returns MutableStateFlow(emptyList())
        }
        amadeusCallScheduler = mockk(relaxed = true)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(): MainViewModel {
        return MainViewModel(
            context = context,
            memoryOrchestrator = memoryOrchestrator,
            assetRepository = assetRepository,
            realCallMonitor = realCallMonitor,
            audioManager = audioManager,
            llmBackend = llmBackend,
            toolRouter = toolRouter,
            patienceCounter = patienceCounter,
            ttsEngine = ttsEngine,
            audioPipelineManager = audioPipelineManager,
            echoBufferCoordinator = echoBufferCoordinator,
            audioSettingsRepository = audioSettingsRepository,
            conversationDao = conversationDao,
            apiKeyManager = apiKeyManager,
            userProfileRepository = userProfileRepository,
            chatSessionDao = chatSessionDao,
            onnxVoiceLibraryManager = onnxVoiceLibraryManager,
            myNotesRepository = myNotesRepository,
            amadeusCallScheduler = amadeusCallScheduler,
            routines = mockk(relaxed = true)
        )
    }

    @Test
    fun testEndToEndConversationStreamsSentencesAndExecutesTool() = runTest(testDispatcher) {
        val tokens = flowOf(
            "[POSE:CROSSED][MOOD:WINK] ",
            "{\"tool\": \"set_timer\", \"seconds\": 180, \"label\": \"Ramen\"} ",
            "Timer impostato su tre minuti esatti. ",
            "Non bruciare il laboratorio!"
        )
        every { llmBackend.generateStreaming(any<LlmTurnInput>()) } returns tokens

        val vm = createViewModel()
        vm.submitUserMessage("Metti un timer di 3 minuti per il ramen")
        advanceUntilIdle()

        assertEquals(KurisuPose.CROSSED, vm.currentPose.value)
        assertEquals("WINK", vm.currentMood.value)
        assertEquals(83, vm.patience.value)
        assertEquals("Timer impostato su tre minuti esatti. Non bruciare il laboratorio!", vm.currentSubtitle.value)

        coVerify(exactly = 1) {
            toolRouter.execute(match { it is ToolCall.SetTimer && it.seconds == 180 }, AiEngineMode.CLOUD_API)
        }

        verify(atLeast = 1) { ttsEngine.armPlaybackGate(1, any()) }
        coVerify(exactly = 1) { ttsEngine.enqueueSentence("Timer impostato su tre minuti esatti.", 1) }
        coVerify(exactly = 1) { ttsEngine.enqueueSentence("Non bruciare il laboratorio!", 1) }
        coVerify(atLeast = 2) { conversationDao.insert(any()) }
    }

    @Test
    fun testThinkingShowsProgressiveSubtitlesAndExitsCleanlyOnBackendException() = runTest(testDispatcher) {
        every { llmBackend.generateStreaming(any<LlmTurnInput>()) } returns flow {
            delay(500L) // Crosses 400ms threshold into THINKING
            throw IllegalStateException("Connessione Gemini non disponibile")
        }

        val vm = createViewModel()
        vm.submitUserMessage("Ciao Kurisu")
        advanceTimeBy(450L)
        runCurrent()

        assertEquals(KurisuVisualState.THINKING, vm.visualState.value)
        assertEquals("Elaborazione...", vm.currentSubtitle.value)

        advanceUntilIdle()

        // Must exit THINKING immediately -> IDLE with exact diagnostic reason
        assertEquals(KurisuVisualState.IDLE, vm.visualState.value)
        assertEquals(UiState.Idle, vm.uiState.value)
        assertTrue(vm.currentSubtitle.value.contains("Connessione Gemini non disponibile"))
    }

    @Test
    fun testThinkingWatchdogTimeoutExitsToIdleWithDiagnosticSubtitle() = runTest(testDispatcher) {
        every { llmBackend.generateStreaming(any<LlmTurnInput>()) } returns flow {
            delay(10_000L)
            emit("[POSE:FRONT][MOOD:NEUTRAL] Troppo tardi.")
        }

        val vm = createViewModel().apply {
            turnWatchdogTimeoutMs = 1_200L
        }
        vm.submitUserMessage("Test watchdog")
        advanceTimeBy(500L)
        runCurrent()
        assertEquals(KurisuVisualState.THINKING, vm.visualState.value)

        advanceTimeBy(1_000L)
        advanceUntilIdle()

        assertEquals(KurisuVisualState.IDLE, vm.visualState.value)
        assertEquals(UiState.Idle, vm.uiState.value)
        assertTrue(vm.currentSubtitle.value.contains("Timeout backend"))
    }

    @Test
    fun testEmptySttAndEmptyLlmAlwaysExitThinkingToIdle() = runTest(testDispatcher) {
        every { llmBackend.generateStreaming(any<LlmTurnInput>()) } returns flowOf()

        val vm = createViewModel()
        advanceUntilIdle()

        // 1. Empty LLM output
        vm.submitUserMessage("Messaggio test")
        advanceUntilIdle()
        assertEquals(KurisuVisualState.IDLE, vm.visualState.value)
        assertEquals(UiState.Idle, vm.uiState.value)
        assertEquals("Nessuna risposta ricevuta dal backend.", vm.currentSubtitle.value)

        // 2. Empty STT after user stops listening -> must exit THINKING/Processing cleanly
        vm.setUiState(UiState.Processing)
        vm.visualStateMachine.onThinkingImmediate()
        assertEquals(KurisuVisualState.THINKING, vm.visualState.value)

        pipelineEventsFlow.emit(AudioPipelineEvent.CaptureCompletedEmpty("Nessuna frase riconosciuta."))
        advanceUntilIdle()

        assertEquals(KurisuVisualState.IDLE, vm.visualState.value)
        assertEquals(UiState.Idle, vm.uiState.value)
        assertEquals("Nessuna frase riconosciuta.", vm.currentSubtitle.value)
    }

    @Test
    fun testTapToInterruptStopsTtsImmediatelyAndReopensListening() = runTest(testDispatcher) {
        val vm = createViewModel()
        advanceUntilIdle()

        vm.setUiState(UiState.Speaking("Sto spiegando la fisica..."))
        vm.setSubtitle("Sto spiegando la fisica...")
        vm.updateAmplitude(0.75f)

        vm.onTapToInterrupt()
        advanceUntilIdle()

        verify(atLeast = 1) { ttsEngine.stopImmediately() }
        coVerify(exactly = 1) { audioPipelineManager.tapToInterrupt(reopenMic = true) }
        assertEquals("", vm.currentSubtitle.value)
        assertEquals(0f, vm.pcmAmplitude.value, 0.001f)
        assertTrue(vm.uiState.value is UiState.Listening)
        assertEquals(KurisuVisualState.LISTENING, vm.visualState.value)
    }

    @Test
    fun testIncomingRealCallPlaysFarewellInNormalModeAndCutsOnOffhook() = runTest(testDispatcher) {
        val vm = createViewModel()
        advanceUntilIdle()

        callStateFlow.value = RealCallMonitor.CallState.Ringing("+393401112233")
        advanceUntilIdle()

        assertTrue(vm.isRealCallIncoming.value)
        assertEquals("CURIOUS", vm.currentMood.value)
        assertEquals(KurisuVisualState.REACTING, vm.visualState.value)
        verify(atLeast = 1) { audioPipelineManager.onRealCallRinging() }
        verify(atLeast = 1) { ttsEngine.stopImmediately() }
        verify(exactly = 1) { ttsEngine.playFarewellClipFast(any()) }

        callStateFlow.value = RealCallMonitor.CallState.Active
        advanceUntilIdle()

        assertFalse(vm.isRealCallIncoming.value)
        verify(exactly = 1) { audioPipelineManager.onRealCallOffhook() }

        callStateFlow.value = RealCallMonitor.CallState.Idle
        advanceUntilIdle()

        verify(atLeast = 1) { audioPipelineManager.onRealCallEnded() }
        assertEquals("NEUTRAL", vm.currentMood.value)
        assertEquals(KurisuVisualState.IDLE, vm.visualState.value)
    }

    @Test
    fun testConnectionLifecycleAndReactionDelayPersistence() = runTest(testDispatcher) {
        val vm = createViewModel()
        advanceUntilIdle()

        assertEquals(ConnectionPhase.INTRO, vm.connectionPhase.value)
        vm.onConnectionIntroComplete()
        assertEquals(ConnectionPhase.READY, vm.connectionPhase.value)

        vm.connectToKurisu()
        assertEquals(ConnectionPhase.CONNECTING, vm.connectionPhase.value)
        advanceUntilIdle()
        assertEquals(ConnectionPhase.CONNECTED, vm.connectionPhase.value)

        vm.disconnectLiveSession()
        assertEquals(ConnectionPhase.DISCONNECTED, vm.connectionPhase.value)
        assertEquals(KurisuVisualState.IDLE, vm.visualState.value)

        vm.setReactionDelayMs(1500L)
        advanceUntilIdle()
        coVerify(exactly = 1) { audioSettingsRepository.setReactionDelayMs(1500L) }
    }

    @Test
    fun testIncomingRealCallSuppressesVocalFarewellInSilentMode() = runTest(testDispatcher) {
        settingsFlow.value = AudioSettingsState(silentModeEnabled = true)
        val vm = createViewModel()
        advanceUntilIdle()

        callStateFlow.value = RealCallMonitor.CallState.Ringing("+3902000000")
        advanceUntilIdle()

        verify(exactly = 0) { ttsEngine.playFarewellClipFast(any()) }
        assertTrue(vm.isRealCallIncoming.value)
    }

    @Test
    fun testQuickControlsToggleSilentModeAndBlockOfflineModesInCloudApi() = runTest(testDispatcher) {
        val vm = createViewModel()
        advanceUntilIdle()

        vm.toggleSilentMode()
        vm.toggleWakeWord()
        vm.toggleOpenEars()
        advanceUntilIdle()

        coVerify(exactly = 1) { audioPipelineManager.setSilentModeEnabled(true) }
        coVerify(exactly = 0) { audioPipelineManager.setWakeWordEnabled(any()) }
        coVerify(exactly = 0) { audioPipelineManager.setOpenEarsEnabled(any()) }

        // Switching to LOCAL_GGUF allows local toggles
        settingsFlow.value = AudioSettingsState(aiEngineMode = AiEngineMode.LOCAL_GGUF)
        advanceUntilIdle()

        vm.toggleWakeWord()
        vm.toggleOpenEars()
        advanceUntilIdle()

        coVerify(exactly = 1) { audioPipelineManager.setWakeWordEnabled(true) }
        coVerify(exactly = 1) { audioPipelineManager.setOpenEarsEnabled(true) }
    }

    @Test
    fun testMacroFastPathConsumesZeroLlmTokensAndZeroActionSandboxBlocksTools() = runTest(testDispatcher) {
        val vm = createViewModel()
        advanceUntilIdle()

        // 1. Macro Fast-Path arithmetic calculation consumes zero LLM calls
        vm.submitUserMessage("Calcola 7 * 6")
        advanceUntilIdle()
        verify(exactly = 0) { llmBackend.generateStreaming(any<LlmTurnInput>()) }
        assertTrue(vm.currentSubtitle.value.contains("42"))

        // 2. Zero-Action Sandbox prevents ToolRouter execution even if LLM returns JSON tool
        settingsFlow.value = AudioSettingsState(
            aiEngineMode = AiEngineMode.CLOUD_API,
            zeroActionSandboxEnabled = true
        )
        advanceUntilIdle()

        val tokens = flowOf(
            "[POSE:FRONT][MOOD:NEUTRAL] ",
            "{\"tool\": \"set_timer\", \"seconds\": 60, \"label\": \"Test\"} ",
            "Solo testo in sandbox."
        )
        every { llmBackend.generateStreaming(any<LlmTurnInput>()) } returns tokens
        vm.submitUserMessage("Metti timer 1 minuto")
        advanceUntilIdle()

        coVerify(exactly = 0) { toolRouter.execute(any<ToolCall>(), any<AiEngineMode>()) }
        coVerify(exactly = 0) { toolRouter.execute(any<ToolCall>()) }
        assertEquals("Solo testo in sandbox.", vm.currentSubtitle.value)
    }

    @Test
    fun testOnboardingVisibilityAndSessionSwitchDelete() = runTest(testDispatcher) {
        val vm = createViewModel()
        advanceUntilIdle()

        assertTrue(vm.shouldShowOnboarding())
        settingsFlow.value = AudioSettingsState(onboardingCompleted = true)
        advanceUntilIdle()
        assertFalse(vm.shouldShowOnboarding())

        val initialSession = vm.activeSessionId.value
        vm.startNewConversation()
        val newSession = vm.activeSessionId.value
        assertNotEquals(initialSession, newSession)

        val historyRow = ConversationMessage(
            sessionId = "old_chat_1",
            role = "ASSISTANT",
            content = "Ben tornato nel Future Gadget Lab."
        )
        coEvery { conversationDao.getBySessionOnce("old_chat_1") } returns listOf(historyRow)
        vm.selectChatSession("old_chat_1")
        advanceUntilIdle()

        assertEquals("old_chat_1", vm.activeSessionId.value)
        assertEquals("Ben tornato nel Future Gadget Lab.", vm.currentSubtitle.value)

        vm.deleteChatSession("old_chat_1")
        advanceUntilIdle()
        coVerify(exactly = 1) { chatSessionDao.deleteById("old_chat_1") }
        coVerify(exactly = 1) { conversationDao.deleteSession("old_chat_1") }
    }

    @Test
    fun reopeningPendingReminderRegistersAlarmAgain() = runTest(testDispatcher) {
        val event = com.amadeus.kurisu.data.database.entities.AmadeusEventEntity(
            id = 42L, title = "Test", eventEpochMillis = System.currentTimeMillis() + 3_600_000L,
            callReminderEnabled = true, isCompleted = true
        )
        coEvery { myNotesRepository.getEventById(42L) } returns event
        every { amadeusCallScheduler.scheduleEventCall(any(), any()) } returns 1L
        val vm = createViewModel()
        vm.toggleAmadeusEventCompleted(42L, false)
        advanceUntilIdle()
        verify(exactly = 1) {
            amadeusCallScheduler.scheduleEventCall(match { it.id == 42L && !it.isCompleted }, any())
        }
    }

    @Test
    fun editingTitlePreservesCompletionAndDelivery() = runTest(testDispatcher) {
        val event = com.amadeus.kurisu.data.database.entities.AmadeusEventEntity(
            id = 42L, title = "Test", eventEpochMillis = System.currentTimeMillis() + 3_600_000L,
            callReminderEnabled = true, isCompleted = true, callNotified = true
        )
        coEvery { myNotesRepository.getEventById(42L) } returns event
        every { amadeusCallScheduler.cancelEventCall(42L) } returns true
        val vm = createViewModel()
        vm.saveAmadeusEvent(42L, "Nuovo", "", event.eventEpochMillis, true)
        advanceUntilIdle()
        coVerify { myNotesRepository.upsertEvent(match { it.isCompleted && it.callNotified && it.title == "Nuovo" }) }
        verify(exactly = 0) { amadeusCallScheduler.scheduleEventCall(any(), any()) }
    }
    @Test
    fun regenerationUsesEarlierContextAndCannotInvokeTools() = runTest(testDispatcher) {
        val vm = createViewModel()
        advanceUntilIdle()
        val id = vm.activeSessionId.value
        val row = ConversationMessage(id = 2L, sessionId = id, role = "USER", content = "Imposta il timer")
        coEvery { conversationDao.getBySessionOnce(id) } returns listOf(
            row.copy(id = 1L, content = "Prima"), row, row.copy(id = 3L, content = "Dopo")
        )
        every { llmBackend.generateStreaming(any<LlmTurnInput>()) } returns flowOf(
            "[POSE:FRONT][MOOD:NEUTRAL] ",
            """{"tool":"set_timer","seconds":60,"label":"Test"} """, "Nuova risposta."
        )
        vm.regenerate(row)
        advanceUntilIdle()
        verify { llmBackend.generateStreaming(match<LlmTurnInput> { it.history.size == 1 }) }
        coVerify(exactly = 0) { toolRouter.execute(any<ToolCall>(), any<AiEngineMode>()) }
        assertEquals("Nuova risposta.", vm.currentSubtitle.value)
    }

    @Test
    fun manualDictationWaitsForReview() = runTest(testDispatcher) {
        val vm = createViewModel()
        advanceUntilIdle()
        pipelineEventsFlow.emit(AudioPipelineEvent.TranscriptReady("Controllami", null, false))
        advanceUntilIdle()
        assertEquals("Controllami", vm.draft.value)
        verify(exactly = 0) { llmBackend.generateStreaming(any<LlmTurnInput>()) }
        vm.consumeDraft()
        assertTrue(vm.draft.value == null)
    }
    @Test
    fun agendaQueriesNeverReachCloudOrConversationHistory() = runTest(testDispatcher) {
        val vm = createViewModel()
        advanceUntilIdle()
        vm.submitUserMessage("Cosa devo ancora comprare?")
        advanceUntilIdle()
        assertTrue(vm.currentSubtitle.value.contains("preso tutto"))
        verify(exactly = 0) { llmBackend.generateStreaming(any<LlmTurnInput>()) }
        coVerify(exactly = 0) { conversationDao.insert(any()) }
    }

    @Test
    fun failedCommandCannotSpeakPredictedSuccess() = runTest(testDispatcher) {
        coEvery { toolRouter.execute(any<ToolCall>(), any<AiEngineMode>()) } returns
            ToolRouter.ExecutionResult("set_timer", false, "Permesso assente")
        every { llmBackend.generateStreaming(any<LlmTurnInput>()) } returns flowOf(
            "[POSE:FRONT][MOOD:NEUTRAL] ",
            """{"tool":"set_timer","seconds":60,"label":"Tè"} """, "Timer avviato."
        )
        val vm = createViewModel()
        advanceUntilIdle()
        vm.submitUserMessage("Imposta un timer per il tè")
        advanceUntilIdle()
        assertEquals("Permesso assente", vm.currentSubtitle.value)
        coVerify(exactly = 0) { ttsEngine.enqueueSentence("Timer avviato.", any()) }
    }
}

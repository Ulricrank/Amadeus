package com.amadeus.kurisu.audio

import com.amadeus.kurisu.core.audio.AndroidTtsEngine
import com.amadeus.kurisu.core.audio.AudioFocusController
import com.amadeus.kurisu.core.audio.AudioSettingsRepository
import com.amadeus.kurisu.core.audio.AudioSettingsState
import com.amadeus.kurisu.core.audio.OnnxVoiceEntry
import com.amadeus.kurisu.core.audio.OnnxVoiceLibraryManager
import com.amadeus.kurisu.core.audio.OnnxVoiceStatus
import com.amadeus.kurisu.core.audio.SherpaOnnxTtsEngine
import com.amadeus.kurisu.core.audio.VoiceEngineChoice
import com.amadeus.kurisu.core.audio.VoiceRouterTtsEngine
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class VoiceRouterTtsEngineTest {

    @Test
    fun testSanitizeForTtsNormalizesPunctuationAndStripsMarkdownWithoutTouchingSubtitles() {
        assertEquals("Aspetta!", VoiceRouterTtsEngine.sanitizeForTts("Aspetta...!"))
        assertEquals("Aspetta!", VoiceRouterTtsEngine.sanitizeForTts("Aspetta…!"))
        assertEquals("Davvero?", VoiceRouterTtsEngine.sanitizeForTts("Davvero...?"))
        assertEquals("Davvero?", VoiceRouterTtsEngine.sanitizeForTts("Davvero…?"))
        assertEquals("Davvero?", VoiceRouterTtsEngine.sanitizeForTts("Davvero?!"))
        assertEquals("Basta!", VoiceRouterTtsEngine.sanitizeForTts("Basta!?"))
        assertEquals("Basta!", VoiceRouterTtsEngine.sanitizeForTts("Basta!!!"))
        assertEquals("Aspetta, ci penso.", VoiceRouterTtsEngine.sanitizeForTts("Aspetta... ci penso."))
        assertEquals("Aspetta, ci penso.", VoiceRouterTtsEngine.sanitizeForTts("Aspetta… ci penso."))
        assertEquals("Aspetta subito 1 test", VoiceRouterTtsEngine.sanitizeForTts("**Aspetta** _subito_ #1 `test`"))
        assertEquals("42.5% circa, ok.", VoiceRouterTtsEngine.sanitizeForTts("42.5% circa... ok."))

        // Punctuation-only chunks become empty and are dropped
        assertEquals("", VoiceRouterTtsEngine.sanitizeForTts("..!"))
        assertEquals("", VoiceRouterTtsEngine.sanitizeForTts("!"))
        assertEquals("", VoiceRouterTtsEngine.sanitizeForTts("..."))
        assertEquals("", VoiceRouterTtsEngine.sanitizeForTts("…?!"))
    }

    @Test
    fun testRouterSanitizesBeforeAndroidTtsAndOnnxTtsAndDropsPunctuationOnly(): Unit = runBlocking {
        val settingsFlow = MutableStateFlow(AudioSettingsState(voiceEngineChoice = VoiceEngineChoice.ANDROID_TTS))
        val settingsRepo = mockk<AudioSettingsRepository>(relaxed = true) {
            every { this@mockk.settingsFlow } returns settingsFlow
            coEvery { getSnapshot() } answers { settingsFlow.value }
        }
        val voiceEntry = OnnxVoiceEntry(
            id = "kurisu_it",
            name = "Kurisu ONNX",
            directoryPath = "/tmp/kurisu",
            modelPath = "/tmp/kurisu/model.onnx",
            tokensPath = "/tmp/kurisu/tokens.txt",
            espeakDataPath = "/tmp/kurisu/espeak-ng-data",
            status = OnnxVoiceStatus.READY,
            sizeBytes = 1024L,
            createdAt = 1L
        )
        val onnxManager = mockk<OnnxVoiceLibraryManager>(relaxed = true) {
            every { voices } returns MutableStateFlow(listOf(voiceEntry))
            every { listVoices() } returns listOf(voiceEntry)
        }
        val androidTts = mockk<AndroidTtsEngine>(relaxed = true) {
            every { pcmAmplitude } returns MutableStateFlow(0f)
            every { isSpeaking } returns MutableStateFlow(false)
            every { activeVoiceName } returns MutableStateFlow("Android TTS")
        }
        val onnxDelivered = CompletableDeferred<String>()
        val sherpaOnnx = mockk<SherpaOnnxTtsEngine>(relaxed = true) {
            every { pcmAmplitude } returns MutableStateFlow(0f)
            every { isSpeaking } returns MutableStateFlow(false)
            every { activeVoiceName } returns MutableStateFlow("ONNX")
            coEvery { synthesizeAndPlay(any(), any(), any(), any()) } answers {
                onnxDelivered.complete(secondArg())
                Result.success(Unit)
            }
        }

        val router = VoiceRouterTtsEngine(
            audioSettingsRepository = settingsRepo,
            audioFocusController = mockk<AudioFocusController>(relaxed = true),
            onnxVoiceLibraryManager = onnxManager,
            sherpaOnnxTtsEngine = sherpaOnnx,
            androidTtsEngine = androidTts
        )

        router.enqueueSentence("Aspetta...!", 1)
        router.enqueueSentence("..!", 1)
        router.enqueueSentence("...", 1)
        router.enqueueSentence("!", 1)

        coVerify(exactly = 1) { androidTts.enqueueSentence("Aspetta!", 1) }
        coVerify(exactly = 0) { androidTts.enqueueSentence("..!", any()) }
        coVerify(exactly = 0) { androidTts.enqueueSentence("...", any()) }
        coVerify(exactly = 0) { androidTts.enqueueSentence("!", any()) }

        // Switch to ONNX local engine and verify same sanitization
        settingsFlow.value = AudioSettingsState(
            voiceEngineChoice = VoiceEngineChoice.ONNX_LOCAL,
            activeOnnxVoiceId = "kurisu_it"
        )
        val onnxEpoch = router.beginNewSession()
        router.armPlaybackGate(onnxEpoch, CompletableDeferred<Unit>().apply { complete(Unit) })
        router.enqueueSentence("Aspetta...!", onnxEpoch)
        val deliveredToOnnx = withTimeout(3_000L) { onnxDelivered.await() }

        assertEquals("Aspetta!", deliveredToOnnx)
        coVerify(atLeast = 1) { sherpaOnnx.synthesizeAndPlay(voiceEntry, "Aspetta!", any(), any()) }
        router.stopImmediately()
    }
}

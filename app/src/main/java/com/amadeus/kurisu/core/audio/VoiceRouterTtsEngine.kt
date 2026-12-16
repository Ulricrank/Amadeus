package com.amadeus.kurisu.core.audio

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max

/**
 * Unified [TtsEngine] implementation that routes synthesis between local Neural Piper/VITS
 * ONNX voices ([SherpaOnnxTtsEngine]) and Android system TTS ([AndroidTtsEngine]),
 * with automatic safe fallback and clear diagnostic messages on failure.
 */
@Singleton
class VoiceRouterTtsEngine @Inject constructor(
    private val audioSettingsRepository: AudioSettingsRepository,
    private val audioFocusController: AudioFocusController,
    private val onnxVoiceLibraryManager: OnnxVoiceLibraryManager,
    private val sherpaOnnxTtsEngine: SherpaOnnxTtsEngine,
    private val androidTtsEngine: AndroidTtsEngine
) : TtsEngine {

    private data class OnnxQueuedSentence(
        val text: String,
        val epoch: Int,
        val silentOnly: Boolean
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val onnxQueue = Channel<OnnxQueuedSentence>(Channel.UNLIMITED)
    private val generationEpoch = AtomicInteger(0)
    private val playbackGates = ConcurrentHashMap<Int, CompletableDeferred<Unit>>()

    companion object {
        private val MARKDOWN_SYMBOL_REGEX = Regex("""[*_#`]+""")
        private val ELLIPSIS_BANG_REGEX = Regex("""\s*(?:\.{2,}|…)+\s*!""")
        private val ELLIPSIS_QUESTION_REGEX = Regex("""\s*(?:\.{2,}|…)+\s*\?""")
        private val MULTI_TERMINATOR_REGEX = Regex("""[!?]{2,}""")
        private val ELLIPSIS_ISOLATED_REGEX = Regex("""\s*(?:\.{2,}|…)+\s*""")
        private val SPACE_BEFORE_PUNCT_REGEX = Regex("""\s+([,.;:!?])""")
        private val MULTI_SPACE_REGEX = Regex("""\s{2,}""")

        /**
         * Normalizes expressive text for speech synthesis without touching visible subtitles:
         * - strips Markdown symbols (`*`, `_`, `#`, `` ` ``)
         * - converts `... !` / `…!` -> `!` and `...?` / `…?` -> `?`
         * - collapses `[!?]{2,}` into a single `!` or `?`
         * - converts isolated ellipses (`...`, `…`) into `, ` pauses
         * - discards any fragment containing zero alphanumeric characters
         */
        fun sanitizeForTts(raw: String): String {
            if (raw.isBlank()) return ""
            var s = MARKDOWN_SYMBOL_REGEX.replace(raw, "")
            s = ELLIPSIS_BANG_REGEX.replace(s, "!")
            s = ELLIPSIS_QUESTION_REGEX.replace(s, "?")
            s = MULTI_TERMINATOR_REGEX.replace(s) { m -> m.value.first().toString() }
            s = ELLIPSIS_ISOLATED_REGEX.replace(s, ", ")
            s = SPACE_BEFORE_PUNCT_REGEX.replace(s, "$1")
            s = s.replace(Regex("""(?:,\s*){2,}"""), ", ")
            s = s.replace(Regex("""^[\s,;:.]+"""), "")
            s = s.replace(Regex("""[,\s]+([!?])$"""), "$1")
            s = MULTI_SPACE_REGEX.replace(s, " ").trim()
            return if (s.any { it.isLetterOrDigit() }) s else ""
        }
    }

    private val _diagnosticMessage = MutableStateFlow<String?>(null)
    val diagnosticMessage: StateFlow<String?> = _diagnosticMessage.asStateFlow()

    val availableAndroidVoices: StateFlow<List<AndroidTtsEngine.SystemTtsVoice>> =
        androidTtsEngine.availableVoices

    override val pcmAmplitude: StateFlow<Float> = combine(
        androidTtsEngine.pcmAmplitude,
        sherpaOnnxTtsEngine.pcmAmplitude
    ) { androidAmp, onnxAmp ->
        max(androidAmp, onnxAmp)
    }.stateIn(scope, SharingStarted.Eagerly, 0f)

    override val isSpeaking: StateFlow<Boolean> = combine(
        androidTtsEngine.isSpeaking,
        sherpaOnnxTtsEngine.isSpeaking
    ) { androidSpeaking, onnxSpeaking ->
        androidSpeaking || onnxSpeaking
    }.stateIn(scope, SharingStarted.Eagerly, false)

    override val activeVoiceName: StateFlow<String> = combine(
        audioSettingsRepository.settingsFlow,
        onnxVoiceLibraryManager.voices,
        sherpaOnnxTtsEngine.activeVoiceName,
        androidTtsEngine.activeVoiceName
    ) { settings, voices, onnxName, androidName ->
        if (settings.voiceEngineChoice == VoiceEngineChoice.ONNX_LOCAL) {
            val selected = resolveTargetOnnxVoice(voices, settings.activeOnnxVoiceId)
            if (selected != null && selected.isReady) {
                "ONNX: ${selected.name}"
            } else {
                onnxName.takeIf { it.startsWith("ONNX:") } ?: "$androidName (Fallback)"
            }
        } else {
            androidName
        }
    }.stateIn(scope, SharingStarted.Eagerly, androidTtsEngine.activeVoiceName.value)

    init {
        startOnnxConsumer()
    }

    override suspend fun initialize(): Boolean {
        val settings = audioSettingsRepository.getSnapshot()
        if (settings.voiceEngineChoice == VoiceEngineChoice.ONNX_LOCAL) {
            val entry = resolveTargetOnnxVoice(
                onnxVoiceLibraryManager.listVoices(),
                settings.activeOnnxVoiceId
            )
            if (entry != null && entry.isReady) {
                val res = sherpaOnnxTtsEngine.ensureVoiceLoaded(entry)
                if (res.isSuccess) {
                    _diagnosticMessage.value = null
                    return true
                } else {
                    _diagnosticMessage.value = res.exceptionOrNull()?.message
                }
            }
        }
        return androidTtsEngine.initialize()
    }

    override fun beginNewSession(): Int {
        clearPlaybackGates()
        drainOnnxQueue()
        sherpaOnnxTtsEngine.stopImmediately()
        val unifiedEpoch = generationEpoch.incrementAndGet()
        androidTtsEngine.resetSessionWithEpoch(unifiedEpoch)
        return unifiedEpoch
    }

    override fun armPlaybackGate(sessionEpoch: Int, gate: CompletableDeferred<Unit>) {
        playbackGates[sessionEpoch] = gate
        androidTtsEngine.armPlaybackGate(sessionEpoch, gate)
    }

    override suspend fun enqueueSentence(sentence: String, sessionEpoch: Int) {
        val cleaned = sanitizeForTts(sentence)
        if (cleaned.isEmpty()) return

        val settings = audioSettingsRepository.getSnapshot()
        if (settings.voiceEngineChoice == VoiceEngineChoice.ONNX_LOCAL) {
            val effectiveEpoch = if (sessionEpoch == 0) generationEpoch.get() else sessionEpoch
            onnxQueue.trySend(
                OnnxQueuedSentence(
                    text = cleaned,
                    epoch = effectiveEpoch,
                    silentOnly = settings.silentModeEnabled
                )
            )
        } else {
            _diagnosticMessage.value = null
            androidTtsEngine.enqueueSentence(cleaned, sessionEpoch)
        }
    }

    override fun stopImmediately() {
        clearPlaybackGates()
        drainOnnxQueue()
        generationEpoch.incrementAndGet()
        sherpaOnnxTtsEngine.stopImmediately()
        androidTtsEngine.stopImmediately()
        audioFocusController.abandonFocus()
    }

    override fun playFarewellClipFast(onComplete: () -> Unit) {
        androidTtsEngine.playFarewellClipFast(onComplete)
    }

    override fun stopFarewellClip() {
        androidTtsEngine.stopFarewellClip()
    }

    override suspend fun release() {
        stopImmediately()
        sherpaOnnxTtsEngine.release()
        androidTtsEngine.release()
    }

    suspend fun refreshAndroidVoices(): List<AndroidTtsEngine.SystemTtsVoice> =
        androidTtsEngine.refreshVoices()

    fun clearDiagnostic() {
        _diagnosticMessage.value = null
    }

    suspend fun testActiveVoice(
        sampleText: String = "Ciao! Sistema Amadeus operativo. Questa è una prova vocale."
    ) {
        stopImmediately()
        val epoch = beginNewSession()
        val gate = CompletableDeferred<Unit>().apply { complete(Unit) }
        armPlaybackGate(epoch, gate)
        enqueueSentence(sampleText, epoch)
    }

    private fun startOnnxConsumer() {
        scope.launch {
            for (item in onnxQueue) {
                if (item.epoch != generationEpoch.get()) continue
                if (item.silentOnly) continue
                playViaOnnxOrFallback(item)
            }
        }
    }

    private suspend fun playViaOnnxOrFallback(item: OnnxQueuedSentence) {
        if (item.epoch != generationEpoch.get()) return
        val gate = playbackGates.remove(item.epoch)
        if (gate != null && !gate.isCompleted) {
            try {
                gate.await()
            } catch (_: CancellationException) {
                return
            }
            if (item.epoch != generationEpoch.get()) return
        }

        val settings = audioSettingsRepository.getSnapshot()
        val targetVoice = resolveTargetOnnxVoice(
            onnxVoiceLibraryManager.listVoices(),
            settings.activeOnnxVoiceId
        )

        if (targetVoice == null) {
            _diagnosticMessage.value =
                "Nessuna voce ONNX importata: uso il fallback Android TTS."
            fallbackToAndroid(item)
            return
        }

        if (!targetVoice.isReady) {
            _diagnosticMessage.value =
                "Voce ONNX '${targetVoice.name}' non pronta (${targetVoice.statusLabel()}): uso Android TTS."
            fallbackToAndroid(item)
            return
        }

        audioFocusController.requestPlaybackFocus()
        val result = sherpaOnnxTtsEngine.synthesizeAndPlay(
            entry = targetVoice,
            sentence = item.text,
            speechRate = settings.ttsSpeechRate,
            shouldContinue = { item.epoch == generationEpoch.get() }
        )

        if (result.isFailure) {
            _diagnosticMessage.value = result.exceptionOrNull()?.message
                ?: "Errore ONNX su '${targetVoice.name}': uso fallback Android TTS."
            fallbackToAndroid(item)
        } else {
            _diagnosticMessage.value = null
            if (onnxQueue.isEmpty) {
                audioFocusController.abandonFocus()
            }
        }
    }

    private suspend fun fallbackToAndroid(item: OnnxQueuedSentence) {
        // Ensure Android TTS sees the same active gate semantics (already passed here)
        val immediateGate = CompletableDeferred<Unit>().apply { complete(Unit) }
        val androidEpoch = androidTtsEngine.beginNewSession()
        androidTtsEngine.armPlaybackGate(androidEpoch, immediateGate)
        androidTtsEngine.enqueueSentence(item.text, androidEpoch)
    }

    private fun resolveTargetOnnxVoice(
        voices: List<OnnxVoiceEntry>,
        activeId: String
    ): OnnxVoiceEntry? {
        if (voices.isEmpty()) return null
        if (activeId.isNotBlank()) {
            voices.firstOrNull { it.id == activeId }?.let { return it }
        }
        return voices.firstOrNull { it.isReady } ?: voices.first()
    }

    private fun clearPlaybackGates() {
        val pending = playbackGates.entries.toList()
        playbackGates.clear()
        pending.forEach { it.value.cancel() }
    }

    private fun drainOnnxQueue() {
        while (true) {
            if (!onnxQueue.tryReceive().isSuccess) break
        }
    }
}

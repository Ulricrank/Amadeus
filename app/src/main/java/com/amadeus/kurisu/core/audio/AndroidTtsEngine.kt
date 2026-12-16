package com.amadeus.kurisu.core.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import com.amadeus.kurisu.R
import com.amadeus.kurisu.assets.AssetRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlin.math.sin

/**
 * Lightweight Italian Text-to-Speech engine backed by Android's [TextToSpeech].
 * Emits `onStart`/`onDone` via [isSpeaking], smooth visual lip-sync amplitude via [pcmAmplitude],
 * and enforces playback reaction gates & diagnostic safety timeouts so playback never stalls.
 */
@Singleton
class AndroidTtsEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val audioFocusController: AudioFocusController,
    private val audioSettingsRepository: AudioSettingsRepository,
    private val assetRepository: AssetRepository
) : TtsEngine {

    companion object {
        private const val TAG = "AndroidTtsEngine"
        private const val INIT_TIMEOUT_MS = 4_000L
        private const val MIN_UTTERANCE_TIMEOUT_MS = 4_000L
        private const val MAX_UTTERANCE_TIMEOUT_MS = 25_000L
    }

    data class SystemTtsVoice(
        val name: String,
        val localeTag: String,
        val quality: Int,
        val isNetworkConnectionRequired: Boolean
    )

    private data class QueuedSentence(
        val text: String,
        val epoch: Int,
        val silentOnly: Boolean
    )

    private val _pcmAmplitude = MutableStateFlow(0f)
    override val pcmAmplitude: StateFlow<Float> = _pcmAmplitude.asStateFlow()

    private val _isSpeaking = MutableStateFlow(false)
    override val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    private val _activeVoiceName = MutableStateFlow("Android TTS (it-IT)")
    override val activeVoiceName: StateFlow<String> = _activeVoiceName.asStateFlow()

    private val _availableVoices = MutableStateFlow<List<SystemTtsVoice>>(emptyList())
    val availableVoices: StateFlow<List<SystemTtsVoice>> = _availableVoices.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sentenceQueue = Channel<QueuedSentence>(Channel.UNLIMITED)
    private val generationEpoch = AtomicInteger(0)
    private val initialized = AtomicBoolean(false)
    private val playbackGates = ConcurrentHashMap<Int, CompletableDeferred<Unit>>()
    private val utteranceWaiters = ConcurrentHashMap<String, CompletableDeferred<Unit>>()

    @Volatile
    private var androidTts: TextToSpeech? = null
    @Volatile
    private var androidTtsReady: Boolean = false
    @Volatile
    private var farewellPlayer: MediaPlayer? = null

    private var amplitudePulseJob: Job? = null

    init {
        startConsumerWorker()
    }

    override suspend fun initialize(): Boolean {
        if (androidTtsReady) {
            initialized.set(true)
            return true
        }

        val ready = ensureAndroidTtsInitialized()
        initialized.set(true)
        return ready
    }

    private suspend fun ensureAndroidTtsInitialized(): Boolean {
        if (androidTtsReady && androidTts != null) return true

        val initialSettings = runCatching { audioSettingsRepository.getSnapshot() }
            .getOrDefault(AudioSettingsState())
        val initDeferred = CompletableDeferred<Boolean>()
        withContext(Dispatchers.Main) {
            if (androidTts != null && androidTtsReady) {
                initDeferred.complete(true)
                return@withContext
            }
            try {
                runCatching { androidTts?.shutdown() }
                lateinit var created: TextToSpeech
                created = TextToSpeech(context) { status ->
                    if (status == TextToSpeech.SUCCESS) {
                        val langRes = created.setLanguage(Locale("it", "IT"))
                        val ok = langRes != TextToSpeech.LANG_MISSING_DATA &&
                            langRes != TextToSpeech.LANG_NOT_SUPPORTED
                        if (!ok) {
                            val fallbackRes = created.setLanguage(Locale.ITALIAN)
                            androidTtsReady = fallbackRes != TextToSpeech.LANG_MISSING_DATA &&
                                fallbackRes != TextToSpeech.LANG_NOT_SUPPORTED
                        } else {
                            androidTtsReady = true
                        }

                        created.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                            override fun onStart(utteranceId: String?) {
                                _isSpeaking.value = true
                                startAmplitudePulse()
                            }

                            override fun onDone(utteranceId: String?) {
                                stopAmplitudePulse()
                                _pcmAmplitude.value = 0f
                                utteranceId?.let { utteranceWaiters.remove(it)?.complete(Unit) }
                                if (utteranceWaiters.isEmpty() && sentenceQueue.isEmpty) {
                                    _isSpeaking.value = false
                                    audioFocusController.abandonFocus()
                                }
                            }

                            @Deprecated("Deprecated in Java")
                            override fun onError(utteranceId: String?) {
                                handleUtteranceError(utteranceId)
                            }

                            override fun onError(utteranceId: String?, errorCode: Int) {
                                Log.w(TAG, "Android TTS error code=$errorCode for utterance=$utteranceId")
                                handleUtteranceError(utteranceId)
                            }
                        })
                        _activeVoiceName.value = if (androidTtsReady) {
                            "Android TTS (it-IT)"
                        } else {
                            "Android TTS (Default)"
                        }
                        applyVoiceSettingsInternal(created, initialSettings)
                        initDeferred.complete(androidTtsReady)
                    } else {
                        Log.w(TAG, "Android TextToSpeech initialization status=$status")
                        androidTtsReady = false
                        initDeferred.complete(false)
                    }
                }
                androidTts = created
            } catch (e: Exception) {
                Log.w(TAG, "Exception creating Android TextToSpeech: ${e.message}")
                androidTtsReady = false
                initDeferred.complete(false)
            }
        }

        return withTimeoutOrNull(INIT_TIMEOUT_MS) { initDeferred.await() } ?: false
    }

    suspend fun refreshVoices(): List<SystemTtsVoice> {
        ensureAndroidTtsInitialized()
        val snap = runCatching { audioSettingsRepository.getSnapshot() }.getOrDefault(AudioSettingsState())
        withContext(Dispatchers.Main) {
            androidTts?.let { applyVoiceSettingsInternal(it, snap) }
        }
        return _availableVoices.value
    }

    fun applyVoiceSettings() {
        val tts = androidTts ?: return
        scope.launch {
            val snap = runCatching { audioSettingsRepository.getSnapshot() }.getOrDefault(AudioSettingsState())
            withContext(Dispatchers.Main) {
                applyVoiceSettingsInternal(tts, snap)
            }
        }
    }

    private fun applyVoiceSettingsInternal(tts: TextToSpeech, settings: AudioSettingsState) {
        runCatching {
            tts.setPitch(settings.ttsPitch.coerceIn(0.6f, 1.5f))
            tts.setSpeechRate(settings.ttsSpeechRate.coerceIn(0.6f, 1.8f))

            val rawVoices: Set<Voice> = tts.voices ?: emptySet()
            val italianVoices = rawVoices.filter { v ->
                v.locale?.language.equals("it", ignoreCase = true)
            }
            val candidateVoices = italianVoices.ifEmpty { rawVoices.toList() }
            _availableVoices.value = candidateVoices
                .map { v ->
                    SystemTtsVoice(
                        name = v.name,
                        localeTag = v.locale?.toLanguageTag() ?: "it-IT",
                        quality = v.quality,
                        isNetworkConnectionRequired = v.isNetworkConnectionRequired
                    )
                }
                .sortedWith(
                    compareBy<SystemTtsVoice>(
                        { it.isNetworkConnectionRequired },
                        { -it.quality },
                        { it.name }
                    )
                )

            val selectedName = settings.androidTtsVoiceName
            if (selectedName.isNotBlank()) {
                val chosen = rawVoices.firstOrNull { it.name == selectedName }
                if (chosen != null) {
                    tts.voice = chosen
                    _activeVoiceName.value = "Android: ${chosen.name}"
                    return
                }
            }
            val currentName = tts.voice?.name
            _activeVoiceName.value = if (!currentName.isNullOrBlank()) {
                "Android: $currentName"
            } else {
                "Android TTS (it-IT)"
            }
        }
    }

    private fun handleUtteranceError(utteranceId: String?) {
        stopAmplitudePulse()
        _pcmAmplitude.value = 0f
        utteranceId?.let { utteranceWaiters.remove(it)?.complete(Unit) }
        if (utteranceWaiters.isEmpty() && sentenceQueue.isEmpty) {
            _isSpeaking.value = false
            audioFocusController.abandonFocus()
        }
    }

    private fun startAmplitudePulse() {
        amplitudePulseJob?.cancel()
        amplitudePulseJob = scope.launch {
            var tick = 0
            while (isActive && _isSpeaking.value) {
                val wave = 0.28f + 0.45f * abs(sin(tick * 0.45)).toFloat()
                _pcmAmplitude.value = wave.coerceIn(0f, 1f)
                tick++
                delay(40L)
            }
        }
    }

    private fun stopAmplitudePulse() {
        amplitudePulseJob?.cancel()
        amplitudePulseJob = null
    }

    override fun beginNewSession(): Int {
        clearPlaybackGates()
        drainQueue()
        clearUtteranceWaiters()
        return generationEpoch.incrementAndGet()
    }

    internal fun resetSessionWithEpoch(epoch: Int) {
        clearPlaybackGates()
        drainQueue()
        clearUtteranceWaiters()
        generationEpoch.set(epoch)
    }

    override fun armPlaybackGate(sessionEpoch: Int, gate: CompletableDeferred<Unit>) {
        playbackGates[sessionEpoch] = gate
    }

    private fun clearPlaybackGates() {
        val entries = playbackGates.entries.toList()
        playbackGates.clear()
        for (entry in entries) {
            entry.value.cancel()
        }
    }

    private fun clearUtteranceWaiters() {
        val waiters = utteranceWaiters.entries.toList()
        utteranceWaiters.clear()
        for (entry in waiters) {
            entry.value.cancel()
        }
    }

    override suspend fun enqueueSentence(sentence: String, sessionEpoch: Int) {
        val cleaned = VoiceRouterTtsEngine.sanitizeForTts(sentence)
        if (cleaned.isEmpty()) return
        if (!initialized.get()) {
            initialize()
        }
        val settings = audioSettingsRepository.getSnapshot()
        val effectiveEpoch = if (sessionEpoch == 0) generationEpoch.get() else sessionEpoch
        sentenceQueue.trySend(
            QueuedSentence(
                text = cleaned,
                epoch = effectiveEpoch,
                silentOnly = settings.silentModeEnabled
            )
        )
    }

    override fun stopImmediately() {
        generationEpoch.incrementAndGet()
        clearPlaybackGates()
        drainQueue()
        clearUtteranceWaiters()
        stopAmplitudePulse()
        stopFarewellClip()

        runCatching {
            if (androidTtsReady) {
                androidTts?.stop()
            }
        }

        audioFocusController.abandonFocus()
        _pcmAmplitude.value = 0f
        _isSpeaking.value = false
    }

    override fun playFarewellClipFast(onComplete: () -> Unit) {
        stopImmediately()
        val clipFile = assetRepository.getRandomFarewellClip()
        if (clipFile != null) {
            try {
                stopFarewellClip()
                val player = MediaPlayer().apply {
                    setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANT)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    setDataSource(clipFile.absolutePath)
                    prepare()
                    setOnCompletionListener {
                        it.release()
                        if (farewellPlayer === it) farewellPlayer = null
                        _pcmAmplitude.value = 0f
                        onComplete()
                    }
                    start()
                }
                farewellPlayer = player
                _pcmAmplitude.value = 0.45f
                return
            } catch (e: Exception) {
                Log.w(TAG, "Fast farewell file playback failed: ${e.message}")
            }
        }

        // Fallback to bundled raw tone resource if external sound wasn't imported
        try {
            val rawPlayer = MediaPlayer.create(context, R.raw.tone)
            if (rawPlayer != null) {
                farewellPlayer = rawPlayer
                rawPlayer.setOnCompletionListener {
                    it.release()
                    if (farewellPlayer === it) farewellPlayer = null
                    _pcmAmplitude.value = 0f
                    onComplete()
                }
                _pcmAmplitude.value = 0.35f
                rawPlayer.start()
                return
            }
        } catch (e: Exception) {
            Log.w(TAG, "Raw farewell tone fallback skipped: ${e.message}")
        }

        onComplete()
    }

    override fun stopFarewellClip() {
        runCatching {
            farewellPlayer?.let { p ->
                if (p.isPlaying) p.stop()
                p.release()
            }
        }
        farewellPlayer = null
        _pcmAmplitude.value = 0f
    }

    private fun drainQueue() {
        while (true) {
            if (!sentenceQueue.tryReceive().isSuccess) break
        }
    }

    private fun startConsumerWorker() {
        scope.launch {
            for (item in sentenceQueue) {
                if (item.epoch != generationEpoch.get()) continue
                if (item.silentOnly) {
                    _isSpeaking.value = false
                    _pcmAmplitude.value = 0f
                    continue
                }
                playSentenceItem(item)
            }
        }
    }

    private suspend fun playSentenceItem(item: QueuedSentence) {
        if (item.epoch != generationEpoch.get()) return
        val pendingGate = playbackGates.remove(item.epoch)
        if (pendingGate != null && !pendingGate.isCompleted) {
            try {
                pendingGate.await()
            } catch (_: CancellationException) {
                return
            }
            if (item.epoch != generationEpoch.get()) return
        }

        val ttsReady = ensureAndroidTtsInitialized()
        val tts = androidTts

        audioFocusController.requestPlaybackFocus()
        _isSpeaking.value = true

        try {
            if (ttsReady && tts != null) {
                val utteranceId = UUID.randomUUID().toString()
                val doneSignal = CompletableDeferred<Unit>()
                utteranceWaiters[utteranceId] = doneSignal

                val params = Bundle().apply {
                    putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, utteranceId)
                }

                val currentSettings = runCatching { audioSettingsRepository.getSnapshot() }
                    .getOrDefault(AudioSettingsState())
                val speakResult = withContext(Dispatchers.Main) {
                    if (item.epoch == generationEpoch.get()) {
                        applyVoiceSettingsInternal(tts, currentSettings)
                        tts.speak(item.text, TextToSpeech.QUEUE_ADD, params, utteranceId)
                    } else {
                        TextToSpeech.ERROR
                    }
                }

                if (speakResult == TextToSpeech.SUCCESS) {
                    val timeoutMs = (item.text.length * 140L)
                        .coerceIn(MIN_UTTERANCE_TIMEOUT_MS, MAX_UTTERANCE_TIMEOUT_MS)
                    withTimeoutOrNull(timeoutMs) {
                        doneSignal.await()
                    }
                }
                utteranceWaiters.remove(utteranceId)
            } else {
                // Visual lip-sync cadence fallback when system TTS engine is unavailable
                val steps = (item.text.length / 4).coerceIn(4, 28)
                for (i in 0 until steps) {
                    if (item.epoch != generationEpoch.get()) break
                    _pcmAmplitude.value = if (i % 2 == 0) 0.55f else 0.25f
                    delay(60L)
                }
            }
        } catch (_: CancellationException) {
            // Cancelled cleanly
        } catch (e: Exception) {
            Log.w(TAG, "TTS playback exception: ${e.message}")
        } finally {
            stopAmplitudePulse()
            _pcmAmplitude.value = 0f
            if (sentenceQueue.isEmpty && utteranceWaiters.isEmpty()) {
                _isSpeaking.value = false
                audioFocusController.abandonFocus()
            }
        }
    }

    override suspend fun release() {
        stopImmediately()
        runCatching {
            androidTts?.shutdown()
            androidTts = null
            androidTtsReady = false
        }
    }
}

package com.amadeus.kurisu.core.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Local Piper/VITS neural TTS engine powered by `com.github.k2-fsa.sherpa-onnx:sherpa-onnx`.
 * Uses [OfflineTts] + streaming [AudioTrack] PCM 16-bit playback and emits real RMS
 * lip-sync amplitude. Guards every native JNI / ONNX call so incompatible models never crash.
 */
@Singleton
class SherpaOnnxTtsEngine @Inject constructor() {

    companion object {
        private const val TAG = "SherpaOnnxTtsEngine"
    }

    private val modelMutex = Mutex()
    private val abortFlag = AtomicBoolean(false)

    @Volatile
    private var offlineTts: OfflineTts? = null

    @Volatile
    private var loadedVoiceKey: String? = null

    @Volatile
    private var loadedSampleRate: Int = 22_050

    @Volatile
    private var currentAudioTrack: AudioTrack? = null

    private val _pcmAmplitude = MutableStateFlow(0f)
    val pcmAmplitude: StateFlow<Float> = _pcmAmplitude.asStateFlow()

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    private val _activeVoiceName = MutableStateFlow("ONNX (Non configurata)")
    val activeVoiceName: StateFlow<String> = _activeVoiceName.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    suspend fun ensureVoiceLoaded(entry: OnnxVoiceEntry): Result<String> = withContext(Dispatchers.IO) {
        if (!entry.isReady) {
            val reason = "Voce ONNX '${entry.name}' incompleta: ${entry.statusLabel()}."
            _lastError.value = reason
            return@withContext Result.failure(IllegalStateException(reason))
        }

        val modelPath = entry.modelPath
        val tokensPath = entry.tokensPath
        val espeakPath = entry.espeakDataPath
        if (modelPath == null || tokensPath == null || espeakPath == null ||
            !File(modelPath).isFile || !File(tokensPath).isFile || !File(espeakPath).isDirectory
        ) {
            val reason = "File voce ONNX mancanti su disco per '${entry.name}'."
            _lastError.value = reason
            return@withContext Result.failure(IllegalStateException(reason))
        }

        val targetKey = "${entry.id}|$modelPath|$tokensPath|$espeakPath|${File(modelPath).lastModified()}"
        if (offlineTts != null && loadedVoiceKey == targetKey) {
            _lastError.value = null
            _activeVoiceName.value = "ONNX: ${entry.name}"
            return@withContext Result.success(entry.name)
        }

        modelMutex.withLock {
            if (offlineTts != null && loadedVoiceKey == targetKey) {
                _lastError.value = null
                _activeVoiceName.value = "ONNX: ${entry.name}"
                return@withLock Result.success(entry.name)
            }

            runCatching { offlineTts?.release() }
            offlineTts = null
            loadedVoiceKey = null

            try {
                val vitsConfig = OfflineTtsVitsModelConfig(
                    model = modelPath,
                    lexicon = "",
                    tokens = tokensPath,
                    dataDir = espeakPath
                )
                val modelConfig = OfflineTtsModelConfig(
                    vits = vitsConfig,
                    numThreads = 2,
                    debug = false,
                    provider = "cpu"
                )
                val ttsConfig = OfflineTtsConfig(
                    model = modelConfig,
                    maxNumSentences = 1
                )

                val instance = OfflineTts(assetManager = null, config = ttsConfig)
                val sampleRate = runCatching { instance.sampleRate() }.getOrDefault(0)
                if (sampleRate <= 0) {
                    runCatching { instance.release() }
                    throw IllegalStateException(
                        "Sample rate non valido ($sampleRate). Verifica che il file .onnx contenga i metadati Sherpa-ONNX."
                    )
                }

                offlineTts = instance
                loadedSampleRate = sampleRate
                loadedVoiceKey = targetKey
                _lastError.value = null
                _activeVoiceName.value = "ONNX: ${entry.name}"
                Result.success(entry.name)
            } catch (t: Throwable) {
                Log.w(TAG, "Failed loading ONNX voice '${entry.name}': ${t.message}")
                val reason = buildFriendlyLoadError(entry.name, t)
                _lastError.value = reason
                Result.failure(IllegalStateException(reason, t))
            }
        }
    }

    suspend fun synthesizeAndPlay(
        entry: OnnxVoiceEntry,
        sentence: String,
        speechRate: Float,
        shouldContinue: () -> Boolean
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val sanitizedSentence = VoiceRouterTtsEngine.sanitizeForTts(sentence)
        if (sanitizedSentence.isEmpty()) {
            return@withContext Result.success(Unit)
        }
        val loadResult = ensureVoiceLoaded(entry)
        if (loadResult.isFailure) {
            return@withContext Result.failure(loadResult.exceptionOrNull()!!)
        }

        val engine = offlineTts
            ?: return@withContext Result.failure(IllegalStateException("Motore Sherpa-ONNX non inizializzato."))

        abortFlag.set(false)
        _isSpeaking.value = true

        val sampleRate = loadedSampleRate.coerceIn(8_000, 48_000)
        val speed = speechRate.coerceIn(0.6f, 1.8f)
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)

        var track: AudioTrack? = null
        try {
            track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(minBuf * 2)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()

            if (track.state != AudioTrack.STATE_INITIALIZED) {
                throw IllegalStateException("AudioTrack non inizializzato per sampleRate=$sampleRate")
            }

            currentAudioTrack = track
            track.play()

            engine.generateWithCallback(
                text = sanitizedSentence,
                sid = 0,
                speed = speed
            ) { samples ->
                if (abortFlag.get() || !shouldContinue()) {
                    0
                } else {
                    if (samples.isNotEmpty()) {
                        val pcm = floatToPcm16(samples)
                        _pcmAmplitude.value = computeRmsAmplitude(samples)
                        val written = runCatching {
                            track.write(pcm, 0, pcm.size, AudioTrack.WRITE_BLOCKING)
                        }.getOrDefault(-1)
                        if (written < 0) {
                            return@generateWithCallback 0
                        }
                    }
                    1
                }
            }

            _lastError.value = null
            Result.success(Unit)
        } catch (t: Throwable) {
            Log.w(TAG, "ONNX synthesis failed: ${t.message}")
            val reason = "Errore sintesi ONNX (${entry.name}): ${t.message ?: t.javaClass.simpleName}"
            _lastError.value = reason
            Result.failure(IllegalStateException(reason, t))
        } finally {
            _pcmAmplitude.value = 0f
            _isSpeaking.value = false
            runCatching {
                track?.let {
                    if (it.playState == AudioTrack.PLAYSTATE_PLAYING) {
                        it.stop()
                    }
                    it.release()
                }
            }
            if (currentAudioTrack === track) {
                currentAudioTrack = null
            }
        }
    }

    fun stopImmediately() {
        abortFlag.set(true)
        _pcmAmplitude.value = 0f
        _isSpeaking.value = false
        runCatching {
            currentAudioTrack?.let { track ->
                if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                    track.pause()
                }
                track.flush()
            }
        }
    }

    suspend fun release() = withContext(Dispatchers.IO) {
        stopImmediately()
        modelMutex.withLock {
            runCatching { offlineTts?.release() }
            offlineTts = null
            loadedVoiceKey = null
        }
    }

    private fun floatToPcm16(samples: FloatArray): ShortArray {
        val out = ShortArray(samples.size)
        for (i in samples.indices) {
            val clamped = samples[i].coerceIn(-1f, 1f)
            out[i] = (clamped * Short.MAX_VALUE).roundToInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                .toShort()
        }
        return out
    }

    private fun computeRmsAmplitude(samples: FloatArray): Float {
        if (samples.isEmpty()) return 0f
        var sumSq = 0.0
        for (s in samples) {
            sumSq += s * s
        }
        val rms = sqrt(sumSq / samples.size).toFloat()
        return (rms * 3.2f).coerceIn(0f, 1f)
    }

    private fun buildFriendlyLoadError(voiceName: String, t: Throwable): String {
        val raw = t.message.orEmpty()
        return when {
            t is UnsatisfiedLinkError ->
                "Libreria nativa sherpa-onnx non disponibile su questo dispositivo: passo al fallback Android TTS."
            raw.contains("metadata", ignoreCase = true) || raw.contains("sample rate", ignoreCase = true) ->
                "Il modello '$voiceName' sembra privo di metadati Sherpa-ONNX (es. Piper raw): passo al fallback Android TTS."
            else ->
                "Impossibile avviare la voce ONNX '$voiceName' (${raw.ifBlank { t.javaClass.simpleName }}): uso Android TTS."
        }
    }
}

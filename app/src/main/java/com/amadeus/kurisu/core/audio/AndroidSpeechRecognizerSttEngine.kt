package com.amadeus.kurisu.core.audio

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Lightweight Speech-to-Text engine backed by Android's [SpeechRecognizer] (Italian `it-IT`).
 * Handles runtime `RECORD_AUDIO` checks, `SecurityException` guards, RMS level metering,
 * and clean empty/error termination so upstream state machines never stall in THINKING.
 */
@Singleton
class AndroidSpeechRecognizerSttEngine @Inject constructor(
    @ApplicationContext private val context: Context
) : SttEngine {

    companion object {
        private const val TAG = "AndroidSttEngine"
        const val DEFAULT_LANGUAGE_TAG = "it-IT"
    }

    private val _events = MutableSharedFlow<SttEvent>(extraBufferCapacity = 24)
    override val events: SharedFlow<SttEvent> = _events.asSharedFlow()

    private val _isListening = MutableStateFlow(false)
    override val isListening: StateFlow<Boolean> = _isListening.asStateFlow()

    private val _micAmplitude = MutableStateFlow(0f)
    override val micAmplitude: StateFlow<Float> = _micAmplitude.asStateFlow()

    private var speechRecognizer: SpeechRecognizer? = null
    private val sessionTerminated = AtomicBoolean(true)

    override fun isAvailable(): Boolean {
        return runCatching { SpeechRecognizer.isRecognitionAvailable(context) }
            .getOrDefault(false)
    }

    override fun hasRecordPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    override suspend fun startListening(languageTag: String): Boolean = withContext(Dispatchers.Main.immediate) {
        if (!hasRecordPermission()) {
            Log.w(TAG, "RECORD_AUDIO missing; refusing SpeechRecognizer start")
            _isListening.value = false
            _micAmplitude.value = 0f
            _events.tryEmit(SttEvent.Error(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS, "Permesso Microfono richiesto per l'ascolto vocale."))
            return@withContext false
        }

        if (!isAvailable()) {
            Log.w(TAG, "Android SpeechRecognizer is unavailable on this device")
            _isListening.value = false
            _micAmplitude.value = 0f
            _events.tryEmit(SttEvent.Error(-1, "Servizio riconoscimento vocale Android non disponibile sul dispositivo."))
            return@withContext false
        }

        destroyRecognizerInternal()
        sessionTerminated.set(false)

        return@withContext try {
            val recognizer = SpeechRecognizer.createSpeechRecognizer(context)
            recognizer.setRecognitionListener(createListener())
            speechRecognizer = recognizer

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, languageTag)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            }

            _isListening.value = true
            recognizer.startListening(intent)
            Log.i(TAG, "SpeechRecognizer listening started ($languageTag)")
            true
        } catch (se: SecurityException) {
            Log.w(TAG, "SecurityException starting SpeechRecognizer: ${se.message}")
            markSessionFinished()
            _events.tryEmit(SttEvent.Error(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS, "Permesso Microfono negato dal sistema."))
            false
        } catch (e: Exception) {
            Log.e(TAG, "Failed starting SpeechRecognizer: ${e.message}", e)
            markSessionFinished()
            _events.tryEmit(SttEvent.Error(-1, "Errore avvio riconoscimento vocale: ${e.message ?: "sconosciuto"}"))
            false
        }
    }

    override suspend fun stopListening() = withContext(Dispatchers.Main.immediate) {
        try {
            speechRecognizer?.stopListening()
        } catch (se: SecurityException) {
            Log.w(TAG, "SecurityException stopping SpeechRecognizer: ${se.message}")
            markSessionFinished()
        } catch (e: Exception) {
            Log.w(TAG, "Error stopping SpeechRecognizer: ${e.message}")
            markSessionFinished()
        }
        Unit
    }

    override suspend fun cancel() = withContext(Dispatchers.Main.immediate) {
        sessionTerminated.set(true)
        _isListening.value = false
        _micAmplitude.value = 0f
        try {
            speechRecognizer?.cancel()
        } catch (e: Exception) {
            Log.w(TAG, "Error cancelling SpeechRecognizer: ${e.message}")
        }
        destroyRecognizerInternal()
    }

    override fun release() {
        sessionTerminated.set(true)
        _isListening.value = false
        _micAmplitude.value = 0f
        runCatching { speechRecognizer?.destroy() }
        speechRecognizer = null
    }

    private fun destroyRecognizerInternal() {
        runCatching { speechRecognizer?.destroy() }
        speechRecognizer = null
    }

    private fun markSessionFinished() {
        _isListening.value = false
        _micAmplitude.value = 0f
    }

    private fun createListener(): RecognitionListener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            if (!sessionTerminated.get()) {
                _events.tryEmit(SttEvent.ReadyForSpeech)
            }
        }

        override fun onBeginningOfSpeech() {
            if (!sessionTerminated.get()) {
                _events.tryEmit(SttEvent.SpeechStarted)
            }
        }

        override fun onRmsChanged(rmsdB: Float) {
            if (sessionTerminated.get()) return
            val normalized = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
            _micAmplitude.value = normalized
            _events.tryEmit(SttEvent.RmsChanged(normalized))
        }

        override fun onBufferReceived(buffer: ByteArray?) = Unit

        override fun onEndOfSpeech() {
            _micAmplitude.value = 0f
        }

        override fun onError(error: Int) {
            if (!sessionTerminated.compareAndSet(false, true)) return
            markSessionFinished()
            val event = when (error) {
                SpeechRecognizer.ERROR_NO_MATCH ->
                    SttEvent.Empty("Nessuna frase riconosciuta.")
                SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                    SttEvent.Empty("Nessun parlato rilevato (timeout).")
                SpeechRecognizer.ERROR_AUDIO ->
                    SttEvent.Error(error, "Errore acquisizione audio microfono.")
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                    SttEvent.Error(error, "Permesso Microfono mancante.")
                SpeechRecognizer.ERROR_NETWORK,
                SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                    SttEvent.Error(error, "Errore di rete durante riconoscimento vocale.")
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY ->
                    SttEvent.Error(error, "Riconoscimento vocale occupato, riprova.")
                SpeechRecognizer.ERROR_CLIENT ->
                    SttEvent.Empty("Ascolto vocale interrotto.")
                else ->
                    SttEvent.Error(error, "Errore riconoscimento vocale (codice $error).")
            }
            _events.tryEmit(event)
        }

        override fun onResults(results: Bundle?) {
            if (!sessionTerminated.compareAndSet(false, true)) return
            markSessionFinished()
            val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            val best = matches?.firstOrNull { !it.isNullOrBlank() }?.trim().orEmpty()
            if (best.isNotEmpty()) {
                _events.tryEmit(SttEvent.FinalResult(best))
            } else {
                _events.tryEmit(SttEvent.Empty("Nessuna frase riconosciuta."))
            }
        }

        override fun onPartialResults(partialResults: Bundle?) {
            if (sessionTerminated.get()) return
            val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull { !it.isNullOrBlank() }
                ?.trim()
            if (!partial.isNullOrEmpty()) {
                _events.tryEmit(SttEvent.PartialResult(partial))
            }
        }

        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }
}

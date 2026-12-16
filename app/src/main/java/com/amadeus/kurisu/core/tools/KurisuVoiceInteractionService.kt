package com.amadeus.kurisu.core.tools

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.speech.RecognitionService
import android.util.Log

/**
 * Android VoiceInteractionService for Default Digital Assistant integration.
 * Enables long-press power button / home button activation of Makise Kurisu.
 */
class KurisuVoiceInteractionService : VoiceInteractionService() {

    companion object {
        private const val TAG = "KurisuVoiceService"
    }

    override fun onReady() {
        super.onReady()
        Log.i(TAG, "KurisuVoiceInteractionService is ready as digital assistant")
    }

    override fun onShutdown() {
        super.onShutdown()
        Log.i(TAG, "KurisuVoiceInteractionService shutdown")
    }
}

class KurisuVoiceInteractionSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession {
        return KurisuVoiceInteractionSession(this)
    }
}

class KurisuVoiceInteractionSession(context: Context) : VoiceInteractionSession(context) {
    override fun onHandleAssist(data: Bundle?, structure: android.app.assist.AssistStructure?, content: android.app.assist.AssistContent?) {
        super.onHandleAssist(data, structure, content)
        Log.i("KurisuVoiceSession", "Voice session triggered via assistant assist gesture")
    }
}

class KurisuRecognitionService : RecognitionService() {
    override fun onStartListening(recognizerIntent: Intent?, listener: Callback?) {
        Log.i("KurisuRecognition", "onStartListening triggered")
    }

    override fun onCancel(listener: Callback?) {
        Log.i("KurisuRecognition", "onCancel triggered")
    }

    override fun onStopListening(listener: Callback?) {
        Log.i("KurisuRecognition", "onStopListening triggered")
    }
}

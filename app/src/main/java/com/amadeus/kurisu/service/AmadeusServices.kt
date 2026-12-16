package com.amadeus.kurisu.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.amadeus.kurisu.R
import com.amadeus.kurisu.core.audio.AudioPipelineManager
import com.amadeus.kurisu.core.audio.AudioSettingsRepository
import com.amadeus.kurisu.core.audio.EchoBufferCoordinator
import com.amadeus.kurisu.core.audio.TtsEngine
import com.amadeus.kurisu.core.llm.AiEngineMode
import com.amadeus.kurisu.core.tools.EnginePrivacyPolicy
import com.amadeus.kurisu.data.database.dao.DocumentDao
import com.amadeus.kurisu.data.database.entities.DocumentChunk
import com.amadeus.kurisu.ui.MainActivity
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import javax.inject.Inject

object AmadeusServiceActions {
    const val CHANNEL_ID = "amadeus_standby_channel"
    const val NOTIF_ID_STANDBY = 1001
    const val NOTIF_ID_CAPTURE = 1002

    const val ACTION_SYNC_STANDBY = "com.amadeus.kurisu.action.SYNC_STANDBY"
    const val ACTION_SAVE_ECHO = "com.amadeus.kurisu.action.SAVE_ECHO"
    const val ACTION_STOP_SERVICE = "com.amadeus.kurisu.action.STOP_SERVICE"
}

internal fun ensureAmadeusNotificationChannel(context: Context) {
    val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
    if (nm.getNotificationChannel(AmadeusServiceActions.CHANNEL_ID) == null) {
        val channel = NotificationChannel(
            AmadeusServiceActions.CHANNEL_ID,
            "Amadeus Standby & Audio",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Ascolto offline locale Kurisu Wake Word, Eco 90s e Orecchie Aperte"
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }
}

internal fun buildStandbyNotification(context: Context, subtitle: String): Notification {
    ensureAmadeusNotificationChannel(context)
    val openIntent = Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
    }
    val pendingOpen = PendingIntent.getActivity(
        context,
        0,
        openIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    return NotificationCompat.Builder(context, AmadeusServiceActions.CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_mic_tile)
        .setContentTitle("Amadeus System")
        .setContentText(subtitle)
        .setOngoing(true)
        .setSilent(true)
        .setPriority(NotificationCompat.PRIORITY_LOW)
        .setContentIntent(pendingOpen)
        .build()
}

@AndroidEntryPoint
class WakeWordService : Service() {

    companion object {
        private const val TAG = "WakeWordService"
    }

    @Inject
    lateinit var audioPipelineManager: AudioPipelineManager

    @Inject
    lateinit var audioSettingsRepository: AudioSettingsRepository

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == AmadeusServiceActions.ACTION_STOP_SERVICE) {
            stopForegroundCompat()
            stopSelf()
            return START_NOT_STICKY
        }

        serviceScope.launch {
            val settings = audioSettingsRepository.getSnapshot()
            val needsMic = settings.aiEngineMode == AiEngineMode.LOCAL_GGUF &&
                (settings.wakeWordEnabled || settings.openEarsEnabled)
            if (!needsMic) {
                stopForegroundCompat()
                stopSelf()
                return@launch
            }

            if (!audioPipelineManager.hasRecordPermission()) {
                Log.w(TAG, "Missing RECORD_AUDIO permission; cannot start microphone foreground service")
                stopSelf()
                return@launch
            }

            val label = when {
                settings.openEarsEnabled -> "Orecchie Aperte attive (modalità locale)"
                else -> "Standby · Wake Word \"Kurisu\""
            }

            try {
                val notification = buildStandbyNotification(this@WakeWordService, label)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(
                        AmadeusServiceActions.NOTIF_ID_STANDBY,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                    )
                } else {
                    startForeground(AmadeusServiceActions.NOTIF_ID_STANDBY, notification)
                }
            } catch (se: SecurityException) {
                Log.e(TAG, "Cannot start microphone FGS: ${se.message}")
                stopSelf()
            }
        }

        return START_STICKY
    }

    private fun stopForegroundCompat() {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
    }
}

@AndroidEntryPoint
class AudioCaptureService : Service() {

    companion object {
        private const val TAG = "AudioCaptureService"
    }

    @Inject
    lateinit var echoBufferCoordinator: EchoBufferCoordinator

    @Inject
    lateinit var documentDao: DocumentDao

    @Inject
    lateinit var ttsEngine: TtsEngine

    @Inject
    lateinit var audioSettingsRepository: AudioSettingsRepository

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            AmadeusServiceActions.ACTION_SAVE_ECHO -> {
                val hasMic = ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.RECORD_AUDIO
                ) == PackageManager.PERMISSION_GRANTED
                if (!hasMic) {
                    Log.w(TAG, "Missing RECORD_AUDIO permission; skipping AudioCaptureService")
                    stopSelf(startId)
                    return START_NOT_STICKY
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    try {
                        startForeground(
                            AmadeusServiceActions.NOTIF_ID_CAPTURE,
                            buildStandbyNotification(this, "Elaborazione Buffer Eco 90s..."),
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                        )
                    } catch (se: SecurityException) {
                        Log.w(TAG, "SecurityException starting microphone FGS: ${se.message}")
                        stopSelf(startId)
                        return START_NOT_STICKY
                    }
                }
                serviceScope.launch {
                    try {
                        val mode = runCatching { audioSettingsRepository.getSnapshot().aiEngineMode }
                            .getOrDefault(AiEngineMode.CLOUD_API)
                        if (!EnginePrivacyPolicy.allowAmbientEchoCapture(mode)) {
                            Log.i(TAG, "AudioCaptureService skipped: Echo 90s disabled in $mode")
                            return@launch
                        }
                        val event = echoBufferCoordinator.freezeAndTranscribe(
                            instruction = "salvataggio rapido da Quick Tile",
                            triggeredByTile = true
                        )
                        if (event.transcript.isNotBlank()) {
                            documentDao.insertChunk(
                                DocumentChunk(
                                    sourceFile = "echo_buffer_90s",
                                    chunkText = event.transcript
                                )
                            )
                        }
                    } finally {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                            stopForeground(STOP_FOREGROUND_REMOVE)
                        }
                        stopSelf(startId)
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
    }
}

class LlmService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null
}

class TtsService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null
}

class PdfAnalyzerService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null
}

class VideoAnalyzerService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null
}

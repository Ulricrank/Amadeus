package com.amadeus.kurisu.ui.screens.call

import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.amadeus.kurisu.R
import com.amadeus.kurisu.assets.AssetImporter
import com.amadeus.kurisu.assets.KurisuDrawableCatalog
import com.amadeus.kurisu.assets.KurisuFrameCache
import com.amadeus.kurisu.core.audio.AudioSettingsRepository
import com.amadeus.kurisu.core.audio.TtsEngine
import com.amadeus.kurisu.core.llm.KurisuMood
import com.amadeus.kurisu.core.llm.KurisuPose
import com.amadeus.kurisu.core.mood.KurisuPoseAndMoodController
import com.amadeus.kurisu.core.mood.KurisuVisualState
import com.amadeus.kurisu.core.notes.MyNotesRepository
import com.amadeus.kurisu.core.tools.AmadeusCallScheduler
import com.amadeus.kurisu.ui.components.KurisuHdAvatarStage
import com.amadeus.kurisu.ui.components.NovelSubtitles
import com.amadeus.kurisu.ui.components.WaveformVisualizer
import com.amadeus.kurisu.ui.components.crtScanlines
import com.amadeus.kurisu.ui.theme.AmadeusGreen
import com.amadeus.kurisu.ui.theme.AmadeusTheme
import com.amadeus.kurisu.ui.theme.DeepBlack
import com.amadeus.kurisu.ui.theme.ErrorRed
import com.amadeus.kurisu.ui.theme.TerminalGreen
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

/**
 * Steins;Gate 0 styled Incoming Call screen ("AMADEUS SYSTEM — INCOMING CALL")
 * displayed even over lockscreen via `setShowWhenLocked(true)` + `setTurnScreenOn(true)`.
 */
@AndroidEntryPoint
class IncomingAmadeusCallActivity : ComponentActivity() {

    @Inject lateinit var audioSettingsRepository: AudioSettingsRepository
    @Inject lateinit var ttsEngine: TtsEngine
    @Inject lateinit var myNotesRepository: MyNotesRepository
    @Inject lateinit var frameCache: KurisuFrameCache

    private var ringtonePlayer: MediaPlayer? = null
    private var eventId: Long = -1L
    private var notificationId: Int = -1
    private val answeredState = MutableStateFlow(false)
    private val spokenTextState = MutableStateFlow("")
    private val waveformState = MutableStateFlow(List(20) { 0.08f })

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        eventId = intent.getLongExtra(AmadeusCallScheduler.EXTRA_EVENT_ID, -1L)
        notificationId = intent.getIntExtra(EXTRA_NOTIFICATION_ID, -1)
        val title = intent.getStringExtra(AmadeusCallScheduler.EXTRA_EVENT_TITLE)
            ?.takeIf { it.isNotBlank() }
            ?: "Impegno imminente"
        val notes = intent.getStringExtra(AmadeusCallScheduler.EXTRA_EVENT_NOTES).orEmpty()
        val eventEpoch = intent.getLongExtra(
            AmadeusCallScheduler.EXTRA_EVENT_EPOCH_MILLIS,
            System.currentTimeMillis()
        )
        val formattedTime = SimpleDateFormat("HH:mm", Locale.ITALIAN).format(Date(eventEpoch))

        lifecycleScope.launch(Dispatchers.IO) {
            runCatching { AssetImporter.importAll(applicationContext) }
            runCatching { ttsEngine.initialize() }
        }
        val remaining = eventEpoch - System.currentTimeMillis()
        if (remaining <= 0L) {
            finish()
            return
        }
        startRingtone()
        lifecycleScope.launch {
            kotlinx.coroutines.delay(minOf(remaining, 120_000L))
            if (!answeredState.value && !isFinishing) declineCall()
        }

        lifecycleScope.launch {
            ttsEngine.pcmAmplitude.collect { amp ->
                val list = waveformState.value.toMutableList()
                if (list.isNotEmpty()) {
                    list.removeAt(0)
                    list.add(amp.coerceIn(0f, 1f))
                    waveformState.value = list
                }
            }
        }

        val controller = KurisuPoseAndMoodController(
            availableDrawables = KurisuDrawableCatalog.getKurisuDrawableNames()
        )

        setContent {
            AmadeusTheme {
                val answered by answeredState.collectAsStateWithLifecycle()
                val subtitle by spokenTextState.collectAsStateWithLifecycle()
                val waveform by waveformState.collectAsStateWithLifecycle()
                val isTtsSpeaking by ttsEngine.isSpeaking.collectAsStateWithLifecycle()

                var localState by remember { mutableStateOf(KurisuVisualState.IDLE) }
                localState = when {
                    !answered -> KurisuVisualState.IDLE
                    isTtsSpeaking -> KurisuVisualState.SPEAKING
                    else -> KurisuVisualState.POST_SPEAK_HOLD
                }
                val visualTarget = remember(localState) {
                    controller.resolve(localState, KurisuPose.FRONT, KurisuMood.WINK)
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(DeepBlack)
                        .crtScanlines(alpha = 0.09f)
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.bg_amadeus),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )

                    KurisuHdAvatarStage(
                        visualTarget = visualTarget,
                        frameCache = frameCache,
                        modifier = Modifier
                            .fillMaxWidth()
                            .fillMaxHeight(0.84f)
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 110.dp)
                    )

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.TopCenter)
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color(0xDD050A05), Color(0x88050A05), Color.Transparent)
                                )
                            )
                            .statusBarsPadding()
                            .padding(horizontal = 20.dp, vertical = 18.dp)
                    ) {
                        Text(
                            text = if (answered) "AMADEUS SYSTEM — CONNECTED" else "AMADEUS SYSTEM — INCOMING CALL",
                            color = if (answered) TerminalGreen else AmadeusGreen,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "Makise Kurisu",
                            color = Color.White,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            fontSize = 22.sp
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "Promemoria ($formattedTime): $title",
                            color = TerminalGreen,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 13.sp,
                            textAlign = TextAlign.Center
                        )
                        if (notes.isNotBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = notes,
                                color = Color.LightGray,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                textAlign = TextAlign.Center
                            )
                        }
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomCenter)
                            .navigationBarsPadding()
                    ) {
                        if (subtitle.isNotBlank()) {
                            NovelSubtitles(text = subtitle)
                        }

                        if (answered) {
                            WaveformVisualizer(
                                amplitudes = waveform,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(34.dp)
                                    .background(Color(0xCC0A150A))
                            )
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(Color(0xE8050A05))
                                .padding(horizontal = 36.dp, vertical = 22.dp),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (!answered) {
                                IconButton(
                                    onClick = { declineCall() },
                                    modifier = Modifier
                                        .size(64.dp)
                                        .background(ErrorRed.copy(alpha = 0.22f), CircleShape)
                                        .border(2.dp, ErrorRed, CircleShape)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.CallEnd,
                                        contentDescription = "Rifiuta",
                                        tint = ErrorRed,
                                        modifier = Modifier.size(30.dp)
                                    )
                                }

                                IconButton(
                                    onClick = { answerCall(title, notes, formattedTime) },
                                    modifier = Modifier
                                        .size(64.dp)
                                        .background(TerminalGreen.copy(alpha = 0.25f), CircleShape)
                                        .border(2.dp, TerminalGreen, CircleShape)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Call,
                                        contentDescription = "Rispondi",
                                        tint = TerminalGreen,
                                        modifier = Modifier.size(30.dp)
                                    )
                                }
                            } else {
                                IconButton(
                                    onClick = { endAnsweredCall() },
                                    modifier = Modifier
                                        .size(60.dp)
                                        .background(ErrorRed.copy(alpha = 0.22f), CircleShape)
                                        .border(2.dp, ErrorRed, CircleShape)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.CallEnd,
                                        contentDescription = "Chiudi chiamata",
                                        tint = ErrorRed,
                                        modifier = Modifier.size(28.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private var stopped = false

    private fun startRingtone() {
        lifecycleScope.launch(Dispatchers.IO) {
            val settings = runCatching { audioSettingsRepository.getSnapshot() }.getOrNull()
            val customFile = settings?.customRingtonePath
                ?.takeIf { it.isNotBlank() }
                ?.let { File(it) }
                ?.takeIf { it.isFile && it.length() > 0L }

            val targetUri = if (customFile != null) {
                Uri.fromFile(customFile)
            } else {
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                    ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            } ?: return@launch

            val player = MediaPlayer()
            var retained = false
            try {
                player.apply {
                    setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    setDataSource(applicationContext, targetUri)
                    isLooping = true
                    prepare()
                }
                kotlinx.coroutines.withContext(Dispatchers.Main.immediate) {
                    if (!stopped && !isFinishing && !isDestroyed) {
                        player.start()
                        ringtonePlayer = player
                        retained = true
                    }
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Keep the visual alert available if the audio cannot play.
            } finally {
                if (!retained) player.release()
            }
        }
    }

    private fun stopRingtoneAndDismissNotification() {
        stopped = true
        ringtonePlayer?.release()
        ringtonePlayer = null

        if (notificationId >= 0) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            runCatching { nm?.cancel(notificationId) }
        }
    }

    private fun markEventNotifiedIfNeeded(): kotlinx.coroutines.Job? {
        if (eventId > 0L) {
            return lifecycleScope.launch(Dispatchers.IO) {
                runCatching { myNotesRepository.markCallNotified(eventId, true) }
            }
        }
        return null
    }

    private fun answerCall(title: String, notes: String, formattedTime: String) {
        if (isFinishing || stopped) return
        stopRingtoneAndDismissNotification()
        markEventNotifiedIfNeeded()
        runCatching {
            val km = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
            km?.requestDismissKeyguard(this, null)
        }
        answeredState.value = true

        val noteClause = if (notes.isNotBlank()) " ($notes)" else ""
        val reminderSpeech = "Ehi, ce l'hai fatta a staccare? Ti ricordo che alle $formattedTime hai $title$noteClause. Non arrivare in ritardo, chiaro?"
        spokenTextState.value = reminderSpeech

        lifecycleScope.launch {
            ttsEngine.stopImmediately()
            val epoch = ttsEngine.beginNewSession()
            val gate = CompletableDeferred<Unit>().apply { complete(Unit) }
            ttsEngine.armPlaybackGate(epoch, gate)
            ttsEngine.enqueueSentence(reminderSpeech, epoch)
        }
    }

    private fun declineCall() {
        if (isFinishing || stopped) return
        stopRingtoneAndDismissNotification()
        lifecycleScope.launch {
            markEventNotifiedIfNeeded()?.join()
            finish()
        }
    }

    private fun endAnsweredCall() {
        stopRingtoneAndDismissNotification()
        ttsEngine.stopImmediately()
        finish()
    }

    override fun onDestroy() {
        stopRingtoneAndDismissNotification()
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_NOTIFICATION_ID = "extra_notification_id"

        fun createIntent(
            context: Context,
            eventId: Long,
            title: String,
            notes: String,
            eventEpochMillis: Long,
            notificationId: Int
        ): Intent = Intent(context, IncomingAmadeusCallActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(AmadeusCallScheduler.EXTRA_EVENT_ID, eventId)
            putExtra(AmadeusCallScheduler.EXTRA_EVENT_TITLE, title)
            putExtra(AmadeusCallScheduler.EXTRA_EVENT_NOTES, notes)
            putExtra(AmadeusCallScheduler.EXTRA_EVENT_EPOCH_MILLIS, eventEpochMillis)
            putExtra(EXTRA_NOTIFICATION_ID, notificationId)
        }
    }
}

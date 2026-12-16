package com.amadeus.kurisu.ui.screens.call

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.amadeus.kurisu.R
import com.amadeus.kurisu.assets.KurisuFrameCache
import com.amadeus.kurisu.core.mood.KurisuVisualState
import com.amadeus.kurisu.ui.components.KurisuHdAvatarStage
import com.amadeus.kurisu.ui.components.MoodIndicator
import com.amadeus.kurisu.ui.components.NovelSubtitles
import com.amadeus.kurisu.ui.components.WaveformVisualizer
import com.amadeus.kurisu.ui.components.crtScanlines
import com.amadeus.kurisu.ui.screens.main.MainViewModel
import com.amadeus.kurisu.ui.theme.AmadeusGreen
import com.amadeus.kurisu.ui.theme.DeepBlack
import com.amadeus.kurisu.ui.theme.ErrorRed
import com.amadeus.kurisu.ui.theme.TerminalGreen
import com.amadeus.kurisu.ui.theme.WarningAmber
import kotlinx.coroutines.delay

/**
 * Separate Kurisu Call Screen (Zero Linea Occupata).
 * Operates purely within Jetpack Compose and is completely decoupled from TelecomManager
 * and cellular dialers: user is NEVER marked busy on cellular network.
 */
@Composable
fun KurisuCallScreen(
    viewModel: MainViewModel,
    frameCache: KurisuFrameCache? = null,
    onEndCall: () -> Unit,
) {
    val visualState   by viewModel.visualState.collectAsStateWithLifecycle()
    val visualTarget  by viewModel.visualTarget.collectAsStateWithLifecycle()
    val pose          by viewModel.currentPose.collectAsStateWithLifecycle()
    val mood          by viewModel.currentMood.collectAsStateWithLifecycle()
    val waveform      by viewModel.waveformData.collectAsStateWithLifecycle()
    val isRealCallIn  by viewModel.isRealCallIncoming.collectAsStateWithLifecycle()
    val subtitle      by viewModel.currentSubtitle.collectAsStateWithLifecycle()
    val avatarBitmap  by viewModel.avatarBitmap.collectAsStateWithLifecycle()
    val muted         by viewModel.isMuted.collectAsStateWithLifecycle()

    DisposableEffect(Unit) {
        viewModel.startCallSession()
        onDispose {
            viewModel.endCallSession()
        }
    }

    // ── Call timer ────────────────────────────────────────────────────────────
    var totalSeconds by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1_000L)
            totalSeconds++
        }
    }
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    val timerText = "%02d:%02d".format(minutes, seconds)

    val callStatusText = when {
        muted                                       -> "MUTED ◈ $timerText"
        visualState == KurisuVisualState.LISTENING  -> "ASCOLTO ◈ $timerText"
        visualState == KurisuVisualState.THINKING   -> "PENSO ◈ $timerText"
        visualState == KurisuVisualState.REACTING   -> "REAZIONE ◈ $timerText"
        visualState == KurisuVisualState.SPEAKING   -> "IN VOCE ◈ $timerText"
        else                                        -> "CONNECTED ◈ $timerText"
    }
    val callStatusColor = when {
        muted -> ErrorRed
        visualState == KurisuVisualState.THINKING || visualState == KurisuVisualState.REACTING -> WarningAmber
        else -> TerminalGreen
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(DeepBlack)
            .crtScanlines(alpha = 0.08f),
    ) {
        // ── Layer 0: Shared HD Background ─────────────────────────────────────
        Image(
            painter = painterResource(id = R.drawable.bg_amadeus),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            alignment = Alignment.Center,
            modifier = Modifier.fillMaxSize(),
        )

        // ── Layer 1: Centered HD Kurisu anchored toward bottom behind subtitles ─
        KurisuHdAvatarStage(
            visualTarget = visualTarget,
            frameCache = frameCache,
            fallbackBitmap = avatarBitmap,
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.84f)
                .align(Alignment.BottomCenter)
                .padding(bottom = 112.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { viewModel.onAvatarTap() }
                ),
        )

        // ── Layer 2: Top Call Header & Mood Indicator ─────────────────────────
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color(0xCC050A05),
                            Color(0x66050A05),
                            Color.Transparent
                        )
                    )
                )
                .statusBarsPadding()
                .padding(top = 12.dp, bottom = 10.dp),
        ) {
            MoodIndicator(mood = mood, pose = pose)
            Spacer(Modifier.height(6.dp))
            Text(
                text       = "Makise Kurisu",
                color      = AmadeusGreen,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                fontSize   = 20.sp,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text       = callStatusText,
                color      = callStatusColor,
                fontFamily = FontFamily.Monospace,
                fontSize   = 13.sp,
            )
        }

        // ── Layer 3: Bottom Subtitles, Waveform & Call Controls ───────────────
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .navigationBarsPadding(),
        ) {
            NovelSubtitles(text = subtitle)

            WaveformVisualizer(
                amplitudes = waveform,
                modifier   = Modifier
                    .fillMaxWidth()
                    .height(36.dp)
                    .background(Color(0xCC0A150A)),
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xE0050A05))
                    .padding(horizontal = 32.dp, vertical = 18.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment     = Alignment.CenterVertically,
            ) {
                CallControlButton(
                    icon        = Icons.Filled.StopCircle,
                    tint        = TerminalGreen,
                    description = "Interrompi e ascolta",
                    onClick     = { viewModel.onTapToInterrupt() },
                )

                CallControlButton(
                    icon        = if (muted) Icons.Filled.MicOff else Icons.Filled.Mic,
                    tint        = if (muted) ErrorRed else AmadeusGreen,
                    description = if (muted) "Disattiva Muto" else "Attiva Muto",
                    onClick     = { viewModel.toggleCallMute() },
                )

                CallControlButton(
                    icon        = Icons.Filled.CallEnd,
                    tint        = ErrorRed,
                    description = "Chiudi chiamata",
                    onClick     = {
                        viewModel.endCallSession()
                        onEndCall()
                    },
                    background  = ErrorRed.copy(alpha = 0.18f),
                )
            }
        }

        // ── Layer 4: Incoming Real Call Overlay (<50ms interruption) ───────────
        AnimatedVisibility(
            visible = isRealCallIn,
            enter   = fadeIn(),
            exit    = fadeOut(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xEE1E0808)),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(24.dp)
                ) {
                    Text(
                        text       = "⚠ CHIAMATA REALE IN ARRIVO ⚠",
                        color      = ErrorRed,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        fontSize   = 20.sp,
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text       = "Kurisu si è messa in pausa e ha liberato la linea.",
                        color      = Color.White,
                        fontFamily = FontFamily.Monospace,
                        fontSize   = 14.sp,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text       = "Rispondi pure dal dialer di sistema.",
                        color      = TerminalGreen,
                        fontFamily = FontFamily.Monospace,
                        fontSize   = 12.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun CallControlButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color,
    description: String,
    onClick: () -> Unit,
    background: Color = tint.copy(alpha = 0.12f),
) {
    IconButton(
        onClick  = onClick,
        modifier = Modifier
            .size(58.dp)
            .background(color = background, shape = CircleShape)
            .border(width = 1.5.dp, color = tint, shape = CircleShape),
    ) {
        Icon(
            imageVector        = icon,
            contentDescription = description,
            tint               = tint,
            modifier           = Modifier.size(26.dp),
        )
    }
}

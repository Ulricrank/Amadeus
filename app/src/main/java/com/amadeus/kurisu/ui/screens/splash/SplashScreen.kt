package com.amadeus.kurisu.ui.screens.splash

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.amadeus.kurisu.R
import com.amadeus.kurisu.ui.components.crtScanlines
import com.amadeus.kurisu.ui.screens.main.MainViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private data class LogoFragment(
    val angleRad: Float,
    val startDistFactor: Float,
    val lengthPx: Float,
    val spinDeg: Float,
    val isCrimson: Boolean
)

/**
 * Amadeus Connection Screen (60 fps Compose procedural animation, ZERO intro GIF):
 * State Machine: Intro -> Ready -> Connecting -> Connected / Disconnected.
 */
@Composable
fun SplashScreen(
    viewModel: MainViewModel? = null,
    onComplete: () -> Unit = {},
    onExitApp: () -> Unit = {},
) {
    val connectionPhase by (viewModel?.connectionPhase?.collectAsStateWithLifecycle()
        ?: remember { mutableStateOf(ConnectionPhase.INTRO) })

    val coroutineScope = rememberCoroutineScope()
    var cancelFlashActive by remember { mutableStateOf(false) }

    // ── Procedural 60fps one-shot intro animatables ───────────────────────────
    val convergeProgress = remember {
        Animatable(if (connectionPhase == ConnectionPhase.INTRO) 0f else 1f)
    }
    val flashProgress = remember {
        Animatable(if (connectionPhase == ConnectionPhase.INTRO) 0f else 1f)
    }
    val logoAlpha = remember {
        Animatable(if (connectionPhase == ConnectionPhase.INTRO) 0f else 1f)
    }

    LaunchedEffect(connectionPhase) {
        if (connectionPhase == ConnectionPhase.INTRO) {
            convergeProgress.snapTo(0f)
            flashProgress.snapTo(0f)
            logoAlpha.snapTo(0f)

            // 1. Geometric orange-red fragments converge toward center (~0.70s)
            convergeProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 700, easing = FastOutSlowInEasing)
            )
            // 2. Crimson neon flash across logo (~0.45s)
            logoAlpha.snapTo(0.85f)
            flashProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 450, easing = LinearEasing)
            )
            // 3. Stabilize gold-amber amadeus_header_logo and transition -> READY
            logoAlpha.animateTo(1f, tween(durationMillis = 180))
            if (viewModel != null) {
                viewModel.onConnectionIntroComplete()
            } else {
                onComplete()
            }
        } else if (connectionPhase == ConnectionPhase.CONNECTED) {
            onComplete()
        }
    }

    // Subtle warm amber breathing pulse after logo stabilizes
    val infiniteTransition = rememberInfiniteTransition(label = "amadeus-logo-pulse")
    val warmPulse by infiniteTransition.animateFloat(
        initialValue = 0.22f,
        targetValue = 0.52f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "warm-amber-pulse"
    )

    val fragments = remember {
        List(18) { idx ->
            val angle = (idx * (2.0 * PI / 18.0)).toFloat()
            LogoFragment(
                angleRad = angle,
                startDistFactor = 0.85f + (idx % 3) * 0.28f,
                lengthPx = 28f + (idx % 4) * 14f,
                spinDeg = (idx * 37f) % 360f,
                isCrimson = idx % 2 == 0
            )
        }
    }

    val statusPromptText = when (connectionPhase) {
        ConnectionPhase.INTRO -> ""
        ConnectionPhase.READY -> "Connect to Kurisu?"
        ConnectionPhase.CONNECTING,
        ConnectionPhase.CONNECTED -> "Connecting..."
        ConnectionPhase.DISCONNECTED -> "Disconnected."
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .crtScanlines(alpha = 0.08f)
    ) {
        // Shared full-screen background (bg_amadeus, ContentScale.Crop centered)
        Image(
            painter = painterResource(id = R.drawable.bg_amadeus),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            alignment = Alignment.Center,
            modifier = Modifier.fillMaxSize()
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 28.dp, vertical = 48.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Spacer(Modifier.height(16.dp))

            // ── Upper Procedural Header Logo Stage ────────────────────────────
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(240.dp),
                contentAlignment = Alignment.Center
            ) {
                // 60fps Canvas: Converging shards + Crimson neon flash + Warm amber glow pulse
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val cx = size.width / 2f
                    val cy = size.height / 2f
                    val maxRadius = minOf(size.width, size.height) * 0.62f

                    // Stage 1: Converging geometric luminous orange-red fragments
                    val c = convergeProgress.value
                    if (c < 1f) {
                        val fadeInOut = if (c < 0.2f) c / 0.2f else 1f - ((c - 0.2f) / 0.8f) * 0.25f
                        fragments.forEach { frag ->
                            val r = maxRadius * frag.startDistFactor * (1f - c)
                            val px = cx + cos(frag.angleRad) * r
                            val py = cy + sin(frag.angleRad) * r
                            val shardColor = if (frag.isCrimson) {
                                Color(0xFFFF2A36).copy(alpha = fadeInOut.coerceIn(0f, 1f))
                            } else {
                                Color(0xFFFF9100).copy(alpha = fadeInOut.coerceIn(0f, 1f))
                            }

                            rotate(degrees = frag.spinDeg * (1f - c), pivot = Offset(px, py)) {
                                val path = Path().apply {
                                    moveTo(px - frag.lengthPx * 0.5f, py)
                                    lineTo(px + frag.lengthPx * 0.5f, py - frag.lengthPx * 0.22f)
                                    lineTo(px + frag.lengthPx * 0.25f, py + frag.lengthPx * 0.28f)
                                    close()
                                }
                                drawPath(
                                    path = path,
                                    color = shardColor,
                                    style = Stroke(width = 3.2f, cap = StrokeCap.Round)
                                )
                            }
                        }
                    }

                    // Stage 2: Crimson neon flash burst across the logo
                    val f = flashProgress.value
                    if (c >= 0.92f && f < 1f) {
                        val peak = sin(f * PI).toFloat().coerceIn(0f, 1f)
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    Color(0xFFFF1E38).copy(alpha = 0.72f * peak),
                                    Color(0xFFFF6D00).copy(alpha = 0.35f * peak),
                                    Color.Transparent
                                ),
                                center = Offset(cx, cy),
                                radius = maxRadius * (0.45f + 0.75f * f)
                            ),
                            center = Offset(cx, cy),
                            radius = maxRadius * (0.45f + 0.75f * f)
                        )
                        drawCircle(
                            color = Color(0xFFFF2A3D).copy(alpha = 0.85f * peak),
                            radius = maxRadius * (0.28f + 0.65f * f),
                            center = Offset(cx, cy),
                            style = Stroke(width = 5f * (1f - f * 0.5f))
                        )
                    }

                    // Stage 3: Stabilized warm gold-amber subtle constant pulse behind logo
                    if (connectionPhase != ConnectionPhase.INTRO || f >= 0.85f) {
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    Color(0xFFFFB300).copy(alpha = warmPulse * 0.42f),
                                    Color(0xFFFF6F00).copy(alpha = warmPulse * 0.16f),
                                    Color.Transparent
                                ),
                                center = Offset(cx, cy),
                                radius = maxRadius * 0.92f
                            ),
                            center = Offset(cx, cy),
                            radius = maxRadius * 0.92f
                        )
                    }
                }

                // HD Amadeus Header Logo (BlendMode.SrcOver with true alpha)
                val stabilizedPulseAlpha = if (connectionPhase == ConnectionPhase.INTRO) {
                    logoAlpha.value
                } else {
                    0.92f + (warmPulse - 0.22f) * 0.25f
                }

                if (stabilizedPulseAlpha > 0.01f) {
                    Image(
                        painter = painterResource(id = R.drawable.amadeus_header_logo),
                        contentDescription = "Amadeus System",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth(0.86f)
                            .height(200.dp)
                            .alpha(stabilizedPulseAlpha.coerceIn(0f, 1f))
                    )
                }
            }

            // ── Lower Connection Prompt + HD Buttons ──────────────────────────
            AnimatedVisibility(
                visible = connectionPhase != ConnectionPhase.INTRO,
                enter = fadeIn(animationSpec = tween(durationMillis = 250))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    // Left-aligned crisp white status text
                    Text(
                        text = statusPromptText,
                        color = Color.White,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Medium,
                        fontSize = 18.sp,
                        textAlign = TextAlign.Start,
                        style = TextStyle(
                            shadow = androidx.compose.ui.graphics.Shadow(
                                color = Color(0xCC000000),
                                offset = Offset(1.5f, 1.5f),
                                blurRadius = 4f
                            )
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 18.dp)
                    )

                    Spacer(Modifier.height(10.dp))

                    val canInteract = connectionPhase == ConnectionPhase.READY ||
                        connectionPhase == ConnectionPhase.DISCONNECTED
                    val isConnectLocked = connectionPhase == ConnectionPhase.CONNECTING ||
                        connectionPhase == ConnectionPhase.CONNECTED

                    // Centered CONNECT button (SrcOver, never Screen)
                    AmadeusImageButton(
                        unselectedRes = R.drawable.connect_unselect,
                        selectedRes = R.drawable.connect_select,
                        contentDescription = "CONNECT",
                        forceSelected = isConnectLocked,
                        enabled = canInteract,
                        onClick = { viewModel?.connectToKurisu() ?: onComplete() }
                    )

                    Spacer(Modifier.height(16.dp))

                    // Centered CANCEL button (briefly shows cancel_select -> Disconnected.)
                    AmadeusImageButton(
                        unselectedRes = R.drawable.cancel_unselect,
                        selectedRes = R.drawable.cancel_select,
                        contentDescription = "CANCEL",
                        forceSelected = cancelFlashActive,
                        enabled = connectionPhase != ConnectionPhase.CONNECTED,
                        onClick = {
                            if (connectionPhase == ConnectionPhase.DISCONNECTED) {
                                onExitApp()
                            } else {
                                coroutineScope.launch {
                                    cancelFlashActive = true
                                    delay(220L)
                                    cancelFlashActive = false
                                    viewModel?.cancelConnection()
                                }
                            }
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun AmadeusImageButton(
    unselectedRes: Int,
    selectedRes: Int,
    contentDescription: String,
    forceSelected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val resId = if (forceSelected || isPressed) selectedRes else unselectedRes

    Image(
        painter = painterResource(id = resId),
        contentDescription = contentDescription,
        contentScale = ContentScale.Fit,
        // Explicitly preserve SrcOver so the dark-crimson interior of *_select is never hollowed out
        colorFilter = null,
        alpha = if (enabled || forceSelected) 1f else 0.72f,
        modifier = Modifier
            .widthIn(min = 210.dp, max = 260.dp)
            .height(58.dp)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled || forceSelected,
                role = Role.Button,
                onClick = onClick
            )
    )
}

package com.amadeus.kurisu.ui.components

import android.graphics.Bitmap
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.amadeus.kurisu.assets.KurisuDrawableCatalog
import com.amadeus.kurisu.assets.KurisuFrameCache
import com.amadeus.kurisu.core.llm.KurisuPose
import com.amadeus.kurisu.core.mood.KurisuVisualTarget
import com.amadeus.kurisu.ui.theme.AmadeusGreen
import com.amadeus.kurisu.ui.theme.CardSurface
import com.amadeus.kurisu.ui.theme.DeepBlack
import com.amadeus.kurisu.ui.theme.ErrorRed
import com.amadeus.kurisu.ui.theme.MoodAnnoyed
import com.amadeus.kurisu.ui.theme.MoodBlush
import com.amadeus.kurisu.ui.theme.MoodNeutral
import com.amadeus.kurisu.ui.theme.MoodSmug
import com.amadeus.kurisu.ui.theme.MoodSurprised
import com.amadeus.kurisu.ui.theme.MoodThinking
import com.amadeus.kurisu.ui.theme.TerminalGreen
import com.amadeus.kurisu.ui.theme.WarningAmber
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

// ══════════════════════════════════════════════════════════════════════════════
// AmadeusCard
// ══════════════════════════════════════════════════════════════════════════════

/**
 * Base card surface for the Amadeus UI.
 * Border: 1 dp phosphor green. Background: dark surface. Padding: 12 dp.
 */
@Composable
fun AmadeusCard(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = modifier
            .border(
                width = 1.dp,
                color = AmadeusGreen,
                shape = RoundedCornerShape(4.dp),
            ),
        shape   = RoundedCornerShape(4.dp),
        color   = CardSurface,
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            content()
        }
    }
}

// ══════════════════════════════════════════════════════════════════════════════
// TelemetryBar
// ══════════════════════════════════════════════════════════════════════════════

/**
 * Horizontal status bar rendered as monospace text:
 * "RAM: 3.3 GB | THERMAL: OK | STATUS: IDLE"
 */
@Composable
fun TelemetryBar(
    ramMB: Long,
    peakRamMB: Long,
    thermalOk: Boolean,
    status: String,
    modifier: Modifier = Modifier,
) {
    val ramText = if (ramMB >= 1024L) {
        "%.1f GB".format(ramMB / 1024f)
    } else {
        "$ramMB MB"
    }
    val peakText = if (peakRamMB >= 1024L) {
        "%.1f GB".format(peakRamMB / 1024f)
    } else {
        "$peakRamMB MB"
    }
    val thermal = if (thermalOk) "OK" else "WARN"
    val thermalColor = if (thermalOk) TerminalGreen else WarningAmber

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(Color(0xCC050A05))
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "RAM: $ramText (PEAK $peakText)",
            color = AmadeusGreen,
            fontFamily = FontFamily.Monospace,
            fontSize = 10.sp,
        )
        Spacer(Modifier.width(8.dp))
        Text("│", color = TerminalGreen, fontFamily = FontFamily.Monospace, fontSize = 10.sp)
        Spacer(Modifier.width(8.dp))
        Text(
            text = "THERMAL: $thermal",
            color = thermalColor,
            fontFamily = FontFamily.Monospace,
            fontSize = 10.sp,
        )
        Spacer(Modifier.width(8.dp))
        Text("│", color = TerminalGreen, fontFamily = FontFamily.Monospace, fontSize = 10.sp)
        Spacer(Modifier.width(8.dp))
        Text(
            text = "STATUS: $status",
            color = AmadeusGreen,
            fontFamily = FontFamily.Monospace,
            fontSize = 10.sp,
        )
    }
}

// ══════════════════════════════════════════════════════════════════════════════
// MoodIndicator (12 expressions + Pose)
// ══════════════════════════════════════════════════════════════════════════════

/** Maps all 12 mood strings (plus legacy aliases) to their display colour. */
private fun moodColor(mood: String): Color = when (mood.uppercase()) {
    "NEUTRAL"              -> MoodNeutral
    "CURIOUS", "SURPRISED" -> MoodSurprised
    "THINKING"             -> MoodThinking
    "HAPPY"                -> Color(0xFF66FF99)
    "WINK", "SMUG"         -> MoodSmug
    "BLUSH"                -> MoodBlush
    "ANGRY"                -> ErrorRed
    "ANNOYED"              -> MoodAnnoyed
    "DEADPAN"              -> Color(0xFF9FB8AD)
    "SERIOUS"              -> Color(0xFFFFBB33)
    "TIRED"                -> Color(0xFF8AA096)
    "SAD"                  -> Color(0xFF64B5F6)
    else                   -> MoodNeutral
}

/**
 * Coloured pill that shows the current pose and emotional state of Kurisu.
 */
@Composable
fun MoodIndicator(
    mood: String,
    modifier: Modifier = Modifier,
    pose: KurisuPose? = null,
) {
    val color = moodColor(mood)
    val label = if (pose != null) {
        "[${pose.name}][MOOD:${mood.uppercase()}]"
    } else {
        "[MOOD:${mood.uppercase()}]"
    }
    Box(
        modifier = modifier
            .background(color = color.copy(alpha = 0.22f), shape = RoundedCornerShape(4.dp))
            .border(width = 1.dp, color = color, shape = RoundedCornerShape(4.dp))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text       = label,
            color      = color,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            fontSize   = 11.sp,
        )
    }
}

// ══════════════════════════════════════════════════════════════════════════════
// NovelSubtitles (typewriter)
// ══════════════════════════════════════════════════════════════════════════════

/**
 * Visual-novel-style semi-transparent subtitle bar at the bottom of a container.
 * Text is revealed character-by-character (typewriter effect) whenever [text] changes.
 */
@Composable
fun NovelSubtitles(
    text: String,
    modifier: Modifier = Modifier,
) {
    var displayed by remember { mutableStateOf("") }

    LaunchedEffect(text) {
        if (text.isEmpty()) {
            displayed = ""
            return@LaunchedEffect
        }
        val startIndex = if (displayed.isNotEmpty() && text.startsWith(displayed)) {
            displayed.length
        } else {
            displayed = ""
            0
        }
        for (i in startIndex until text.length) {
            displayed = text.substring(0, i + 1)
            delay(18L)
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(Color(0xBB000000))
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Text(
            text       = displayed,
            color      = Color.White,
            fontFamily = FontFamily.Monospace,
            fontSize   = 14.sp,
            lineHeight = 20.sp,
        )
    }
}

// ══════════════════════════════════════════════════════════════════════════════
// WaveformVisualizer
// ══════════════════════════════════════════════════════════════════════════════

/**
 * Canvas-based waveform bar chart.
 * Bars are centred vertically and coloured with phosphor green.
 */
@Composable
fun WaveformVisualizer(
    amplitudes: List<Float>,
    modifier: Modifier = Modifier,
) {
    val animated = remember(amplitudes.size) {
        List(amplitudes.size) { Animatable(0f) }
    }

    LaunchedEffect(amplitudes) {
        animated.forEachIndexed { i, anim ->
            val target = amplitudes.getOrElse(i) { 0f }.coerceIn(0f, 1f)
            anim.animateTo(target, tween(80))
        }
    }

    Canvas(modifier = modifier.fillMaxWidth().height(48.dp)) {
        if (amplitudes.isEmpty()) return@Canvas
        val barWidth = size.width / amplitudes.size.coerceAtLeast(1)
        val barGap   = barWidth * 0.2f

        animated.forEachIndexed { i, anim ->
            val barH = anim.value * size.height
            val x    = i * barWidth + barGap / 2f
            drawRect(
                color   = AmadeusGreen,
                topLeft = Offset(x, (size.height - barH) / 2f),
                size    = Size(barWidth - barGap, barH),
            )
        }
    }
}

// ══════════════════════════════════════════════════════════════════════════════
// KurisuHdAvatarStage (5-State Double-Pose & Talking Frame Sequencer + Crossfade)
// ══════════════════════════════════════════════════════════════════════════════

/**
 * Renders Kurisu centered and anchored toward the bottom above the subtitle bar,
 * with smooth 200ms Crossfade transitions between static poses/expressions and
 * crisp ~10 fps talking-frame playback backed by [KurisuFrameCache].
 */
@Composable
fun KurisuHdAvatarStage(
    visualTarget: KurisuVisualTarget,
    frameCache: KurisuFrameCache? = null,
    fallbackBitmap: Bitmap? = null,
    modifier: Modifier = Modifier,
) {
    val transitionKey = when (visualTarget) {
        is KurisuVisualTarget.Static -> "static:${visualTarget.drawableName}"
        is KurisuVisualTarget.Talking -> "talking:${visualTarget.pose.name}:${visualTarget.frameNames.firstOrNull().orEmpty()}"
    }

    Crossfade(
        targetState = transitionKey,
        animationSpec = tween(durationMillis = 200),
        label = "kurisu-pose-crossfade",
        modifier = modifier,
    ) { key ->
        if (key.startsWith("talking:") && visualTarget is KurisuVisualTarget.Talking) {
            TalkingSequenceLayer(
                frames = visualTarget.frameNames,
                fallbackStaticName = visualTarget.fallbackStaticName,
                fps = visualTarget.fps,
                frameCache = frameCache,
                fallbackBitmap = fallbackBitmap,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            val drawableName = key.removePrefix("static:")
            StaticKurisuLayer(
                drawableName = drawableName,
                frameCache = frameCache,
                fallbackBitmap = fallbackBitmap,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
private fun StaticKurisuLayer(
    drawableName: String,
    frameCache: KurisuFrameCache?,
    fallbackBitmap: Bitmap?,
    modifier: Modifier = Modifier,
) {
    val cachedBitmap by produceState<Bitmap?>(initialValue = null, drawableName, frameCache) {
        value = if (frameCache != null) {
            withContext(Dispatchers.IO) { frameCache.getOrLoad(drawableName) }
        } else {
            null
        }
    }
    val resId = remember(drawableName) { KurisuDrawableCatalog.getDrawableId(drawableName) }

    Box(modifier = modifier, contentAlignment = Alignment.BottomCenter) {
        when {
            cachedBitmap != null -> {
                Image(
                    bitmap = cachedBitmap!!.asImageBitmap(),
                    contentDescription = "Makise Kurisu ($drawableName)",
                    contentScale = ContentScale.Fit,
                    alignment = Alignment.BottomCenter,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            resId != null -> {
                Image(
                    painter = painterResource(id = resId),
                    contentDescription = "Makise Kurisu ($drawableName)",
                    contentScale = ContentScale.Fit,
                    alignment = Alignment.BottomCenter,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            fallbackBitmap != null -> {
                Image(
                    bitmap = fallbackBitmap.asImageBitmap(),
                    contentDescription = "Makise Kurisu",
                    contentScale = ContentScale.Fit,
                    alignment = Alignment.BottomCenter,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            else -> {
                LipSyncAvatar(
                    mood = "NEUTRAL",
                    amplitude = 0f,
                    modifier = Modifier.fillMaxSize(0.6f).align(Alignment.Center),
                )
            }
        }
    }
}

@Composable
private fun TalkingSequenceLayer(
    frames: List<String>,
    fallbackStaticName: String,
    fps: Int,
    frameCache: KurisuFrameCache?,
    fallbackBitmap: Bitmap?,
    modifier: Modifier = Modifier,
) {
    var frameIndex by remember(frames) { mutableIntStateOf(0) }

    // Preload sequence frames off the UI thread so 10 fps frame swaps never hitch
    LaunchedEffect(frames, frameCache) {
        if (frameCache != null && frames.isNotEmpty()) {
            withContext(Dispatchers.IO) {
                frameCache.preloadSequence(frames)
            }
        }
    }

    LaunchedEffect(frames, fps) {
        if (frames.isEmpty()) return@LaunchedEffect
        val stepMs = (1000L / fps.coerceIn(4, 24))
        while (isActive) {
            delay(stepMs)
            frameIndex = (frameIndex + 1) % frames.size
        }
    }

    val currentName = frames.getOrElse(frameIndex) { fallbackStaticName }
    val loadedBitmap by produceState<Bitmap?>(initialValue = null, currentName, frameCache) {
        value = if (frameCache != null) {
            withContext(Dispatchers.IO) { frameCache.getOrLoad(currentName) }
        } else {
            null
        }
    }
    val resId = remember(currentName) { KurisuDrawableCatalog.getDrawableId(currentName) }

    Box(modifier = modifier, contentAlignment = Alignment.BottomCenter) {
        when {
            loadedBitmap != null -> {
                Image(
                    bitmap = loadedBitmap!!.asImageBitmap(),
                    contentDescription = "Makise Kurisu speaking",
                    contentScale = ContentScale.Fit,
                    alignment = Alignment.BottomCenter,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            resId != null -> {
                Image(
                    painter = painterResource(id = resId),
                    contentDescription = "Makise Kurisu speaking",
                    contentScale = ContentScale.Fit,
                    alignment = Alignment.BottomCenter,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            else -> {
                StaticKurisuLayer(
                    drawableName = fallbackStaticName,
                    frameCache = frameCache,
                    fallbackBitmap = fallbackBitmap,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

// ══════════════════════════════════════════════════════════════════════════════
// LipSyncAvatar (kept for vector fallback & backward compatibility)
// ══════════════════════════════════════════════════════════════════════════════

@Composable
fun LipSyncAvatar(
    mood: String,
    amplitude: Float,
    bitmap: Bitmap? = null,
    spriteMap: Map<String, Bitmap?> = emptyMap(),
    modifier: Modifier = Modifier,
) {
    val mouthState = when {
        amplitude < 0.15f -> 1
        amplitude < 0.45f -> 2
        else              -> 3
    }

    val bodyKey  = "mood_${mood.lowercase()}"
    val mouthKey = when (mouthState) {
        1 -> "mouth_closed"
        2 -> "mouth_half"
        else -> "mouth_open"
    }

    val currentBitmap = bitmap
        ?: spriteMap["kurisu_${mood.lowercase()}$mouthState"]
        ?: spriteMap[bodyKey]

    val mouthBitmap = if (bitmap == null) spriteMap[mouthKey] else null

    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        if (currentBitmap != null) {
            Image(
                bitmap             = currentBitmap.asImageBitmap(),
                contentDescription = "Kurisu avatar ($mood)",
                contentScale       = ContentScale.Fit,
                modifier           = Modifier.matchParentSize(),
            )
        } else {
            Canvas(modifier = Modifier.matchParentSize()) {
                val cx = size.width / 2f
                val cy = size.height / 2f
                val r  = minOf(cx, cy) * 0.85f

                drawCircle(
                    color = AmadeusGreen,
                    radius = r,
                    center = Offset(cx, cy),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.5f)
                )

                val eyeOffset = if (mood.equals("ANNOYED", true)) r * 0.18f else r * 0.15f
                drawCircle(color = AmadeusGreen, radius = r * 0.08f, center = Offset(cx - r * 0.28f, cy - eyeOffset))
                drawCircle(color = AmadeusGreen, radius = r * 0.08f, center = Offset(cx + r * 0.28f, cy - eyeOffset))

                val mouthWidth = r * (0.35f + amplitude * 0.15f)
                val mouthY     = cy + r * 0.26f
                if (mouthState == 1) {
                    drawLine(color = AmadeusGreen, start = Offset(cx - mouthWidth, mouthY), end = Offset(cx + mouthWidth, mouthY), strokeWidth = 3f)
                } else {
                    val mouthHeight = r * (0.10f * mouthState)
                    drawArc(
                        color = AmadeusGreen,
                        startAngle = 0f,
                        sweepAngle = 180f,
                        useCenter = false,
                        topLeft = Offset(cx - mouthWidth, mouthY - mouthHeight / 2f),
                        size = Size(mouthWidth * 2f, mouthHeight),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(width = 3f)
                    )
                }
            }
        }

        if (mouthBitmap != null && currentBitmap == spriteMap[bodyKey]) {
            Image(
                bitmap             = mouthBitmap.asImageBitmap(),
                contentDescription = "Mouth ($mouthKey)",
                contentScale       = ContentScale.Fit,
                modifier           = Modifier.matchParentSize(),
            )
        }
    }
}

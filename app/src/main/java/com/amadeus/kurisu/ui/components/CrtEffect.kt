package com.amadeus.kurisu.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.delay
import kotlin.random.Random

// ── CRT Scanlines modifier ────────────────────────────────────────────────────
/**
 * Overlays evenly-spaced horizontal scanlines on top of the composable's
 * normal content, giving a classic CRT / phosphor-screen look.
 *
 * @param alpha  Opacity of the scanline strips (default 0.08f — subtle).
 * @param spacing Pixel gap between the top of successive scanline rows (default 4f).
 */
fun Modifier.crtScanlines(
    alpha: Float = 0.08f,
    spacing: Float = 4f,
): Modifier = this.drawWithContent {
    // Draw the composable's own content first.
    drawContent()

    // Overlay semi-transparent horizontal bars every [spacing] pixels.
    val lineColor = Color(0xFF000000).copy(alpha = alpha)
    var y = 0f
    while (y < size.height) {
        drawRect(
            color  = lineColor,
            topLeft = Offset(0f, y),
            size   = androidx.compose.ui.geometry.Size(size.width, 2f),
        )
        y += spacing
    }
}

// ── CRT Glitch effect ─────────────────────────────────────────────────────────
/**
 * Periodically shifts the content horizontally by a small random amount,
 * simulating the brief glitch artefacts visible on CRT / composite-video
 * displays.
 *
 * The glitch fires every 3–8 seconds, lasts 50–100 ms, and disappears.
 *
 * @param enabled When false the content is rendered normally (no glitch).
 * @param content The composable tree to apply the effect to.
 */
@Composable
fun CrtGlitch(
    enabled: Boolean,
    content: @Composable () -> Unit,
) {
    val offsetX = remember { Animatable(0f) }

    if (enabled) {
        LaunchedEffect(Unit) {
            while (true) {
                // Wait a random interval before the next glitch.
                val idleMs = Random.nextLong(3_000L, 8_000L)
                delay(idleMs)

                // Snap to a random horizontal offset (±8–20 px).
                val glitchPx   = Random.nextFloat() * 24f - 12f   // –12 … +12 px
                val durationMs = Random.nextInt(50, 101)           // 50–100 ms

                offsetX.snapTo(glitchPx)
                delay(durationMs.toLong())
                // Snap back to zero.
                offsetX.animateTo(0f, animationSpec = tween(durationMillis = 80))
            }
        }
    }

    // Apply the animated translationX to the content subtree.
    androidx.compose.foundation.layout.Box(
        modifier = Modifier.graphicsLayer {
            translationX = if (enabled) offsetX.value else 0f
        }
    ) {
        content()
    }
}

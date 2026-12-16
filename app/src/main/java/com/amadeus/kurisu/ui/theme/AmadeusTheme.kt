package com.amadeus.kurisu.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

// ── Amadeus dark colour scheme ────────────────────────────────────────────────
private val AmadeusDarkColorScheme = darkColorScheme(
    primary            = AmadeusGreen,
    onPrimary          = DeepBlack,
    primaryContainer   = AmbientGreen,
    onPrimaryContainer = AmadeusGreen,

    secondary          = TerminalGreen,
    onSecondary        = DeepBlack,
    secondaryContainer = Color(0xFF0D2B0D),
    onSecondaryContainer = TerminalGreen,

    tertiary           = InfoCyan,
    onTertiary         = DeepBlack,
    tertiaryContainer  = Color(0xFF003333),
    onTertiaryContainer = InfoCyan,

    error              = ErrorRed,
    onError            = DeepBlack,
    errorContainer     = Color(0xFF3D0000),
    onErrorContainer   = ErrorRed,

    background         = DeepBlack,
    onBackground       = AmadeusGreen,

    surface            = SurfaceDark,
    onSurface          = AmadeusGreen,
    surfaceVariant     = Color(0xFF112211),
    onSurfaceVariant   = TerminalGreen,

    outline            = AmbientGreen,
    outlineVariant     = Color(0xFF1A3A1A),
    scrim              = Color(0xBB000000),

    inverseSurface     = AmadeusGreen,
    inverseOnSurface   = DeepBlack,
    inversePrimary     = AmbientGreen,
)

// ── Extra theme data accessible via CompositionLocal ─────────────────────────
data class AmadeusExtras(
    val scanlineAlpha: Float = 0.08f,
    val glitchEnabled: Boolean = true,
    val phosphorGlow: Color = PhosphorGlow,
    val warningAmber: Color = WarningAmber,
    val moodColors: Map<String, Color> = mapOf(
        "NEUTRAL"   to MoodNeutral,
        "CURIOUS"   to MoodSurprised,
        "THINKING"  to MoodThinking,
        "HAPPY"     to Color(0xFF66FF99),
        "WINK"      to MoodSmug,
        "BLUSH"     to MoodBlush,
        "ANGRY"     to ErrorRed,
        "ANNOYED"   to MoodAnnoyed,
        "DEADPAN"   to Color(0xFF9FB8AD),
        "SERIOUS"   to Color(0xFFFFBB33),
        "TIRED"     to Color(0xFF8AA096),
        "SAD"       to Color(0xFF64B5F6),
        "SMUG"      to MoodSmug,
        "SURPRISED" to MoodSurprised,
    ),
)

val LocalAmadeusExtras = staticCompositionLocalOf { AmadeusExtras() }

// ── Root composable ───────────────────────────────────────────────────────────
@Composable
fun AmadeusTheme(
    extras: AmadeusExtras = AmadeusExtras(),
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(LocalAmadeusExtras provides extras) {
        MaterialTheme(
            colorScheme = AmadeusDarkColorScheme,
            typography  = AmadeusTypography,
            content     = content,
        )
    }
}

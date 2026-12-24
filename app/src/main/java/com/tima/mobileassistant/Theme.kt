package com.tima.mobileassistant

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** One grey ramp and one contrast colour with a darker and a lighter shade. No other hue anywhere. */
object Palette {
    val Onyx = Color(0xFF131316)
    val ShadowGrey = Color(0xFF1C1C21)
    val ShadowGrey2 = Color(0xFF26262C)
    val Graphite = Color(0xFF2F3037)
    val Gunmetal = Color(0xFF393A41)
    val DimGrey = Color(0xFF6A6B70)
    val Silver = Color(0xFFA5A5A5)
    val WhiteSmoke = Color(0xFFF2F2F2)

    val Accent = Color(0xFF0E8296)
    val AccentLow = Color(0xFF0A5A67)
    val AccentHigh = Color(0xFF12AAC5)
}

private val Colors = with(Palette) {
    darkColorScheme(
        // The lighter shade, because the same role also colours text on dark grey.
        primary = AccentHigh, onPrimary = Onyx,
        primaryContainer = AccentLow, onPrimaryContainer = WhiteSmoke,
        secondary = Silver, onSecondary = Onyx,
        secondaryContainer = Gunmetal, onSecondaryContainer = WhiteSmoke,
        tertiary = AccentHigh, onTertiary = Onyx,
        tertiaryContainer = AccentLow, onTertiaryContainer = WhiteSmoke,
        error = AccentHigh, onError = Onyx,
        errorContainer = AccentLow, onErrorContainer = WhiteSmoke,
        background = Onyx, onBackground = WhiteSmoke,
        surface = ShadowGrey, onSurface = WhiteSmoke,
        surfaceVariant = Gunmetal, onSurfaceVariant = Silver,
        surfaceTint = AccentHigh,
        inverseSurface = WhiteSmoke, inverseOnSurface = Onyx, inversePrimary = AccentLow,
        surfaceDim = Onyx, surfaceBright = Gunmetal,
        surfaceContainerLowest = Onyx, surfaceContainerLow = ShadowGrey, surfaceContainer = ShadowGrey,
        surfaceContainerHigh = ShadowGrey2, surfaceContainerHighest = Gunmetal,
        outline = DimGrey, outlineVariant = Graphite,
        scrim = Onyx,
    )
}

private val Rounded = Shapes(
    extraSmall = RoundedCornerShape(14.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(22.dp),
)

@Composable
fun AppTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = Colors, shapes = Rounded, content = content)

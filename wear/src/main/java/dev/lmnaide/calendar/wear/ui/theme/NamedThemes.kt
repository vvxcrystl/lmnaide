package dev.lmnaide.calendar.wear.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import androidx.wear.compose.material3.ColorScheme

const val CHRISTMAS = "CHRISTMAS"

/**
 * The dark scheme of one of the phone's named themes, on pure black. Null for Material You, and for
 * a theme this version doesn't know. The colors match the phone's `ui/theme/AppThemes.kt`.
 */
fun namedColorScheme(themeName: String): ColorScheme? = when (themeName) {
    "LEMONADE" -> palette(0xFFEBDD68, 0xFF171609)
    "JET_BLACK" -> JetBlackColors
    "BLUSH" -> palette(0xFFFF6FA8, 0xFF190B13)
    "AMETHYST" -> palette(0xFFB78CFF, 0xFF120B1D)
    "FOREST" -> palette(0xFF6FD39B, 0xFF0F1511)
    "OCEAN" -> palette(0xFF63B3F0, 0xFF0C1519)
    "EMBER" -> palette(0xFFFFA06B, 0xFF17100D)
    CHRISTMAS -> palette(0xFFFF5154, 0xFF0D1410).copy(
        tertiary = Color(0xFF6FCF8E),
        tertiaryDim = Color(0xFF6FCF8E).dim(),
        onTertiary = Color(0xFF00391B),
        tertiaryContainer = Color(0xFF1C4A2E),
        onTertiaryContainer = Color(0xFFC8F2D4),
    )
    else -> null
}

private val JetBlackColors = ColorScheme(
    primary = Color.White,
    primaryDim = Color.White.dim(),
    primaryContainer = Color.Black,
    onPrimary = Color.Black,
    onPrimaryContainer = Color.White,
    secondary = Color.White,
    secondaryDim = Color.White.dim(),
    secondaryContainer = Color.Black,
    onSecondary = Color.Black,
    onSecondaryContainer = Color.White,
    tertiary = Color.White,
    tertiaryDim = Color.White.dim(),
    tertiaryContainer = Color.Black,
    onTertiary = Color.Black,
    onTertiaryContainer = Color.White,
    surfaceContainerLow = Color.Black,
    surfaceContainer = Color.Black,
    surfaceContainerHigh = Color.Black,
    onSurface = Color.White,
    onSurfaceVariant = Color(0xFFCCCCCC),
    outline = Color(0xFF808080),
    outlineVariant = Color(0xFF333333),
    background = Color.Black,
    onBackground = Color.White,
    error = Color(0xFFFFB4AB),
    errorDim = Color(0xFFFFB4AB).dim(),
    errorContainer = Color.Black,
    onError = Color.Black,
    onErrorContainer = Color(0xFFFFB4AB),
)

/** The phone's dark palette. [background] only tints the surfaces, because the watch's own is black. */
private fun palette(primary: Long, background: Long): ColorScheme {
    val p = Color(primary)
    val bg = Color(background)
    val ink = Color(0xFFE6E4EA)
    fun tint(amount: Float) = lerp(bg, p, amount)
    val onPrimary = lerp(p, Color.Black, 0.78f)
    val secondary = lerp(p, ink, 0.25f)
    val tertiary = p.shiftHue(55f)
    return ColorScheme(
        primary = p,
        primaryDim = p.dim(),
        primaryContainer = tint(0.4f),
        onPrimary = onPrimary,
        onPrimaryContainer = lerp(p, Color.White, 0.8f),
        secondary = secondary,
        secondaryDim = secondary.dim(),
        secondaryContainer = tint(0.24f),
        onSecondary = onPrimary,
        onSecondaryContainer = ink,
        tertiary = tertiary,
        tertiaryDim = tertiary.dim(),
        tertiaryContainer = lerp(bg, tertiary, 0.34f),
        onTertiary = lerp(tertiary, Color.Black, 0.78f),
        onTertiaryContainer = lerp(tertiary, Color.White, 0.8f),
        surfaceContainerLow = tint(0.03f),
        surfaceContainer = tint(0.06f),
        surfaceContainerHigh = tint(0.09f),
        onSurface = ink,
        onSurfaceVariant = lerp(ink, bg, 0.25f),
        outline = lerp(ink, bg, 0.5f),
        outlineVariant = lerp(ink, bg, 0.75f),
        background = Color.Black,
        onBackground = ink,
        error = Color(0xFFF2B8B5),
        errorDim = Color(0xFFEC928E),
        errorContainer = Color(0xFF8C1D18),
        onError = Color(0xFF601410),
        onErrorContainer = Color(0xFFF9DEDC),
    )
}

/** Wear's dim roles have no phone counterpart. */
private fun Color.dim() = lerp(this, Color.Black, 0.18f)

private fun Color.shiftHue(degrees: Float): Color {
    val hsl = FloatArray(3)
    ColorUtils.colorToHSL(toArgb(), hsl)
    hsl[0] = (hsl[0] + degrees) % 360f
    return Color(ColorUtils.HSLToColor(hsl))
}

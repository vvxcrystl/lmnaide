package dev.lmnaide.calendar.wear.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.wear.compose.foundation.CurvedTextStyle
import androidx.wear.compose.material3.ColorScheme
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Typography
import androidx.wear.compose.material3.dynamicColorScheme
import dev.lmnaide.calendar.wear.R

/** Google's GM3 dark baseline on pure black. Tiles use the same values in `tiles/TileCommon.kt`. */
private val BaselineColors = ColorScheme(
    primary = Color(0xFFA8C7FA),
    primaryDim = Color(0xFF7CACF8),
    primaryContainer = Color(0xFF0842A0),
    onPrimary = Color(0xFF062E6F),
    onPrimaryContainer = Color(0xFFD3E3FD),
    secondary = Color(0xFF7FCFFF),
    secondaryDim = Color(0xFF5AB3F0),
    secondaryContainer = Color(0xFF004A77),
    onSecondary = Color(0xFF003355),
    onSecondaryContainer = Color(0xFFC2E7FF),
    tertiary = Color(0xFF6DD58C),
    tertiaryDim = Color(0xFF37BE5F),
    tertiaryContainer = Color(0xFF0F5223),
    onTertiary = Color(0xFF0A3818),
    onTertiaryContainer = Color(0xFFC4EED0),
    surfaceContainerLow = Color(0xFF1B1B1B),
    surfaceContainer = Color(0xFF1E1F20),
    surfaceContainerHigh = Color(0xFF282A2C),
    onSurface = Color(0xFFE3E3E3),
    onSurfaceVariant = Color(0xFFC4C7C5),
    outline = Color(0xFF8E918F),
    outlineVariant = Color(0xFF444746),
    background = Color.Black,
    onBackground = Color(0xFFE3E3E3),
    error = Color(0xFFF2B8B5),
    errorDim = Color(0xFFEC928E),
    errorContainer = Color(0xFF8C1D18),
    onError = Color(0xFF601410),
    onErrorContainer = Color(0xFFF9DEDC),
)

private fun googleSans(weight: Int) = Font(
    R.font.google_sans_flex,
    weight = FontWeight(weight),
    variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
)

internal val GoogleSans = FontFamily(googleSans(400), googleSans(500), googleSans(600), googleSans(700))

private fun TextStyle.sans() = copy(fontFamily = GoogleSans)

private fun CurvedTextStyle.sans() = copy(fontFamily = GoogleSans)

// The defaults name their own family, so passing defaultFontFamily wouldn't replace it.
private val WearTypography = Typography().run {
    copy(
        arcLarge = arcLarge.sans(),
        arcMedium = arcMedium.sans(),
        arcSmall = arcSmall.sans(),
        displayLarge = displayLarge.sans(),
        displayMedium = displayMedium.sans(),
        displaySmall = displaySmall.sans(),
        titleLarge = titleLarge.sans(),
        titleMedium = titleMedium.sans(),
        titleSmall = titleSmall.sans(),
        labelLarge = labelLarge.sans(),
        labelMedium = labelMedium.sans(),
        labelSmall = labelSmall.sans(),
        bodyLarge = bodyLarge.sans(),
        bodyMedium = bodyMedium.sans(),
        bodySmall = bodySmall.sans(),
        bodyExtraSmall = bodyExtraSmall.sans(),
        numeralExtraLarge = numeralExtraLarge.sans(),
        numeralLarge = numeralLarge.sans(),
        numeralMedium = numeralMedium.sans(),
        numeralSmall = numeralSmall.sans(),
        numeralExtraSmall = numeralExtraSmall.sans(),
    )
}

/** [themeName] is the theme picked on the phone. */
@Composable
fun WearCalendarTheme(themeName: String, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val colors = remember(context, themeName) {
        namedColorScheme(themeName) ?: dynamicColorScheme(context) ?: BaselineColors
    }
    MaterialTheme(colorScheme = colors, typography = WearTypography, content = content)
}

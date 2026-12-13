package app.geckobrowser.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.geckobrowser.data.Prefs

val Accents = listOf(0xFF6C5CE7, 0xFF0984E3, 0xFF00B894, 0xFFE17055, 0xFFD63031, 0xFFE84393, 0xFFFDCB6E, 0xFF2D3436)

data class UiFlags(val reduceMotion: Boolean, val compact: Boolean, val toolbarBottom: Boolean, val dark: Boolean)
val LocalUiFlags = staticCompositionLocalOf { UiFlags(false, false, true, false) }

/** Status colours for the three tab states, used everywhere so they read the same. */
object StateColors {
    val live = Color(0xFF00B894)
    val suspended = Color(0xFFFDCB6E)
    val archived = Color(0xFF74B9FF)
    val danger = Color(0xFFE5484D)
    val warning = Color(0xFFF0A020)
}

private fun scheme(accent: Color, dark: Boolean, highContrast: Boolean): ColorScheme {
    return if (dark) {
        val bg = if (highContrast) Color.Black else Color(0xFF0E0F13)
        darkColorScheme(
            primary = accent, onPrimary = Color.White,
            primaryContainer = accent.copy(alpha = 0.28f).compositeOver(bg), onPrimaryContainer = Color.White,
            secondary = Color(0xFF81ECEC), onSecondary = Color.Black,
            secondaryContainer = Color(0xFF23262E), onSecondaryContainer = Color(0xFFE6E8EE),
            background = bg, onBackground = Color(0xFFECEDF2),
            surface = bg, onSurface = Color(0xFFECEDF2),
            surfaceVariant = Color(0xFF1C1E25), onSurfaceVariant = if (highContrast) Color.White else Color(0xFFA9ADBA),
            surfaceContainer = Color(0xFF16181E), surfaceContainerHigh = Color(0xFF1D2028), surfaceContainerHighest = Color(0xFF252833),
            surfaceContainerLow = Color(0xFF121318), surfaceContainerLowest = Color(0xFF0A0B0E),
            outline = Color(0xFF3A3E4A), outlineVariant = Color(0xFF2A2D36),
            error = StateColors.danger,
        )
    } else {
        val bg = Color(0xFFF7F7FB)
        lightColorScheme(
            primary = accent, onPrimary = Color.White,
            primaryContainer = accent.copy(alpha = 0.14f).compositeOver(Color.White), onPrimaryContainer = Color(0xFF1B1B2F),
            secondary = Color(0xFF00897B), onSecondary = Color.White,
            secondaryContainer = Color(0xFFE9EAF2), onSecondaryContainer = Color(0xFF1B1B2F),
            background = bg, onBackground = Color(0xFF15161C),
            surface = bg, onSurface = Color(0xFF15161C),
            surfaceVariant = Color(0xFFECEDF4), onSurfaceVariant = if (highContrast) Color.Black else Color(0xFF5D6170),
            surfaceContainer = Color.White, surfaceContainerHigh = Color(0xFFF0F1F7), surfaceContainerHighest = Color(0xFFE6E8F0),
            surfaceContainerLow = Color(0xFFFBFBFE), surfaceContainerLowest = Color.White,
            outline = Color(0xFFCDD0DB), outlineVariant = Color(0xFFE3E5EC),
            error = StateColors.danger,
        )
    }
}

private val AppTypography = Typography(
    headlineLarge = TextStyle(fontSize = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
    headlineMedium = TextStyle(fontSize = 24.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp),
    headlineSmall = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold),
    titleLarge = TextStyle(fontSize = 19.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
    titleSmall = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 22.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 16.sp),
    labelLarge = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.3.sp),
)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp), small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp), extraLarge = RoundedCornerShape(32.dp),
)

@Composable
fun BrowserTheme(prefs: Prefs, forcePrivate: Boolean = false, content: @Composable () -> Unit) {
    val dark = forcePrivate || when (prefs.theme) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
    val accent = if (forcePrivate) Color(0xFFA29BFE) else Color(prefs.accent)
    androidx.compose.runtime.CompositionLocalProvider(
        LocalUiFlags provides UiFlags(prefs.reduceMotion, prefs.layout == "compact", prefs.toolbarBottom, dark),
    ) {
        MaterialTheme(colorScheme = scheme(accent, dark, prefs.highContrast), typography = AppTypography, shapes = AppShapes, content = content)
    }
}

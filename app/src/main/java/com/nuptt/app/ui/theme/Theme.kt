package com.nuptt.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import java.util.Locale

// Holds the Android system fontScale before NuPTT applies its user-selected UI font scale preset.
val LocalBaseFontScale = staticCompositionLocalOf<Float?> { null }

/**
 * Restores the unscaled (system) fontScale for regions that manage their own explicit font sizing
 * (e.g. article body / push comments controlled by `articleFontSizeSp`, or 80-column board mode).
 */
@Composable
fun ProvideBaseFontScale(content: @Composable () -> Unit) {
    val baseFontScale = LocalBaseFontScale.current
    if (baseFontScale == null) {
        content()
    } else {
        val current = LocalDensity.current
        CompositionLocalProvider(
            LocalDensity provides Density(density = current.density, fontScale = baseFontScale),
            content = content
        )
    }
}

// NuPTT distinct dark palette: Midnight Charcoal + Warm Amber
val NuPttTopBlue = Color(0xFF1E222B)
val NuPttTopBlueDark = Color(0xFF151820)
val NuPttSearchBarBg = Color(0xFF2B303D)
val NuPttArticleHeaderBg = Color(0xFF1A1E27)
val NuPttBgDark = Color(0xFF0E1015)
val NuPttReaderBlack = Color(0xFF08090C)
val NuPttCardBg = Color(0xFF171A21)
val NuPttElevatedBg = Color(0xFF222631)
val NuPttDivider = Color(0xFF2C313E)

val NuPttPushYellow = Color(0xFFF5C451)
val NuPttHotRed = Color(0xFFFF6B6B)
val NuPttHotOrange = Color(0xFFFF9F43)
val NuPttPopCyan = Color(0xFFF5A623)
val NuPttQuoteGreen = Color(0xFF56D364)
val NuPttLinkBlue = Color(0xFF60A5FA)
val NuPttTextPrimary = Color(0xFFF3F4F6)
val NuPttTextSecondary = Color(0xFF9CA3AF)

private val NuPttDarkColors = darkColorScheme(
    primary = Color(0xFFF5A623),
    onPrimary = Color(0xFF1A1200),
    secondary = NuPttPushYellow,
    background = NuPttBgDark,
    surface = NuPttCardBg,
    onBackground = NuPttTextPrimary,
    onSurface = NuPttTextPrimary,
    surfaceVariant = NuPttElevatedBg,
    onSurfaceVariant = NuPttTextSecondary
)

fun boardBadgeColor(boardName: String): Color {
    return when (boardName.lowercase(Locale.ROOT)) {
        "stock" -> Color(0xFFD64545)
        "gossiping" -> Color(0xFF1E88E5)
        "c_chat" -> Color(0xFF43A047)
        "beauty" -> Color(0xFFD81B60)
        "baseball", "nba" -> Color(0xFF00897B)
        "lifeismoney" -> Color(0xFFF4511E)
        "hatepolitics" -> Color(0xFF546E7A)
        "tainan", "kaohsiung", "taichungbun" -> Color(0xFF8E24AA)
        "mobilecomm", "tech_job" -> Color(0xFF3949AB)
        else -> Color(0xFF3F51B5)
    }
}

@Composable
fun NuPttTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = NuPttDarkColors,
        content = content
    )
}

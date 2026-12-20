package com.ttsaudiobook.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.ttsaudiobook.app.data.ReaderTheme

val ForestPrimary = Color(0xFF2D5A47)
val ForestPrimaryDark = Color(0xFF6BA88E)
val WarmAmber = Color(0xFFD9822B)
val CreamBackground = Color(0xFFFAF7F2)
val CreamSurface = Color(0xFFFFFFFF)

private val AppLightColors = lightColorScheme(
    primary = ForestPrimary,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD3E9DC),
    onPrimaryContainer = Color(0xFF102A1E),
    secondary = WarmAmber,
    onSecondary = Color.White,
    background = CreamBackground,
    onBackground = Color(0xFF1F2421),
    surface = CreamSurface,
    onSurface = Color(0xFF1F2421),
    surfaceVariant = Color(0xFFEFEAE1),
    onSurfaceVariant = Color(0xFF4F5550)
)

private val AppDarkColors = darkColorScheme(
    primary = ForestPrimaryDark,
    onPrimary = Color(0xFF0D281D),
    primaryContainer = Color(0xFF1F4234),
    onPrimaryContainer = Color(0xFFCDE8DA),
    secondary = Color(0xFFF0A45A),
    onSecondary = Color(0xFF331B04),
    background = Color(0xFF141716),
    onBackground = Color(0xFFE3E7E4),
    surface = Color(0xFF1C201E),
    onSurface = Color(0xFFE3E7E4),
    surfaceVariant = Color(0xFF262B28),
    onSurfaceVariant = Color(0xFFB5BEB8)
)

data class ReaderPalette(
    val background: Color,
    val surface: Color,
    val text: Color,
    val mutedText: Color,
    val highlightBg: Color,
    val highlightBorder: Color,
    val divider: Color,
    val isDark: Boolean
)

fun ReaderTheme.palette(): ReaderPalette = when (this) {
    ReaderTheme.LIGHT -> ReaderPalette(
        background = Color(0xFFFCFCFA),
        surface = Color(0xFFF3F3EE),
        text = Color(0xFF202124),
        mutedText = Color(0xFF5F6368),
        highlightBg = Color(0xFFDCEEE4),
        highlightBorder = Color(0xFF2D5A47),
        divider = Color(0xFFE0E0DA),
        isDark = false
    )
    ReaderTheme.SEPIA -> ReaderPalette(
        background = Color(0xFFF4ECD8),
        surface = Color(0xFFEAE0C7),
        text = Color(0xFF3B2F2F),
        mutedText = Color(0xFF6B5B4B),
        highlightBg = Color(0xFFE5D2A7),
        highlightBorder = Color(0xFFB86B21),
        divider = Color(0xFFD9CBA8),
        isDark = false
    )
    ReaderTheme.DARK -> ReaderPalette(
        background = Color(0xFF181A1F),
        surface = Color(0xFF22252C),
        text = Color(0xFFD6DAE0),
        mutedText = Color(0xFF8C93A0),
        highlightBg = Color(0xFF243832),
        highlightBorder = Color(0xFF6BA88E),
        divider = Color(0xFF2D313A),
        isDark = true
    )
    ReaderTheme.AMOLED -> ReaderPalette(
        background = Color(0xFF000000),
        surface = Color(0xFF111214),
        text = Color(0xFFCFCFCF),
        mutedText = Color(0xFF7D7D7D),
        highlightBg = Color(0xFF192E26),
        highlightBorder = Color(0xFF6BA88E),
        divider = Color(0xFF222222),
        isDark = true
    )
}

@Composable
fun TruyenAudioTheme(
    darkTheme: Boolean = false,
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) AppDarkColors else AppLightColors,
        content = content
    )
}

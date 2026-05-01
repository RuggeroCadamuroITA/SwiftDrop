package com.example.swiftandroid.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Accent      = Color(0xFF00E5FF)
val Accent2     = Color(0xFF7B2FFF)
val BgDark      = Color(0xFF0D0D0F)
val PanelDark   = Color(0xFF141418)
val CardDark    = Color(0xFF1C1C22)
val BorderColor = Color(0xFF2A2A35)
val Success     = Color(0xFF00C853)
val Warning     = Color(0xFFFFB300)
val Danger      = Color(0xFFFF3D00)
val TextPrimary = Color(0xFFF0F0F5)
val TextMuted   = Color(0xFF6B6B80)

private val DarkColorScheme = darkColorScheme(
    primary          = Accent,
    onPrimary        = BgDark,
    primaryContainer = Accent2,
    secondary        = Accent2,
    onSecondary      = TextPrimary,
    background       = BgDark,
    onBackground     = TextPrimary,
    surface          = PanelDark,
    onSurface        = TextPrimary,
    surfaceVariant   = CardDark,
    onSurfaceVariant = TextMuted,
    outline          = BorderColor,
    error            = Danger,
)

@Composable
fun SwiftAndroidTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkColorScheme,
        content     = content
    )
}
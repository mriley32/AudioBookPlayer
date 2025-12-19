package com.audiobook.player.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val DarkColorScheme = darkColorScheme(
    primary = SpotifyGreen,
    onPrimary = SpotifyBlack,
    primaryContainer = SpotifyGreenDark,
    onPrimaryContainer = White,
    secondary = SpotifyGreen,
    onSecondary = SpotifyBlack,
    background = SpotifyBlack,
    onBackground = White,
    surface = DarkSurface,
    onSurface = White,
    surfaceVariant = LightSurface,
    onSurfaceVariant = GrayText,
    outline = DarkGray
)

@Composable
fun AudiobookPlayerTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = DarkColorScheme,
        typography = Typography,
        content = content
    )
}

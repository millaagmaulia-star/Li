package com.rsplive.tiktok.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val StudioDarkColorScheme = darkColorScheme(
    primary = NeonCyan,
    onPrimary = StudioObsidian,
    primaryContainer = NeonCyanDim,
    onPrimaryContainer = TextPrimary,
    secondary = NeonMagenta,
    onSecondary = TextPrimary,
    tertiary = NeonEmerald,
    onTertiary = StudioObsidian,
    background = StudioObsidian,
    onBackground = TextPrimary,
    surface = StudioRackDark,
    onSurface = TextPrimary,
    surfaceVariant = StudioRackElevated,
    onSurfaceVariant = TextSecondary,
    outline = StudioRackBorder,
    error = StudioCrimson,
    onError = TextPrimary
)

@Composable
fun RspLiveTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = StudioDarkColorScheme,
        typography = StudioTypography,
        content = content
    )
}

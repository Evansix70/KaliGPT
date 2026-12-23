package com.kaligpt.fullpro.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val KaliDarkScheme = darkColorScheme(
    primary = AccentOrange,
    onPrimary = Color.Black,
    primaryContainer = AccentOrangeDark,
    onPrimaryContainer = Color.Black,
    secondary = AccentGreen,
    onSecondary = Color.Black,
    secondaryContainer = AccentGreenDim,
    onSecondaryContainer = Color.Black,
    background = BgPrimary,
    onBackground = TextPrimary,
    surface = BgSecondary,
    onSurface = TextPrimary,
    surfaceVariant = BgTertiary,
    onSurfaceVariant = TextSecondary,
    outline = BorderColor,
    error = Danger,
    onError = Color.Black
)

@Composable
fun KaliGptTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = KaliDarkScheme,
        typography = KaliTypography,
        content = content
    )
}

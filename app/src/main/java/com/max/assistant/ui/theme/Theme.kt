package com.max.assistant.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val MaxColorScheme = darkColorScheme(
    primary = MaxPrimary,
    onPrimary = MaxOnPrimary,
    primaryContainer = MaxPrimaryContainer,
    onPrimaryContainer = MaxOnPrimaryContainer,
    secondary = MaxSecondary,
    onSecondary = MaxOnSecondary,
    tertiary = MaxGardenGreen,
    tertiaryContainer = MaxSurfaceVariant,
    onTertiaryContainer = MaxSecondary,
    secondaryContainer = MaxSurfaceVariant,
    onSecondaryContainer = MaxTextPrimary,
    background = MaxBackground,
    onBackground = MaxTextPrimary,
    surface = MaxSurface,
    onSurface = MaxTextPrimary,
    surfaceVariant = MaxSurfaceVariant,
    onSurfaceVariant = MaxTextMuted,
    outline = MaxOutline
)

@Composable
fun MaxTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = MaxColorScheme,
        typography = MaxTypography,
        content = content
    )
}

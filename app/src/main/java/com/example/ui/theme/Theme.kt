package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val SnapDarkColorScheme = darkColorScheme(
    primary = SnapPrimary,
    onPrimary = SnapOnPrimary,
    primaryContainer = SnapPrimaryContainer,
    onPrimaryContainer = SnapOnPrimaryContainer,
    secondary = SnapSecondary,
    onSecondary = SnapOnSecondary,
    secondaryContainer = SnapSecondaryContainer,
    onSecondaryContainer = SnapOnSecondaryContainer,
    tertiary = SnapCorrect,
    onTertiary = SnapOnCorrect,
    tertiaryContainer = SnapCorrectContainer,
    onTertiaryContainer = SnapOnCorrectContainer,
    error = SnapError,
    onError = SnapOnError,
    errorContainer = SnapErrorContainer,
    onErrorContainer = SnapOnErrorContainer,
    background = SnapBackground,
    onBackground = SnapOnBackground,
    surface = SnapSurface,
    onSurface = SnapOnSurface,
    surfaceVariant = SnapSurfaceContainerHigh,
    onSurfaceVariant = SnapOnSurfaceVariant,
    surfaceContainerLowest = SnapBackground,
    surfaceContainerLow = SnapSurfaceContainerLow,
    surfaceContainer = SnapSurfaceContainer,
    surfaceContainerHigh = SnapSurfaceContainerHigh,
    surfaceContainerHighest = SnapSurfaceContainerHighest,
    outline = SnapOutline,
    outlineVariant = SnapOutlineVariant,
)

private val SnapShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun SnapTestTheme(
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = SnapDarkColorScheme,
        typography = SnapTypography,
        shapes = SnapShapes,
        content = content,
    )
}

package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val TacticalDarkColorScheme = darkColorScheme(
    primary = NeonCyan,
    onPrimary = AbyssBlack,
    primaryContainer = TacticalPanelStrong,
    onPrimaryContainer = NeonCyan,
    secondary = NeonGreen,
    onSecondary = AbyssBlack,
    secondaryContainer = TacticalPanel,
    onSecondaryContainer = NeonGreen,
    tertiary = WarningAmber,
    onTertiary = AbyssBlack,
    error = DangerRed,
    onError = TextPrimary,
    background = AbyssBlack,
    onBackground = TextPrimary,
    surface = DeepNavy,
    onSurface = TextPrimary,
    surfaceVariant = TacticalPanel,
    onSurfaceVariant = TextSecondary,
    outline = TacticalBorder,
)

@Composable
fun DroneHunterTheme(
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = TacticalDarkColorScheme,
        typography = TacticalTypography,
        content = content,
    )
}

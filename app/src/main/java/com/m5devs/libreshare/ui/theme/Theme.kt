package com.m5devs.libreshare.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val LibreShareColorScheme = darkColorScheme(
    primary = LibreShareColors.Primary,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF3B2A6B),
    onPrimaryContainer = Color(0xFFEDE9FE),
    secondary = LibreShareColors.Accent,
    onSecondary = Color(0xFF042F2E),
    secondaryContainer = Color(0xFF164E63),
    onSecondaryContainer = Color(0xFFCFFAFE),
    tertiary = LibreShareColors.Success,
    onTertiary = Color(0xFF052E16),
    tertiaryContainer = Color(0xFF14532D),
    onTertiaryContainer = Color(0xFFDCFCE7),
    background = LibreShareColors.Background,
    onBackground = LibreShareColors.TextPrimary,
    surface = LibreShareColors.Surface,
    onSurface = LibreShareColors.TextPrimary,
    surfaceVariant = LibreShareColors.SurfaceHigh,
    onSurfaceVariant = LibreShareColors.TextSecondary,
    surfaceTint = LibreShareColors.Primary,
    outline = LibreShareColors.Border,
    outlineVariant = LibreShareColors.Border,
    error = LibreShareColors.Danger,
    onError = Color.White,
    errorContainer = Color(0xFF450A0A),
    onErrorContainer = Color(0xFFFEE2E2),
    scrim = Color.Black,
)

@Composable
fun LibreShareTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = LibreShareColorScheme,
        typography = LibreShareTypography,
        shapes = LibreShareShapes,
        content = content,
    )
}

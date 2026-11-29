package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val ColorBorderSubtle = RackBorder.copy(alpha = 0.55f)

private val MobileObsDarkColorScheme = darkColorScheme(
    primary = SignalCyan,
    onPrimary = ObsidianBg,
    primaryContainer = SignalCyanDark,
    onPrimaryContainer = SignalCyan,
    secondary = SignalGreen,
    onSecondary = ObsidianBg,
    secondaryContainer = SignalGreenDark,
    onSecondaryContainer = SignalGreen,
    tertiary = StudioAmber,
    onTertiary = ObsidianBg,
    tertiaryContainer = StudioAmberDark,
    onTertiaryContainer = StudioAmber,
    error = TallyRed,
    onError = TextPrimary,
    errorContainer = TallyRedDark,
    onErrorContainer = TallyRed,
    background = ObsidianBg,
    onBackground = TextPrimary,
    surface = RackSurface,
    onSurface = TextPrimary,
    surfaceVariant = RackSurfaceElevated,
    onSurfaceVariant = TextSecondary,
    surfaceContainerLowest = ObsidianBg,
    surfaceContainerLow = RackSurface,
    surfaceContainer = RackSurfaceElevated,
    surfaceContainerHigh = RackSurfaceHigh,
    outline = RackBorder,
    outlineVariant = ColorBorderSubtle
)

val StudioShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(20.dp)
)

@Composable
fun MobileObsStudioTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = MobileObsDarkColorScheme,
        typography = StudioTypography,
        shapes = StudioShapes,
        content = content
    )
}

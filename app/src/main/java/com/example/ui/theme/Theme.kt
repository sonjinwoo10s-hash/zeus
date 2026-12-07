package com.example.ui.theme

import android.app.Activity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.core.view.WindowCompat

private val SnapTubeDarkColorScheme = darkColorScheme(
    primary = SnapYellow,
    onPrimary = DarkInk,
    primaryContainer = SnapYellowMuted,
    onPrimaryContainer = SnapGoldHighlight,
    secondary = ElectricRed,
    onSecondary = TextPrimary,
    secondaryContainer = ElectricRedMuted,
    onSecondaryContainer = ElectricRed,
    tertiary = MusicBlue,
    onTertiary = TextPrimary,
    tertiaryContainer = MusicBlueMuted,
    onTertiaryContainer = MusicBlue,
    background = ObsidianBackground,
    onBackground = TextPrimary,
    surface = CharcoalSurface,
    onSurface = TextPrimary,
    surfaceVariant = ElevatedSurface,
    onSurfaceVariant = TextSecondary,
    outline = SubtleBorder,
    outlineVariant = SubtleBorder,
    error = ElectricRed,
    onError = TextPrimary
)

val SnapTubeShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(26.dp)
)

@Composable
fun SnapTubeTheme(
    content: @Composable () -> Unit
) {
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                WindowCompat.getInsetsController(window, view).apply {
                    isAppearanceLightStatusBars = false
                    isAppearanceLightNavigationBars = false
                }
            }
        }
    }

    MaterialTheme(
        colorScheme = SnapTubeDarkColorScheme,
        typography = SnapTubeTypography,
        shapes = SnapTubeShapes,
        content = content
    )
}

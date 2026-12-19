package com.example.ui.theme

import android.app.Activity
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

private val GalaxieDarkColorScheme = darkColorScheme(
    primary = OnAirCrimson,
    onPrimary = StudioInk,
    primaryContainer = OnAirCrimsonDim,
    onPrimaryContainer = OnAirCrimsonGlow,
    secondary = BroadcastCyan,
    onSecondary = StudioObsidian,
    secondaryContainer = BroadcastCyanDim,
    onSecondaryContainer = BroadcastCyan,
    tertiary = CueAmber,
    onTertiary = StudioObsidian,
    tertiaryContainer = CueAmberDim,
    onTertiaryContainer = CueAmber,
    background = StudioObsidian,
    onBackground = StudioInk,
    surface = StudioRackDark,
    onSurface = StudioInk,
    surfaceVariant = StudioRack,
    onSurfaceVariant = StudioInkMuted,
    surfaceContainerLowest = StudioObsidian,
    surfaceContainerLow = StudioRackDark,
    surfaceContainer = StudioRack,
    surfaceContainerHigh = StudioRackElevated,
    surfaceContainerHighest = StudioRackHigh,
    outline = StudioHairline,
    outlineVariant = StudioHairlineSoft,
    error = ErrorRed,
    onError = StudioObsidian
)

val GalaxieShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun GalaxieRadioTheme(
    content: @Composable () -> Unit
) {
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val insetsController = WindowCompat.getInsetsController(window, view)
            insetsController.isAppearanceLightStatusBars = false
            insetsController.isAppearanceLightNavigationBars = false
        }
    }

    MaterialTheme(
        colorScheme = GalaxieDarkColorScheme,
        typography = Typography,
        shapes = GalaxieShapes,
        content = content
    )
}

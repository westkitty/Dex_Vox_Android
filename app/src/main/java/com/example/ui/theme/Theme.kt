package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val VoiceChamberDarkColorScheme = darkColorScheme(
    primary = ChamberGold,
    onPrimary = ChamberGoldInk,
    primaryContainer = ChamberAmberDim,
    onPrimaryContainer = ChamberGold,
    secondary = ChamberIceSilver,
    onSecondary = ChamberIceInk,
    secondaryContainer = ChamberElevated,
    onSecondaryContainer = ChamberIceSilver,
    tertiary = ChamberAmber,
    onTertiary = ChamberGoldInk,
    background = VoidObsidian,
    onBackground = ChamberInk,
    surface = ChamberStone,
    onSurface = ChamberInk,
    surfaceVariant = ChamberRaised,
    onSurfaceVariant = ChamberMuted,
    outline = ChamberHairline,
    outlineVariant = ChamberControlLine,
    error = ChamberCoralWarning,
    onError = ChamberCoralInk,
    errorContainer = ChamberCoralContainer,
    onErrorContainer = ChamberCoralWarning
)

private val VoiceChamberShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp)
)

@Composable
fun DexVoxTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = VoiceChamberDarkColorScheme,
        typography = DexVoxTypography,
        shapes = VoiceChamberShapes,
        content = content
    )
}

package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val IridiumColorScheme = darkColorScheme(
    primary = ElectricCyan,
    onPrimary = OledBlack,
    primaryContainer = GlassElevated,
    onPrimaryContainer = ElectricCyanBright,
    secondary = ElectricCyanDim,
    onSecondary = OledBlack,
    secondaryContainer = GlassDarkCyan,
    onSecondaryContainer = IceWhite,
    tertiary = GatePass,
    onTertiary = OledBlack,
    background = OledBlack,
    onBackground = IceWhite,
    surface = DeepAbyss,
    onSurface = IceWhite,
    surfaceVariant = GlassDarkCyan,
    onSurfaceVariant = MistGray,
    surfaceContainerLowest = OledBlack,
    surfaceContainerLow = DeepAbyss,
    surfaceContainer = GlassSubtle,
    surfaceContainerHigh = GlassDarkCyan,
    surfaceContainerHighest = GlassElevated,
    outline = CyanHairline,
    outlineVariant = SlateDim.copy(alpha = 0.4f),
    error = GateFail,
    onError = OledBlack,
    errorContainer = GateFailContainer,
    onErrorContainer = GateFail,
)

private val IridiumShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun IridiumForgeTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = IridiumColorScheme,
        typography = Typography,
        shapes = IridiumShapes,
        content = content,
    )
}

package com.glyphstudio.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val NothingColorScheme = darkColorScheme(
    primary = GlyphWhite,
    onPrimary = VoidBlack,
    secondary = NothingRed,
    onSecondary = GlyphWhite,
    tertiary = TextSecondary,
    background = VoidBlack,
    onBackground = TextPrimary,
    surface = SurfaceObsidian,
    onSurface = TextPrimary,
    surfaceVariant = SurfaceElevated,
    onSurfaceVariant = TextSecondary,
    surfaceContainer = SurfaceObsidian,
    surfaceContainerLow = SurfaceObsidian,
    surfaceContainerHigh = SurfaceElevated,
    outline = HairlineBorder,
    outlineVariant = HairlineSubtle,
    error = NothingRed,
    onError = GlyphWhite
)

private val NothingShapes = Shapes(
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(24.dp),
    large = RoundedCornerShape(28.dp),
    extraLarge = RoundedCornerShape(32.dp)
)

@Composable
fun GlyphStudioTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = NothingColorScheme,
        typography = NothingTypography,
        shapes = NothingShapes,
        content = content
    )
}

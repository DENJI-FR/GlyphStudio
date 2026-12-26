package com.glyphstudio.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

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
    surfaceVariant = SurfaceFrosted,
    onSurfaceVariant = TextSecondary,
    outline = HairlineBorder,
    outlineVariant = HairlineSubtle,
    error = NothingRed,
    onError = GlyphWhite
)

@Composable
fun GlyphStudioTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = NothingColorScheme,
        typography = NothingTypography,
        content = content
    )
}

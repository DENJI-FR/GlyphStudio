package com.glyphstudio.app.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.glyphstudio.app.R

/**
 * Bundled dot-matrix display font (`res/font/ndot.ttf` — Google Fonts **Doto**, SIL OFL).
 *
 * To use Nothing's proprietary **NDot57** typeface instead, replace `app/src/main/res/font/ndot.ttf`
 * with your licensed `NDot57.ttf` file using the exact same filename (lowercase `ndot.ttf`).
 *
 * Reserved strictly for:
 * - Large screen titles (`GLYPH 3A`, `COMPOSER`, `TOOLS`)
 * - Numeric readouts (`85%`, `00:12`, `B1–B5`)
 * - Small tracked uppercase section labels (`HARDWARE`, `AUDIO`, `EXTRAS`)
 */
val NDotFamily = FontFamily(
    Font(R.font.ndot, FontWeight.Normal),
    Font(R.font.ndot, FontWeight.Medium),
    Font(R.font.ndot, FontWeight.Bold)
)

/**
 * Clean geometric sans-serif (`res/font/inter_var.ttf` — Google Fonts **Inter**, SIL OFL)
 * for body copy, buttons, row titles, and subtitles.
 */
val SansFamily = FontFamily(
    Font(R.font.inter_var, FontWeight.Normal),
    Font(R.font.inter_var, FontWeight.Medium),
    Font(R.font.inter_var, FontWeight.SemiBold),
    Font(R.font.inter_var, FontWeight.Bold)
)

val NothingTypography = Typography(
    displaySmall = TextStyle(
        fontFamily = NDotFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 34.sp,
        lineHeight = 38.sp,
        letterSpacing = 0.8.sp,
        fontFeatureSettings = "tnum",
        color = TextPrimary
    ),
    headlineMedium = TextStyle(
        fontFamily = NDotFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 26.sp,
        lineHeight = 30.sp,
        letterSpacing = 1.6.sp,
        color = TextPrimary
    ),
    headlineSmall = TextStyle(
        fontFamily = NDotFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 26.sp,
        letterSpacing = 1.4.sp,
        color = TextPrimary
    ),
    titleMedium = TextStyle(
        fontFamily = SansFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 15.sp,
        lineHeight = 20.sp,
        letterSpacing = (-0.1).sp,
        color = TextPrimary
    ),
    bodyMedium = TextStyle(
        fontFamily = SansFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        color = TextPrimary
    ),
    bodySmall = TextStyle(
        fontFamily = SansFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 12.5.sp,
        lineHeight = 18.sp,
        color = TextSecondary
    ),
    labelMedium = TextStyle(
        fontFamily = NDotFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 11.5.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.6.sp,
        fontFeatureSettings = "tnum",
        color = TextSecondary
    ),
    labelSmall = TextStyle(
        fontFamily = NDotFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 10.5.sp,
        lineHeight = 13.sp,
        letterSpacing = 1.4.sp,
        color = TextSecondary
    )
)

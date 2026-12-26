package com.glyphstudio.app.ui

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.glyphstudio.app.glyph.GlyphMapping
import com.glyphstudio.app.ui.components.FrostedCard
import com.glyphstudio.app.ui.components.GlyphRingCanvas
import com.glyphstudio.app.ui.components.StudioActionButton
import com.glyphstudio.app.ui.theme.HairlineBorder
import com.glyphstudio.app.ui.theme.NothingRed
import com.glyphstudio.app.ui.theme.SurfaceElevated
import com.glyphstudio.app.ui.theme.TextMuted
import com.glyphstudio.app.ui.theme.TextPrimary
import com.glyphstudio.app.ui.theme.TextSecondary
import com.glyphstudio.app.ui.theme.VoidBlack

/**
 * Pure AMOLED hardware-lock screen shown when `Common.is24111()` returns `false`.
 * Enforces strict Nothing Phone (3a) / (3a) Pro exclusivity with zero non-hardware bypass.
 */
@Composable
fun Phone3aLockScreen(onRecheck: () -> Unit) {
    val mutedRing = FloatArray(GlyphMapping.CHANNEL_COUNT) { i ->
        if (i in GlyphMapping.B_RANGE) 0.35f else 0.06f
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(VoidBlack)
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(SurfaceElevated)
                    .border(1.dp, NothingRed.copy(alpha = 0.55f), RoundedCornerShape(50))
                    .padding(horizontal = 14.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(NothingRed)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "HARDWARE LOCK • 24111",
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 10.sp,
                    letterSpacing = 1.0.sp,
                    color = NothingRed
                )
            }

            GlyphRingCanvas(
                frame = mutedRing,
                modifier = Modifier.size(210.dp),
                masterBrightness = 1f,
                interactive = false,
                showCameraModule = true,
                showArcGuides = true
            )

            FrostedCard(
                padding = 20.dp,
                borderColor = HairlineBorder
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Lock,
                        contentDescription = null,
                        tint = NothingRed,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "PHONE (3A) ONLY",
                        style = MaterialTheme.typography.headlineSmall,
                        color = TextPrimary
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                Text(
                    text = "GlyphStudio uses the official 36-channel Nothing Phone (3a) / (3a) Pro Glyph mapping (C1–C20, A1–A11, B1–B5) and requires Common.is24111() == true.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(12.dp))

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(VoidBlack)
                        .border(1.dp, HairlineBorder, RoundedCornerShape(12.dp))
                        .padding(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "DETECTED: ${Build.MANUFACTURER.uppercase()} ${Build.MODEL}",
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp,
                        color = TextPrimary
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "DEVICE: ${Build.DEVICE} • SDK ${Build.VERSION.SDK_INT}",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        color = TextMuted
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))

                StudioActionButton(
                    label = "Re-check Hardware",
                    onClick = onRecheck,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

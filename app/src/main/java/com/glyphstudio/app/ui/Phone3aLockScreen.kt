package com.glyphstudio.app.ui

import android.os.Build
import androidx.compose.foundation.background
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.glyphstudio.app.glyph.GlyphMapping
import com.glyphstudio.app.ui.components.GlyphRingCanvas
import com.glyphstudio.app.ui.components.StudioActionButton
import com.glyphstudio.app.ui.theme.NothingRed
import com.glyphstudio.app.ui.theme.TextMuted
import com.glyphstudio.app.ui.theme.TextPrimary
import com.glyphstudio.app.ui.theme.TextSecondary
import com.glyphstudio.app.ui.theme.VoidBlack

/**
 * Clean AMOLED hardware-lock screen shown when `Common.is24111()` returns `false`.
 */
@Composable
fun Phone3aLockScreen(onRecheck: () -> Unit) {
    val mutedRing = FloatArray(GlyphMapping.CHANNEL_COUNT) { i ->
        if (i in GlyphMapping.B_RANGE) 0.30f else 0.05f
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(VoidBlack)
            .padding(horizontal = 32.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            com.glyphstudio.app.ui.components.NothingHeroCard(
                modifier = Modifier.fillMaxWidth(0.86f)
            ) {
                GlyphRingCanvas(
                    frame = mutedRing,
                    modifier = Modifier.size(188.dp),
                    showCameraModule = true,
                    showArcGuides = false
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(NothingRed)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "PHONE (3A)",
                    style = MaterialTheme.typography.headlineMedium,
                    color = TextPrimary,
                    maxLines = 1,
                    softWrap = false
                )
            }

            Text(
                text = "This build maps directly to the 36-channel Nothing Phone (3a) Glyph interface (24111).",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
                textAlign = TextAlign.Center
            )

            Text(
                text = "${Build.MANUFACTURER} ${Build.MODEL}  ·  ${Build.DEVICE}  ·  API ${Build.VERSION.SDK_INT}",
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                color = TextMuted,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(6.dp))

            StudioActionButton(
                label = "Check again",
                onClick = onRecheck,
                modifier = Modifier.fillMaxWidth(0.65f)
            )
        }
    }
}

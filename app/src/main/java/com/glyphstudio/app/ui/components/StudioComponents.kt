package com.glyphstudio.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.glyphstudio.app.glyph.GlyphConnectionState
import com.glyphstudio.app.ui.theme.ConnectedGreen
import com.glyphstudio.app.ui.theme.GlyphWhite
import com.glyphstudio.app.ui.theme.HairlineBorder
import com.glyphstudio.app.ui.theme.HairlineSubtle
import com.glyphstudio.app.ui.theme.NothingRed
import com.glyphstudio.app.ui.theme.SimulatorAmber
import com.glyphstudio.app.ui.theme.SurfaceElevated
import com.glyphstudio.app.ui.theme.TextMuted
import com.glyphstudio.app.ui.theme.TextPrimary
import com.glyphstudio.app.ui.theme.TextSecondary
import com.glyphstudio.app.ui.theme.VoidBlack

/**
 * Flat, calm AMOLED section container replacing heavy rounded card boxes.
 * Uses pure black ground with subtle hairline separation — authentic Nothing OS minimalism.
 */
@Composable
fun FrostedCard(
    modifier: Modifier = Modifier,
    padding: Dp = 0.dp,
    borderColor: Color = Color.Transparent,
    backgroundColor: Color = Color.Transparent,
    content: @Composable ColumnScope.() -> Unit
) {
    val isBoxed = borderColor != Color.Transparent || backgroundColor != Color.Transparent
    if (isBoxed) {
        Surface(
            modifier = modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            color = if (backgroundColor == Color.Transparent) VoidBlack else backgroundColor,
            border = BorderStroke(1.dp, if (borderColor == Color.Transparent) HairlineSubtle else borderColor)
        ) {
            Column(
                modifier = Modifier.padding(if (padding == 0.dp) 14.dp else padding),
                content = content
            )
        }
    } else {
        Column(modifier = modifier.fillMaxWidth()) {
            HorizontalDivider(color = HairlineSubtle, thickness = 1.dp)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 14.dp, horizontal = 2.dp),
                content = content
            )
        }
    }
}

@Composable
fun ConnectionStatusPill(
    state: GlyphConnectionState,
    modifier: Modifier = Modifier
) {
    val dotColor = when (state) {
        GlyphConnectionState.Connected -> ConnectedGreen
        GlyphConnectionState.Connecting -> GlyphWhite
        is GlyphConnectionState.Simulator -> SimulatorAmber
    }
    Row(
        modifier = modifier.padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(dotColor)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = when (state) {
                GlyphConnectionState.Connected -> "Connected"
                GlyphConnectionState.Connecting -> "Connecting"
                is GlyphConnectionState.Simulator -> "Simulator"
            },
            color = TextSecondary,
            fontFamily = FontFamily.SansSerif,
            fontWeight = FontWeight.Medium,
            fontSize = 11.sp
        )
    }
}

@Composable
fun SectionHeader(
    title: String,
    trailing: String? = null,
    accentRed: Boolean = false
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (accentRed) {
                Box(
                    modifier = Modifier
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(NothingRed)
                )
                Spacer(modifier = Modifier.width(6.dp))
            }
            Text(
                text = title.uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = TextMuted
            )
        }
        if (trailing != null) {
            Text(
                text = trailing,
                style = MaterialTheme.typography.labelMedium,
                color = TextSecondary
            )
        }
    }
}

@Composable
fun StudioChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accentColor: Color = GlyphWhite,
    selectedTextColor: Color = VoidBlack,
    padding: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 9.dp)
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) accentColor else SurfaceElevated)
            .border(
                width = 1.dp,
                color = if (selected) accentColor else HairlineBorder,
                shape = RoundedCornerShape(10.dp)
            )
            .clickable(onClick = onClick)
            .padding(padding),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontFamily = FontFamily.SansSerif,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            fontSize = 12.sp,
            color = if (selected) selectedTextColor else TextSecondary,
            maxLines = 1
        )
    }
}

/**
 * Clean underline tab switcher replacing noisy nested pill rows.
 */
@Composable
fun MinimalTabRow(
    tabs: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        tabs.forEachIndexed { idx, label ->
            val selected = idx == selectedIndex
            Column(
                modifier = Modifier
                    .clickable { onSelect(idx) }
                    .padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = label,
                    fontFamily = FontFamily.SansSerif,
                    fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                    fontSize = 13.sp,
                    color = if (selected) TextPrimary else TextMuted,
                    maxLines = 1
                )
                Spacer(modifier = Modifier.height(6.dp))
                Box(
                    modifier = Modifier
                        .width(if (selected) 20.dp else 0.dp)
                        .height(1.5.dp)
                        .background(if (selected) NothingRed else Color.Transparent)
                )
            }
        }
    }
}

@Composable
fun StudioSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    activeColor: Color = GlyphWhite,
    onValueChangeFinished: (() -> Unit)? = null
) {
    Slider(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        valueRange = valueRange,
        onValueChangeFinished = onValueChangeFinished,
        colors = SliderDefaults.colors(
            thumbColor = activeColor,
            activeTrackColor = activeColor,
            inactiveTrackColor = HairlineBorder
        )
    )
}

@Composable
fun StudioActionButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    danger: Boolean = false,
    enabled: Boolean = true
) {
    val bg = when {
        !enabled -> Color.Transparent
        primary -> GlyphWhite
        else -> SurfaceElevated
    }
    val border = when {
        !enabled -> HairlineSubtle
        primary -> GlyphWhite
        else -> HairlineBorder
    }
    val fg = when {
        !enabled -> TextMuted
        primary -> VoidBlack
        danger -> NothingRed
        else -> TextPrimary
    }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontFamily = FontFamily.SansSerif,
            fontWeight = FontWeight.Medium,
            fontSize = 13.sp,
            color = fg,
            maxLines = 1
        )
    }
}

@Composable
fun ResetSettingsButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    Row(
        modifier = modifier
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Outlined.RestartAlt,
            contentDescription = "Reset to original settings",
            tint = TextMuted,
            modifier = Modifier.size(18.dp)
        )
        if (!compact) {
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = "Reset",
                fontFamily = FontFamily.SansSerif,
                fontSize = 12.sp,
                color = TextSecondary,
                maxLines = 1
            )
        }
    }
}

@Composable
fun ResetConfirmDialog(
    tabName: String,
    summary: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SurfaceElevated,
        shape = RoundedCornerShape(16.dp),
        title = {
            Text(
                text = "Reset $tabName?",
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.Medium,
                fontSize = 17.sp,
                color = TextPrimary
            )
        },
        text = {
            Text(
                text = summary,
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(
                    text = "Reset",
                    color = NothingRed,
                    fontFamily = FontFamily.SansSerif,
                    fontWeight = FontWeight.Medium
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(
                    text = "Cancel",
                    color = TextSecondary,
                    fontFamily = FontFamily.SansSerif
                )
            }
        }
    )
}

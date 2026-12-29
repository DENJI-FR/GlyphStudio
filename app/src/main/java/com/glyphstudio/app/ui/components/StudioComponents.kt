package com.glyphstudio.app.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.glyphstudio.app.glyph.GlyphConnectionState
import com.glyphstudio.app.ui.theme.ConnectedGreen
import com.glyphstudio.app.ui.theme.GlyphWhite
import com.glyphstudio.app.ui.theme.HairlineBorder
import com.glyphstudio.app.ui.theme.NDotFamily
import com.glyphstudio.app.ui.theme.NothingRed
import com.glyphstudio.app.ui.theme.SansFamily
import com.glyphstudio.app.ui.theme.SurfaceElevated
import com.glyphstudio.app.ui.theme.SurfaceObsidian
import com.glyphstudio.app.ui.theme.TextPrimary
import com.glyphstudio.app.ui.theme.TextSecondary
import com.glyphstudio.app.ui.theme.TextSubtle
import com.glyphstudio.app.ui.theme.VoidBlack

const val ADB_DEBUG_COMMAND =
    "adb shell settings put global nt_glyph_interface_debug_enable 1"

/**
 * First-party Nothing OS card: flat `#121212`, `26.dp` corners, `1.dp` `#1F1F1F` hairline border,
 * zero drop shadows, generous `20.dp` default internal padding.
 */
@Composable
fun FrostedCard(
    modifier: Modifier = Modifier,
    padding: Dp = 20.dp,
    borderColor: Color = HairlineBorder,
    backgroundColor: Color = SurfaceObsidian,
    cornerRadius: Dp = 26.dp,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(cornerRadius),
        color = if (backgroundColor == Color.Transparent) SurfaceObsidian else backgroundColor,
        border = if (borderColor == Color.Transparent) null else BorderStroke(1.dp, borderColor),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(if (padding == 0.dp) 20.dp else padding),
            content = content
        )
    }
}

/**
 * Clean, centered hero preview surface with generous breathing room around the Phone (3a) arcs.
 */
@Composable
fun NothingHeroCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        color = SurfaceObsidian,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            content = content
        )
    }
}

/**
 * Ultra-minimal Nothing OS Top Bar:
 * left-aligned N-Dot uppercase header + optional reset action + single tiny tappable status dot.
 */
@Composable
fun NothingTopBar(
    title: String,
    connectionState: GlyphConnectionState,
    isRecordingActive: Boolean = false,
    onStatusDotClick: () -> Unit = {},
    onResetClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val dotColor = when {
        isRecordingActive -> NothingRed
        connectionState == GlyphConnectionState.Connected -> ConnectedGreen
        connectionState == GlyphConnectionState.Connecting -> GlyphWhite
        else -> TextSubtle
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 6.dp, bottom = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title.uppercase(),
            style = MaterialTheme.typography.headlineMedium,
            color = TextPrimary,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (onResetClick != null) {
                ResetSettingsButton(compact = true, onClick = onResetClick)
            }
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onStatusDotClick),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(dotColor)
                )
            }
        }
    }
}

/**
 * 2-column Nothing OS rounded quick toggle tile (`24.dp` corners).
 */
@Composable
fun NothingQuickTile(
    title: String,
    valueLabel: String,
    icon: ImageVector,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    liveRedDot: Boolean = false
) {
    val bg = if (active && !liveRedDot) GlyphWhite else SurfaceObsidian
    val border = when {
        liveRedDot -> NothingRed
        active -> GlyphWhite
        else -> HairlineBorder
    }
    val iconTint = when {
        liveRedDot -> NothingRed
        active -> VoidBlack
        else -> TextPrimary
    }
    val titleColor = if (active && !liveRedDot) VoidBlack else TextPrimary
    val subColor = when {
        liveRedDot -> NothingRed
        active -> Color(0xFF444444)
        else -> TextSecondary
    }

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(24.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(24.dp))
            .clickable(onClick = onClick)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = title,
                tint = iconTint,
                modifier = Modifier.size(20.dp)
            )
            if (liveRedDot) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(NothingRed)
                )
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                fontFamily = SansFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 14.sp,
                color = titleColor,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = valueLabel.uppercase(),
                fontFamily = NDotFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 10.5.sp,
                letterSpacing = 0.8.sp,
                color = subColor,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

/**
 * Clean monochrome pill switch aligned with Nothing OS.
 */
@Composable
fun NothingPillSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    accentRed: Boolean = false
) {
    val trackColor = when {
        checked && accentRed -> NothingRed
        checked -> GlyphWhite
        else -> SurfaceElevated
    }
    val thumbColor = when {
        checked && accentRed -> GlyphWhite
        checked -> VoidBlack
        else -> TextSecondary
    }
    val borderColor = when {
        checked && accentRed -> NothingRed
        checked -> GlyphWhite
        else -> HairlineBorder
    }

    Box(
        modifier = modifier
            .width(48.dp)
            .height(28.dp)
            .clip(CircleShape)
            .background(trackColor)
            .border(1.dp, borderColor, CircleShape)
            .clickable { onCheckedChange(!checked) }
            .padding(3.dp),
        contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(CircleShape)
                .background(thumbColor)
        )
    }
}

/**
 * Single primary control row: Title + 1-line muted subtitle on the left, clean value/toggle/chevron right.
 */
@Composable
fun NothingSettingRow(
    title: String,
    subtitle: String? = null,
    trailingText: String? = null,
    showChevron: Boolean = false,
    accentRed: Boolean = false,
    onClick: (() -> Unit)? = null,
    trailingContent: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .let { if (onClick != null) it.clickable(onClick = onClick) else it }
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 14.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                fontFamily = SansFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 14.5.sp,
                color = TextPrimary,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    fontFamily = SansFamily,
                    fontSize = 12.sp,
                    color = TextSecondary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        if (trailingContent != null) {
            trailingContent()
        } else {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (!trailingText.isNullOrBlank()) {
                    Text(
                        text = trailingText.uppercase(),
                        fontFamily = NDotFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 11.sp,
                        letterSpacing = 0.6.sp,
                        color = if (accentRed) NothingRed else TextSecondary,
                        maxLines = 1,
                        softWrap = false
                    )
                }
                if (showChevron) {
                    Icon(
                        imageVector = Icons.Outlined.ChevronRight,
                        contentDescription = null,
                        tint = TextSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

/**
 * Sleek collapsed-by-default accordion card for Diagnostics / raw logs / ADB info.
 */
@Composable
fun NothingAccordionCard(
    title: String,
    subtitle: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    FrostedCard(modifier = modifier, padding = 18.dp, cornerRadius = 24.dp) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggle),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 12.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = title.uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    color = TextPrimary,
                    maxLines = 1,
                    softWrap = false
                )
                Text(
                    text = subtitle,
                    fontFamily = SansFamily,
                    fontSize = 12.sp,
                    color = TextSecondary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                contentDescription = if (expanded) "Collapse" else "Expand",
                tint = TextSecondary,
                modifier = Modifier.size(20.dp)
            )
        }
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                content = content
            )
        }
    }
}

/**
 * Connection status bottom sheet opened from the single tiny status dot in the top bar.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnectionInfoSheet(
    connectionState: GlyphConnectionState,
    lastError: String?,
    onReconnect: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = SurfaceObsidian,
        scrimColor = Color.Black.copy(alpha = 0.72f),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 12.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(
                            when (connectionState) {
                                GlyphConnectionState.Connected -> ConnectedGreen
                                GlyphConnectionState.Connecting -> GlyphWhite
                                is GlyphConnectionState.Simulator -> NothingRed
                            }
                        )
                )
                Text(
                    text = when (connectionState) {
                        GlyphConnectionState.Connected -> "GLYPH CONNECTED"
                        GlyphConnectionState.Connecting -> "CONNECTING"
                        is GlyphConnectionState.Simulator -> "SIMULATOR MODE"
                    },
                    style = MaterialTheme.typography.headlineSmall,
                    maxLines = 1,
                    softWrap = false
                )
            }

            Text(
                text = when (connectionState) {
                    GlyphConnectionState.Connected -> "Nothing Phone (3a) 36-channel hardware session is active."
                    GlyphConnectionState.Connecting -> "Binding to Nothing Glyph system service…"
                    is GlyphConnectionState.Simulator -> lastError ?: connectionState.reason
                },
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(VoidBlack)
                    .border(1.dp, HairlineBorder, RoundedCornerShape(16.dp))
                    .clickable {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("ADB Command", ADB_DEBUG_COMMAND))
                        Toast.makeText(context, "ADB command copied", Toast.LENGTH_SHORT).show()
                    }
                    .padding(horizontal = 14.dp, vertical = 12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = ADB_DEBUG_COMMAND,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.5.sp,
                        color = TextSecondary,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Icon(
                        imageVector = Icons.Outlined.ContentCopy,
                        contentDescription = "Copy command",
                        tint = TextPrimary,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                StudioActionButton(
                    label = "Reconnect",
                    primary = true,
                    onClick = {
                        onReconnect()
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f)
                )
                StudioActionButton(
                    label = "Close",
                    onClick = onDismiss,
                    modifier = Modifier.weight(0.75f)
                )
            }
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
        is GlyphConnectionState.Simulator -> TextSubtle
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
                GlyphConnectionState.Connected -> "LIVE"
                GlyphConnectionState.Connecting -> "BIND"
                is GlyphConnectionState.Simulator -> "SIM"
            },
            color = TextSecondary,
            fontFamily = NDotFamily,
            fontWeight = FontWeight.Medium,
            fontSize = 10.5.sp,
            letterSpacing = 0.8.sp,
            maxLines = 1,
            softWrap = false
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
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f, fill = false)
        ) {
            if (accentRed) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(NothingRed)
                )
                Spacer(modifier = Modifier.width(7.dp))
            }
            Text(
                text = title.uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (trailing != null) {
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = trailing.uppercase(),
                style = MaterialTheme.typography.labelMedium,
                color = TextPrimary,
                maxLines = 1,
                softWrap = false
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
    padding: PaddingValues = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
) {
    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(if (selected) accentColor else SurfaceElevated)
            .border(
                width = 1.dp,
                color = if (selected) accentColor else HairlineBorder,
                shape = CircleShape
            )
            .clickable(onClick = onClick)
            .padding(padding),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontFamily = SansFamily,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            fontSize = 12.5.sp,
            color = if (selected) selectedTextColor else TextSecondary,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Clean Nothing OS segmented pill switcher for sub-sections inside a tab.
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
            .clip(CircleShape)
            .background(SurfaceObsidian)
            .border(1.dp, HairlineBorder, CircleShape)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        tabs.forEachIndexed { idx, label ->
            val selected = idx == selectedIndex
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(CircleShape)
                    .background(if (selected) GlyphWhite else Color.Transparent)
                    .clickable { onSelect(idx) }
                    .padding(vertical = 9.dp, horizontal = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    fontFamily = SansFamily,
                    fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                    fontSize = 12.5.sp,
                    color = if (selected) VoidBlack else TextSecondary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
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
        danger -> NothingRed
        else -> SurfaceElevated
    }
    val border = when {
        !enabled -> HairlineBorder
        primary -> GlyphWhite
        danger -> NothingRed
        else -> HairlineBorder
    }
    val fg = when {
        !enabled -> TextSubtle
        primary -> VoidBlack
        danger -> GlyphWhite
        else -> TextPrimary
    }
    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(bg)
            .border(1.dp, border, CircleShape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontFamily = SansFamily,
            fontWeight = FontWeight.Medium,
            fontSize = 13.sp,
            color = fg,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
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
            tint = TextSecondary,
            modifier = Modifier.size(18.dp)
        )
        if (!compact) {
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = "Reset",
                fontFamily = SansFamily,
                fontSize = 12.sp,
                color = TextSecondary,
                maxLines = 1,
                softWrap = false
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
        containerColor = SurfaceObsidian,
        shape = RoundedCornerShape(26.dp),
        title = {
            Text(
                text = "Reset $tabName?",
                fontFamily = SansFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 18.sp,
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
                    fontFamily = SansFamily,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(
                    text = "Cancel",
                    color = TextSecondary,
                    fontFamily = SansFamily,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    )
}

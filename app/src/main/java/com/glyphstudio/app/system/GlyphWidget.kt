package com.glyphstudio.app.system

import android.content.Context
import android.content.Intent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.action.ActionParameters
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontFamily
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.glyphstudio.app.GlyphStudioApp
import com.glyphstudio.app.MainActivity
import kotlinx.coroutines.flow.first

private val WidgetBg = Color(0xFF0A0A0A)
private val WidgetChipBg = Color(0xFF1A1A1A)
private val WidgetRed = Color(0xFFD71921)
private val WidgetWhite = Color(0xFFFFFFFF)
private val WidgetMuted = Color(0xFF8E8E8E)

/**
 * Compact Nothing OS-styled Glance Home-Screen Widget with one-tap Torch, Stop, and Last Preset triggers.
 */
class GlyphWidget : GlanceAppWidget() {

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val app = context.applicationContext as GlyphStudioApp
        val torchOn = app.glyphController.torchEnabled.value
        val playing = app.playbackEngine.isPlaying.value

        provideContent {
            Column(
                modifier = GlanceModifier
                    .fillMaxSize()
                    .background(WidgetBg)
                    .cornerRadius(20.dp)
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = GlanceModifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "GLYPHSTUDIO",
                        style = TextStyle(
                            color = ColorProvider(WidgetWhite),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        ),
                        modifier = GlanceModifier.clickable(actionRunCallback<OpenStudioAction>())
                    )
                    Spacer(modifier = GlanceModifier.defaultWeight())
                    Text(
                        text = when {
                            torchOn -> "● TORCH"
                            playing -> "● LIVE"
                            else -> "○ IDLE"
                        },
                        style = TextStyle(
                            color = ColorProvider(if (torchOn || playing) WidgetRed else WidgetMuted),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                    )
                }

                Spacer(modifier = GlanceModifier.height(10.dp))

                Row(
                    modifier = GlanceModifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    WidgetButton(
                        label = if (torchOn) "TORCH ON" else "TORCH",
                        active = torchOn,
                        modifier = GlanceModifier
                            .defaultWeight()
                            .clickable(actionRunCallback<ToggleTorchAction>())
                    )
                    Spacer(modifier = GlanceModifier.width(8.dp))
                    WidgetButton(
                        label = "PRESET",
                        active = playing,
                        modifier = GlanceModifier
                            .defaultWeight()
                            .clickable(actionRunCallback<PlayLastPresetAction>())
                    )
                    Spacer(modifier = GlanceModifier.width(8.dp))
                    WidgetButton(
                        label = "OFF",
                        active = false,
                        accent = true,
                        modifier = GlanceModifier
                            .defaultWeight()
                            .clickable(actionRunCallback<StopGlyphAction>())
                    )
                }
            }
        }
    }

    @androidx.compose.runtime.Composable
    private fun WidgetButton(
        label: String,
        active: Boolean,
        accent: Boolean = false,
        modifier: GlanceModifier
    ) {
        val bg = when {
            active -> WidgetWhite
            accent -> Color(0xFF2B0A0C)
            else -> WidgetChipBg
        }
        val fg = when {
            active -> WidgetBg
            accent -> WidgetRed
            else -> WidgetWhite
        }
        Box(
            modifier = modifier
                .background(bg)
                .cornerRadius(12.dp)
                .padding(vertical = 10.dp, horizontal = 6.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                style = TextStyle(
                    color = ColorProvider(fg),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
            )
        }
    }
}

class GlyphWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = GlyphWidget()
}

class ToggleTorchAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters
    ) {
        val app = context.applicationContext as GlyphStudioApp
        app.glyphController.init()
        val next = !app.glyphController.torchEnabled.value
        app.stopActiveGenerators(clearHardware = false)
        app.glyphController.setTorch(next)
        GlyphWidget().update(context, glanceId)
    }
}

class StopGlyphAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters
    ) {
        val app = context.applicationContext as GlyphStudioApp
        app.stopActiveGenerators(clearHardware = true)
        GlyphWidget().update(context, glanceId)
    }
}

class PlayLastPresetAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters
    ) {
        val app = context.applicationContext as GlyphStudioApp
        app.glyphController.init()
        val lastId = app.animationStore.lastPresetIdFlow.first()
        val animations = app.animationStore.animationsFlow.first()
        val preset = animations.find { it.id == lastId } ?: animations.firstOrNull()
        if (preset != null) {
            app.stopActiveGenerators(clearHardware = false)
            app.playbackEngine.play(preset)
        }
        GlyphWidget().update(context, glanceId)
    }
}

class OpenStudioAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters
    ) {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        context.startActivity(intent)
    }
}

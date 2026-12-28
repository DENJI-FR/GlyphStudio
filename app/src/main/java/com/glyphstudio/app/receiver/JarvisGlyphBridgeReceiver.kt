package com.glyphstudio.app.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.glyphstudio.app.GlyphStudioApp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Local Android [BroadcastReceiver] bridge letting **JarvisAgent** drive the 36 Phone (3a) Glyph LEDs.
 *
 * ### Supported Intent Actions & Extras
 * 1. **`com.glyphstudio.app.action.TTS_LEVEL`**
 *    - `level` (`Float` `0.0..1.0` or `Int` `0..100`): renders live TTS amplitude bar on Arc C (`0..19`).
 * 2. **`com.glyphstudio.app.action.PLAY_SEQUENCE`**
 *    - `name` (`String`): ID or name of a saved Composer sequence or Animation preset (e.g. `"House Party Protocol"`).
 *    - `duration_ms` (`Long`, optional): duration override for the built-in House Party spectacle fallback.
 * 3. **`com.glyphstudio.app.action.THERMAL_ALERT`**
 *    - `temp_c` (`Float`, optional): device temperature in °C; triggers urgent Strip B (`31..35`) warning when `> 41.0°C`.
 *    - `active` (`Boolean`, optional): explicitly force warning on (`true`) or off (`false`).
 * 4. **`com.glyphstudio.app.action.CLEAR`**
 *    - Stops active Jarvis bridge overrides and turns off LEDs cleanly.
 *
 * ### Example ADB Tests
 * ```
 * adb shell am broadcast -a com.glyphstudio.app.action.TTS_LEVEL --ef level 0.72
 * adb shell am broadcast -a com.glyphstudio.app.action.PLAY_SEQUENCE --es name "House Party Protocol"
 * adb shell am broadcast -a com.glyphstudio.app.action.THERMAL_ALERT --ef temp_c 42.5
 * adb shell am broadcast -a com.glyphstudio.app.action.CLEAR
 * ```
 */
class JarvisGlyphBridgeReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context?, intent: Intent?) {
        context ?: return
        intent ?: return
        val action = intent.action ?: return
        val app = context.applicationContext as? GlyphStudioApp ?: return
        if (!app.glyphController.isHardwarePhone3a) return

        val pendingResult = goAsync()
        app.appScope.launch {
            try {
                val enabled = app.animationStore.jarvisBridgeEnabledFlow.first()
                if (!enabled) return@launch

                app.glyphController.init()

                when (action) {
                    ACTION_TTS_LEVEL -> {
                        val level = when {
                            intent.hasExtra(EXTRA_LEVEL) -> {
                                val asFloat = intent.getFloatExtra(EXTRA_LEVEL, Float.NaN)
                                if (!asFloat.isNaN()) asFloat
                                else intent.getIntExtra(EXTRA_LEVEL, 0) / 100f
                            }
                            else -> 0f
                        }
                        app.systemFeedbackEngine.onJarvisTtsLevel(level)
                    }

                    ACTION_PLAY_SEQUENCE -> {
                        val name = intent.getStringExtra(EXTRA_NAME).orEmpty()
                        val duration = intent.getLongExtra(EXTRA_DURATION_MS, -1L).takeIf { it > 0L }
                        app.systemFeedbackEngine.onJarvisPlaySequence(name, duration)
                    }

                    ACTION_THERMAL_ALERT -> {
                        val temp = if (intent.hasExtra(EXTRA_TEMP_C)) {
                            intent.getFloatExtra(EXTRA_TEMP_C, Float.NaN).takeIf { !it.isNaN() }
                        } else {
                            null
                        }
                        val active = if (intent.hasExtra(EXTRA_ACTIVE)) {
                            intent.getBooleanExtra(EXTRA_ACTIVE, true)
                        } else {
                            null
                        }
                        app.systemFeedbackEngine.onJarvisThermalAlert(temp, active)
                    }

                    ACTION_CLEAR -> {
                        app.systemFeedbackEngine.clearJarvisOverride()
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_TTS_LEVEL = "com.glyphstudio.app.action.TTS_LEVEL"
        const val ACTION_PLAY_SEQUENCE = "com.glyphstudio.app.action.PLAY_SEQUENCE"
        const val ACTION_THERMAL_ALERT = "com.glyphstudio.app.action.THERMAL_ALERT"
        const val ACTION_CLEAR = "com.glyphstudio.app.action.CLEAR"

        const val EXTRA_LEVEL = "level"
        const val EXTRA_NAME = "name"
        const val EXTRA_DURATION_MS = "duration_ms"
        const val EXTRA_TEMP_C = "temp_c"
        const val EXTRA_ACTIVE = "active"
    }
}

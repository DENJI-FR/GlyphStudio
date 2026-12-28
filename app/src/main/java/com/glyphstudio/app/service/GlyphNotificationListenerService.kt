package com.glyphstudio.app.service

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.glyphstudio.app.GlyphStudioApp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Strictly on-device [NotificationListenerService] powering two optional System Gauges:
 * 1. Ongoing download/transfer progress mirrored onto Arc C (`0..19`).
 * 2. VIP app / sender keyword rules mapped to saved Composer sequences or Animation presets.
 *
 * Notification text is never logged, stored, or transmitted off-device.
 */
class GlyphNotificationListenerService : NotificationListenerService() {

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        sbn ?: return
        if (sbn.packageName == packageName) return
        val app = application as? GlyphStudioApp ?: return
        if (!app.glyphController.isHardwarePhone3a) return

        val extras = sbn.notification?.extras ?: return
        app.appScope.launch {
            val progressEnabled = app.animationStore.notifProgressEnabledFlow.first()
            if (progressEnabled && sbn.isOngoing) {
                val max = extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0)
                val progress = extras.getInt(Notification.EXTRA_PROGRESS, 0)
                val indeterminate = extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false)
                if (max > 0 && !indeterminate) {
                    app.glyphController.init()
                    app.systemFeedbackEngine.onNotificationProgress(progress, max)
                    return@launch
                }
            }

            val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
            val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
            app.glyphController.init()
            app.systemFeedbackEngine.onNotificationPostedForVip(
                packageName = sbn.packageName.orEmpty(),
                title = title,
                text = text
            )
        }
    }

    companion object {
        fun isAccessGranted(context: Context): Boolean {
            val flat = Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners"
            ) ?: return false
            val target = ComponentName(context, GlyphNotificationListenerService::class.java).flattenToString()
            return flat.split(":").any { it.equals(target, ignoreCase = true) }
        }
    }
}

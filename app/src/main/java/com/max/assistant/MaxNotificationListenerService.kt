package com.max.assistant

import android.app.Notification
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationManagerCompat

/**
 * Reads active device notifications only after the user explicitly enables Notification Access
 * in Android Settings.
 */
class MaxNotificationListenerService : NotificationListenerService() {

    data class NotificationSummary(
        val appName: String,
        val title: String,
        val text: String,
        val postTime: Long
    )

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
    }

    override fun onListenerDisconnected() {
        if (instance === this) {
            instance = null
        }
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        super.onDestroy()
    }

    fun readRecentNotifications(maxCount: Int = 5): List<NotificationSummary> {
        val list = try {
            activeNotifications ?: emptyArray()
        } catch (_: SecurityException) {
            return emptyList()
        } catch (_: Exception) {
            return emptyList()
        }
        val pm = packageManager
        return list.asSequence()
            .filter { it.packageName != packageName }
            .filter { !it.isOngoing }
            .filter { (it.notification.flags and Notification.FLAG_GROUP_SUMMARY) == 0 }
            .sortedByDescending { it.postTime }
            .mapNotNull { sbn -> toSummary(sbn, pm) }
            .take(maxCount)
            .toList()
    }

    private fun toSummary(
        sbn: StatusBarNotification,
        pm: android.content.pm.PackageManager
    ): NotificationSummary? {
        val extras = sbn.notification.extras ?: return null
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val body = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT))
            ?.toString()?.trim().orEmpty()
        if (title.isBlank() && body.isBlank()) return null

        val appLabel = UniversalAppLauncher.getApplicationInfoCompat(pm, sbn.packageName, 0)
            ?.let { info ->
                try {
                    pm.getApplicationLabel(info).toString()
                } catch (_: Exception) {
                    null
                }
            } ?: sbn.packageName.substringAfterLast('.')
        return NotificationSummary(
            appName = appLabel,
            title = title,
            text = body,
            postTime = sbn.postTime
        )
    }

    companion object {
        @Volatile
        var instance: MaxNotificationListenerService? = null

        fun isNotificationAccessEnabled(ctx: Context): Boolean = try {
            NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)
        } catch (_: Exception) {
            false
        }
    }
}

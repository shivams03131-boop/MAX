package com.max.assistant

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.Toast

/**
 * Lightweight, non-exported Activity triggered ONLY when the user explicitly taps MAX's
 * "Open [App Name]" notification action button.
 *
 * Why an Activity instead of a BroadcastReceiver or Service:
 * - Android 12–16 prohibits notification trampolines (BroadcastReceiver/Service starting an Activity).
 * - Tapping a Notification.Action does NOT honor setAutoCancel(true), so this Activity cancels
 *   ONLY MAX's specific launch notification ID before launching the target app.
 */
class AppLaunchProxyActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val incoming = intent
        if (incoming?.action != ACTION_LAUNCH_FROM_NOTIFICATION) {
            finish()
            return
        }

        val notifId = incoming.getIntExtra(EXTRA_NOTIFICATION_ID, -1)
        val appLabel = incoming.getStringExtra(EXTRA_APP_LABEL).orEmpty().ifBlank { "App" }
        val packageName = incoming.getStringExtra(EXTRA_PACKAGE_NAME).orEmpty()
        val isHindi = incoming.getBooleanExtra(EXTRA_IS_HINDI, true)

        @Suppress("DEPRECATION")
        val targetIntent: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            incoming.getParcelableExtra(EXTRA_TARGET_INTENT, Intent::class.java)
        } else {
            incoming.getParcelableExtra(EXTRA_TARGET_INTENT)
        }

        // Remove ONLY MAX's own prompt notification for this request; never touch other apps' notifications.
        if (notifId > 0) {
            BackgroundLaunchPolicy.clearLaunchNotification(this, notifId)
        }

        val launched = AppLaunchManager.launchFromNotificationAction(
            ctx = this,
            targetIntent = targetIntent,
            appLabel = appLabel,
            packageName = packageName
        )

        if (!launched) {
            val msg = if (isHindi) {
                "$appLabel ऐप अब उपलब्ध नहीं है या खोला नहीं जा सका।"
            } else {
                "$appLabel is no longer installed or couldn't be opened."
            }
            Toast.makeText(applicationContext, msg, Toast.LENGTH_SHORT).show()
        }

        finish()
    }

    companion object {
        const val ACTION_LAUNCH_FROM_NOTIFICATION = "com.max.assistant.action.LAUNCH_FROM_NOTIFICATION"
        const val EXTRA_NOTIFICATION_ID = "extra_notification_id"
        const val EXTRA_TARGET_INTENT = "extra_target_intent"
        const val EXTRA_APP_LABEL = "extra_app_label"
        const val EXTRA_PACKAGE_NAME = "extra_package_name"
        const val EXTRA_IS_HINDI = "extra_is_hindi"

        fun createIntent(
            ctx: Context,
            notifId: Int,
            targetIntent: Intent,
            appLabel: String,
            packageName: String,
            isHindi: Boolean
        ): Intent = Intent(ctx, AppLaunchProxyActivity::class.java).apply {
            action = ACTION_LAUNCH_FROM_NOTIFICATION
            putExtra(EXTRA_NOTIFICATION_ID, notifId)
            putExtra(EXTRA_TARGET_INTENT, Intent(targetIntent))
            putExtra(EXTRA_APP_LABEL, appLabel)
            putExtra(EXTRA_PACKAGE_NAME, packageName)
            putExtra(EXTRA_IS_HINDI, isHindi)
        }
    }
}

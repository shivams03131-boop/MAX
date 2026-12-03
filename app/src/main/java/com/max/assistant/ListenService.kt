package com.max.assistant

import android.Manifest
import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.content.ContextCompat
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Explicit user-controlled microphone foreground service for MAX background listening.
 * Never starts silently: requires RECORD_AUDIO permission and shows a persistent notification
 * with a "Stop Listening" action button.
 */
class ListenService : Service() {

    sealed interface StartOutcome {
        data object Started : StartOutcome
        data object AlreadyRunning : StartOutcome
        data object MissingMicPermission : StartOutcome
        data class Restricted(val detail: String) : StartOutcome
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_LISTENING) {
            Log.i(TAG, "Stop Listening action triggered; shutting down ListenService.")
            stopForegroundSafely()
            isRunning.set(false)
            MaxController.init(applicationContext)
            MaxController.setConversation(false)
            stopSelf()
            return START_NOT_STICKY
        }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            Log.w(TAG, "RECORD_AUDIO permission missing; refusing to start microphone foreground service.")
            isRunning.set(false)
            MaxController.init(applicationContext)
            MaxController.setConversation(false)
            MaxController.notifyMicPermissionMissing()
            stopSelf()
            return START_NOT_STICKY
        }

        val notification = buildNotification(
            context = this,
            subtitle = currentSubtitle(this)
        )
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (se: SecurityException) {
            Log.e(TAG, "SecurityException starting microphone FGS: ${se.message}")
            isRunning.set(false)
            stopSelf()
            return START_NOT_STICKY
        } catch (e: Exception) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                e is ForegroundServiceStartNotAllowedException
            ) {
                Log.e(TAG, "Android blocked background microphone FGS start: ${e.message}")
                isRunning.set(false)
                stopSelf()
                return START_NOT_STICKY
            }
            throw e
        }

        val alreadyActive = !isRunning.compareAndSet(false, true)
        ensureAppCheckConfigured(applicationContext)
        MaxController.init(applicationContext)
        if (!alreadyActive || !MaxController.uiState.value.conversationOn) {
            MaxController.setConversation(true)
        }
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // User explicitly keeping foreground service running across app switches;
        // notification remains visible with "Stop Listening" action.
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        isRunning.set(false)
        stopForegroundSafely()
        MaxController.setConversation(false)
        super.onDestroy()
    }

    private fun stopForegroundSafely() {
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Exception) {
        }
    }

    companion object {
        private const val TAG = "ListenService"
        const val CHANNEL_ID = "max"
        const val NOTIFICATION_ID = 1
        const val ACTION_START_LISTENING = "com.max.assistant.action.START_LISTENING"
        const val ACTION_STOP_LISTENING = "com.max.assistant.action.STOP_LISTENING"

        private val isRunning = AtomicBoolean(false)

        fun isServiceRunning(): Boolean = isRunning.get()

        internal fun resetRunningStateForTesting() {
            isRunning.set(false)
        }

        fun start(ctx: Context): StartOutcome {
            if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                return StartOutcome.MissingMicPermission
            }
            if (isRunning.get() && MaxController.uiState.value.conversationOn) {
                updateNotification(ctx, currentSubtitle(ctx))
                return StartOutcome.AlreadyRunning
            }
            val intent = Intent(ctx, ListenService::class.java).apply {
                action = ACTION_START_LISTENING
            }
            return try {
                ContextCompat.startForegroundService(ctx, intent)
                StartOutcome.Started
            } catch (se: SecurityException) {
                StartOutcome.Restricted(se.message ?: "SecurityException")
            } catch (e: Exception) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    e is ForegroundServiceStartNotAllowedException
                ) {
                    StartOutcome.Restricted(e.message ?: "ForegroundServiceStartNotAllowedException")
                } else {
                    StartOutcome.Restricted(e.message ?: e::class.java.simpleName)
                }
            }
        }

        fun stop(ctx: Context) {
            isRunning.set(false)
            MaxController.setConversation(false)
            try {
                ctx.stopService(Intent(ctx, ListenService::class.java))
            } catch (_: Exception) {
            }
        }

        fun updateNotification(ctx: Context, subtitle: String) {
            if (!isRunning.get()) return
            val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
            nm.notify(NOTIFICATION_ID, buildNotification(ctx, subtitle))
        }

        internal fun currentSubtitle(ctx: Context): String {
            val state = MaxController.uiState.value
            return if (state.wakeWordOn) {
                ctx.getString(R.string.notification_listening_wake_subtitle)
            } else {
                ctx.getString(R.string.notification_listening_direct_subtitle)
            }
        }

        internal fun buildNotification(context: Context, subtitle: String): Notification {
            val nm = context.getSystemService(NotificationManager::class.java)
            nm?.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.notification_channel_name),
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = context.getString(R.string.notification_channel_desc)
                    setShowBadge(false)
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                }
            )

            val openAppIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val openAppPendingIntent = PendingIntent.getActivity(
                context,
                100,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val stopIntent = Intent(context, ListenService::class.java).apply {
                action = ACTION_STOP_LISTENING
            }
            val stopPendingIntent = PendingIntent.getService(
                context,
                101,
                stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val stopAction = Notification.Action.Builder(
                null,
                context.getString(R.string.notification_action_stop),
                stopPendingIntent
            ).build()

            return Notification.Builder(context, CHANNEL_ID)
                .setContentTitle(context.getString(R.string.notification_listening_title))
                .setContentText(subtitle)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_SERVICE)
                .setContentIntent(openAppPendingIntent)
                .addAction(stopAction)
                .build()
        }
    }
}

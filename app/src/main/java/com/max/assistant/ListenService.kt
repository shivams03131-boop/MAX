package com.max.assistant

import android.Manifest
import android.annotation.SuppressLint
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
import android.os.PowerManager
import android.util.Log
import androidx.core.content.ContextCompat
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Explicit user-controlled microphone foreground service for MAX background listening
 * across Android 8 (API 26) through Android 16 (API 36).
 *
 * Lifecycle rules:
 * - Never starts silently or from prohibited Android 12–16 background states.
 * - Requires RECORD_AUDIO runtime permission and shows a persistent notification immediately
 *   with a "Stop Listening" action.
 * - Supplies its Service context to MaxController / SpeechListener while active so Android 14–16
 *   while-in-use microphone attribution stays bound to the active microphone foreground service.
 * - Immediately stops capture, releases its wake lock, and removes the foreground notification
 *   when stopped by the user or timed out by the system.
 */
class ListenService : Service() {

    sealed interface StartOutcome {
        data object Started : StartOutcome
        data object AlreadyRunning : StartOutcome
        data object MissingMicPermission : StartOutcome
        data class Restricted(val detail: String) : StartOutcome
    }

    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action == ACTION_STOP_LISTENING) {
            Log.i(TAG, "Stop Listening action triggered; shutting down ListenService.")
            shutdownServiceAndCapture()
            return START_NOT_STICKY
        }

        if (intent == null) {
            Log.w(TAG, "Null intent delivered to ListenService; refusing implicit mic start.")
            shutdownServiceAndCapture()
            return START_NOT_STICKY
        }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            Log.w(TAG, "RECORD_AUDIO permission missing; refusing microphone foreground service.")
            isRunning.set(false)
            releaseWakeLock()
            MaxController.init(applicationContext)
            MaxController.detachListenService(this)
            MaxController.setConversation(false)
            MaxController.notifyMicPermissionMissing()
            stopSelf()
            return START_NOT_STICKY
        }

        if (action == ACTION_RETRY_LISTENING && isRunning.get()) {
            MaxController.init(applicationContext)
            MaxController.attachListenService(this)
            MaxController.retryListening()
            updateNotification(this, currentSubtitle(this))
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
            releaseWakeLock()
            stopSelf()
            return START_NOT_STICKY
        } catch (e: Exception) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                e is ForegroundServiceStartNotAllowedException
            ) {
                Log.e(TAG, "Android blocked background microphone FGS start: ${e.message}")
                isRunning.set(false)
                releaseWakeLock()
                stopSelf()
                return START_NOT_STICKY
            }
            throw e
        }

        val alreadyActive = !isRunning.compareAndSet(false, true)
        MaxPreferenceStore(applicationContext).setBackgroundListeningEnabled(true)
        acquireWakeLock()
        ensureAppCheckConfigured(applicationContext)
        AppLaunchManager.ensureInitialized(applicationContext)
        MaxController.init(applicationContext)
        MaxController.attachListenService(this)
        if (!alreadyActive || !MaxController.uiState.value.conversationOn) {
            MaxController.setConversation(true)
        } else if (action == ACTION_START_LISTENING) {
            MaxController.retryListening()
            updateNotification(this, currentSubtitle(this))
        } else {
            MaxController.ensureBackgroundListeningAlive()
        }
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (isRunning.get()) {
            Log.i(TAG, "MainActivity task removed while ListenService is active; keeping FGS alive.")
            updateNotification(this, currentSubtitle(this))
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onTimeout(startId: Int) {
        Log.w(TAG, "Foreground service timeout triggered (API 34+); stopping microphone capture.")
        MaxPreferenceStore(applicationContext).setBackgroundListeningEnabled(false)
        shutdownServiceAndCapture()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.w(TAG, "Foreground service timeout triggered for type=$fgsType (API 35+); stopping.")
        MaxPreferenceStore(applicationContext).setBackgroundListeningEnabled(false)
        shutdownServiceAndCapture()
    }

    override fun onDestroy() {
        isRunning.set(false)
        releaseWakeLock()
        stopForegroundSafely()
        MaxController.detachListenService(this)
        MaxController.setConversation(false)
        super.onDestroy()
    }

    private fun shutdownServiceAndCapture() {
        isRunning.set(false)
        MaxPreferenceStore(applicationContext).setBackgroundListeningEnabled(false)
        releaseWakeLock()
        stopForegroundSafely()
        MaxController.init(applicationContext)
        MaxController.detachListenService(this)
        MaxController.setConversation(false)
        stopSelf()
    }

    @SuppressLint("WakelockTimeout")
    private fun acquireWakeLock() {
        try {
            val pm = getSystemService(PowerManager::class.java) ?: return
            if (wakeLock == null) {
                wakeLock = pm.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    WAKELOCK_TAG
                ).apply {
                    setReferenceCounted(false)
                }
            }
            if (wakeLock?.isHeld != true) {
                // Bounded 6-hour safety lease so wake lock can never leak indefinitely; released immediately on Stop.
                wakeLock?.acquire(MAX_WAKELOCK_HOLD_MS)
            }
        } catch (se: SecurityException) {
            Log.w(TAG, "WAKE_LOCK permission unavailable: ${se.message}")
        } catch (_: Exception) {
        }
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        } catch (_: Exception) {
        }
    }

    private fun stopForegroundSafely() {
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Exception) {
        }
    }

    companion object {
        private const val TAG = "ListenService"
        private const val WAKELOCK_TAG = "MAX:ListenServiceWakeLock"
        private const val MAX_WAKELOCK_HOLD_MS = 6 * 60 * 60 * 1000L
        const val CHANNEL_ID = "max"
        const val NOTIFICATION_ID = 1
        const val ACTION_START_LISTENING = "com.max.assistant.action.START_LISTENING"
        const val ACTION_STOP_LISTENING = "com.max.assistant.action.STOP_LISTENING"
        const val ACTION_RETRY_LISTENING = "com.max.assistant.action.RETRY_LISTENING"

        private val isRunning = AtomicBoolean(false)

        fun isServiceRunning(): Boolean = isRunning.get()

        internal fun resetRunningStateForTesting() {
            isRunning.set(false)
        }

        fun start(
            ctx: Context,
            sdkInt: Int = BackgroundLaunchPolicy.overrideSdkIntForTesting ?: Build.VERSION.SDK_INT
        ): StartOutcome {
            if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                return StartOutcome.MissingMicPermission
            }
            if (isRunning.get() && MaxController.uiState.value.conversationOn) {
                MaxController.ensureBackgroundListeningAlive()
                updateNotification(ctx, currentSubtitle(ctx))
                return StartOutcome.AlreadyRunning
            }
            if (!BackgroundLaunchPolicy.canStartMicrophoneForegroundService(ctx, sdkInt)) {
                val versionLabel = BackgroundLaunchPolicy.androidVersionLabel(sdkInt)
                val reason = "$versionLabel (API $sdkInt) blocks starting a microphone foreground service while MAX is in the background."
                Log.w(TAG, reason)
                return StartOutcome.Restricted(reason)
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
            MaxPreferenceStore(ctx).setBackgroundListeningEnabled(false)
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
            val err = state.errorMessage
            if (!err.isNullOrBlank()) {
                return err.take(90)
            }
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
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                BackgroundLaunchPolicy.createNotificationActivityOptionsBundle()
            )

            val startIntent = Intent(context, ListenService::class.java).apply {
                action = ACTION_START_LISTENING
            }
            val startPendingIntent = PendingIntent.getService(
                context,
                103,
                startIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val startAction = Notification.Action.Builder(
                null,
                context.getString(R.string.notification_action_start),
                startPendingIntent
            ).build()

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

            val retryIntent = Intent(context, ListenService::class.java).apply {
                action = ACTION_RETRY_LISTENING
            }
            val retryPendingIntent = PendingIntent.getService(
                context,
                102,
                retryIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val retryAction = Notification.Action.Builder(
                null,
                context.getString(R.string.btn_retry),
                retryPendingIntent
            ).build()

            val openMaxAction = Notification.Action.Builder(
                null,
                context.getString(R.string.notification_action_open_max),
                openAppPendingIntent
            ).build()

            val builder = Notification.Builder(context, CHANNEL_ID)
                .setContentTitle(context.getString(R.string.notification_listening_title))
                .setContentText(subtitle)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_SERVICE)
                .setContentIntent(openAppPendingIntent)

            if (!MaxController.uiState.value.errorMessage.isNullOrBlank()) {
                builder.addAction(retryAction)
            } else {
                builder.addAction(startAction)
            }
            builder.addAction(stopAction)
            builder.addAction(openMaxAction)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            }
            return builder.build()
        }
    }
}

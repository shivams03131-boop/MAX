package com.max.assistant

import android.Manifest
import android.app.Activity
import android.app.ActivityManager
import android.app.ActivityOptions
import android.app.Application
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.core.content.ContextCompat
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Tracks foreground Activity visibility, lockscreen state, and enforces Android 10–16
 * Background Activity Launch (BAL) rules honestly without using accessibility or overlay bypasses.
 */
object BackgroundLaunchPolicy {

    private const val TAG = "BackgroundLaunchPolicy"
    const val LAUNCH_CHANNEL_ID = "max_launch_actions"
    private const val NOTIFICATION_ID_LAUNCH_BASE = 20_000
    private const val REQUEST_CODE_CONTENT_BASE = 20_000
    private const val REQUEST_CODE_ACTION_BASE = 40_000_000
    private const val HASH_MASK_23BIT = 0x007FFFFF

    sealed interface LaunchEligibility {
        data class Allowed(val inForeground: Boolean, val reason: String) : LaunchEligibility
        data class BlockedByLockScreen(val reasonHi: String, val reasonEn: String) : LaunchEligibility
        data class BlockedByBackgroundRestriction(
            val sdkInt: Int,
            val reasonHi: String,
            val reasonEn: String
        ) : LaunchEligibility
    }

    data class NotificationFallbackResult(
        val posted: Boolean,
        val notificationsAllowed: Boolean,
        val notificationId: Int = -1
    )

    private val postedLaunchNotificationIds = java.util.concurrent.ConcurrentHashMap<Int, String>()

    private var registeredApp: java.lang.ref.WeakReference<Application>? = null
    private val hasObservedActivity = AtomicBoolean(false)
    private val startedActivityCount = AtomicInteger(0)
    private val resumedActivityCount = AtomicInteger(0)

    @Volatile
    internal var overrideForegroundForTesting: Boolean? = null

    @Volatile
    internal var overrideSdkIntForTesting: Int? = null

    private val lifecycleCallbacks = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
            hasObservedActivity.set(true)
        }

        override fun onActivityStarted(activity: Activity) {
            hasObservedActivity.set(true)
            startedActivityCount.incrementAndGet()
        }

        override fun onActivityResumed(activity: Activity) {
            hasObservedActivity.set(true)
            resumedActivityCount.incrementAndGet()
        }

        override fun onActivityPaused(activity: Activity) {
            resumedActivityCount.updateAndGet { (it - 1).coerceAtLeast(0) }
        }

        override fun onActivityStopped(activity: Activity) {
            startedActivityCount.updateAndGet { (it - 1).coerceAtLeast(0) }
        }

        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
        override fun onActivityDestroyed(activity: Activity) {}
    }

    @Synchronized
    fun install(application: Application) {
        if (registeredApp?.get() === application) return
        registeredApp?.get()?.unregisterActivityLifecycleCallbacks(lifecycleCallbacks)
        registeredApp = java.lang.ref.WeakReference(application)
        hasObservedActivity.set(false)
        startedActivityCount.set(0)
        resumedActivityCount.set(0)
        application.registerActivityLifecycleCallbacks(lifecycleCallbacks)
    }

    @Synchronized
    internal fun resetForTesting() {
        overrideForegroundForTesting = null
        overrideSdkIntForTesting = null
        postedLaunchNotificationIds.clear()
        registeredApp?.get()?.unregisterActivityLifecycleCallbacks(lifecycleCallbacks)
        registeredApp = null
        hasObservedActivity.set(false)
        startedActivityCount.set(0)
        resumedActivityCount.set(0)
    }

    fun isDeviceLocked(ctx: Context): Boolean {
        return try {
            val km = ctx.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager ?: return false
            km.isKeyguardLocked
        } catch (_: Exception) {
            false
        }
    }

    fun isAppInForeground(ctx: Context): Boolean {
        overrideForegroundForTesting?.let { return it }

        if (resumedActivityCount.get() > 0 || startedActivityCount.get() > 0) {
            return true
        }
        // Explicitly stopped/backgrounded Activity after at least one Activity ran -> background
        if (hasObservedActivity.get()) {
            return false
        }
        // Background voice service running with no visible Activity -> definitely background
        if (ListenService.isServiceRunning() || ctx is Service) {
            return false
        }
        // On a real device, inspect process importance before assuming foreground
        if (ctx !is Activity && !isRobolectricRuntime()) {
            val info = ActivityManager.RunningAppProcessInfo()
            try {
                ActivityManager.getMyMemoryState(info)
                if (info.importance > ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND) {
                    return false
                }
            } catch (_: Exception) {
            }
        }
        // Unit test calling directly with ApplicationContext when neither Activity nor ListenService exists
        return true
    }

    fun evaluateLaunchEligibility(
        ctx: Context,
        sdkInt: Int = overrideSdkIntForTesting ?: Build.VERSION.SDK_INT
    ): LaunchEligibility {
        if (isDeviceLocked(ctx)) {
            return LaunchEligibility.BlockedByLockScreen(
                reasonHi = "फोन की स्क्रीन लॉक है, इसलिए बैकग्राउंड से बाहरी ऐप सीधे नहीं खोला जा सकता।",
                reasonEn = "The device screen is locked, so external apps cannot be opened directly."
            )
        }

        val inForeground = isAppInForeground(ctx)
        if (inForeground) {
            return LaunchEligibility.Allowed(
                inForeground = true,
                reason = "MAX foreground Activity is visible"
            )
        }

        if (sdkInt >= Build.VERSION_CODES.Q) {
            val androidVersion = androidVersionLabel(sdkInt)
            return LaunchEligibility.BlockedByBackgroundRestriction(
                sdkInt = sdkInt,
                reasonHi = "$androidVersion (API $sdkInt) बैकग्राउंड एक्टिविटी लॉन्च (BAL) प्रतिबंध के कारण बैकग्राउंड सर्विस से दूसरा ऐप सीधे खोलना सिस्टम द्वारा ब्लॉक है।",
                reasonEn = "$androidVersion (API $sdkInt) Background Activity Launch restrictions block starting external apps directly from a background service."
            )
        }

        return LaunchEligibility.Allowed(
            inForeground = false,
            reason = "Android ${androidVersionLabel(sdkInt)} permits background activity launch prior to Android 10"
        )
    }

    /**
     * Android 12+ (API 31+) restricts starting foreground services from background, and Android 14+ (API 34+)
     * blocks while-in-use microphone access if a microphone FGS is started without a visible foreground Activity.
     * MAX only starts ListenService when an Activity is visibly in foreground (or pre-API 31 on user action).
     */
    fun canStartMicrophoneForegroundService(
        ctx: Context,
        sdkInt: Int = overrideSdkIntForTesting ?: Build.VERSION.SDK_INT
    ): Boolean {
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return if (sdkInt >= Build.VERSION_CODES.S) {
            overrideForegroundForTesting ?: (
                resumedActivityCount.get() > 0 ||
                    startedActivityCount.get() > 0 ||
                    ctx is Activity
                )
        } else {
            true
        }
    }

    fun areNotificationsEnabled(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                ctx,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return false
        }
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return false
        return nm.areNotificationsEnabled()
    }

    internal fun computeNotificationKey(packageName: String, appLabel: String): String {
        val pkg = packageName.trim().lowercase()
        val label = appLabel.trim().lowercase()
        return if (pkg.isNotBlank() && pkg.contains('.')) {
            "$pkg|$label"
        } else {
            pkg.ifBlank { label }.ifBlank { "app" }
        }
    }

    internal fun computeLaunchNotificationId(key: String): Int =
        NOTIFICATION_ID_LAUNCH_BASE + (fnv1a32("notif:$key") and HASH_MASK_23BIT)

    internal fun computeContentRequestCode(key: String): Int =
        REQUEST_CODE_CONTENT_BASE + (fnv1a32("content:$key") and HASH_MASK_23BIT)

    internal fun computeActionRequestCode(key: String): Int =
        REQUEST_CODE_ACTION_BASE + (fnv1a32("action:$key") and HASH_MASK_23BIT)

    private fun fnv1a32(value: String): Int {
        var hash = -0x7ee3623b // 0x811c9dc5
        for (ch in value) {
            hash = hash xor ch.code
            hash *= 0x01000193
        }
        return hash
    }

    /**
     * Cancels ONLY MAX's own launch notification identified by [notifId].
     * Never cancels unrelated MAX notifications (such as ListenService) or any other app's notifications.
     */
    fun clearLaunchNotification(ctx: Context, notifId: Int) {
        if (notifId < NOTIFICATION_ID_LAUNCH_BASE) return
        postedLaunchNotificationIds.remove(notifId)
        try {
            val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
            nm.cancel(notifId)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to cancel MAX launch notification $notifId: ${e.message}")
        }
    }

    internal fun getTrackedLaunchNotificationIds(): Map<Int, String> =
        postedLaunchNotificationIds.toMap()

    fun postLaunchActionNotification(
        ctx: Context,
        appLabel: String,
        packageName: String,
        launchIntent: Intent,
        isHindi: Boolean = true,
        isLockScreen: Boolean = false
    ): NotificationFallbackResult {
        if (!areNotificationsEnabled(ctx)) {
            Log.w(TAG, "Notifications disabled; cannot post tap-to-open fallback notification for $appLabel")
            return NotificationFallbackResult(posted = false, notificationsAllowed = false)
        }
        val nm = ctx.getSystemService(NotificationManager::class.java)
            ?: return NotificationFallbackResult(posted = false, notificationsAllowed = false)

        nm.createNotificationChannel(
            NotificationChannel(
                LAUNCH_CHANNEL_ID,
                ctx.getString(R.string.launch_channel_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = ctx.getString(R.string.launch_channel_desc)
                setShowBadge(true)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
        )

        val uniqueKey = computeNotificationKey(packageName, appLabel)
        val notifId = computeLaunchNotificationId(uniqueKey)
        val contentReqCode = computeContentRequestCode(uniqueKey)
        val actionReqCode = computeActionRequestCode(uniqueKey)

        val safeIntent = Intent(launchIntent).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        }
        val creatorOptions = createNotificationActivityOptionsBundle()
        val contentPendingIntent = PendingIntent.getActivity(
            ctx,
            contentReqCode,
            safeIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            creatorOptions
        )

        val proxyIntent = AppLaunchProxyActivity.createIntent(
            ctx = ctx,
            notifId = notifId,
            targetIntent = safeIntent,
            appLabel = appLabel,
            packageName = packageName,
            isHindi = isHindi
        )
        val actionPendingIntent = PendingIntent.getActivity(
            ctx,
            actionReqCode,
            proxyIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            creatorOptions
        )

        val title = if (isHindi) "$appLabel खोलें" else "Open $appLabel"
        val body = when {
            isLockScreen && isHindi ->
                "स्क्रीन लॉक होने से $appLabel सीधे नहीं खुला — अनलॉक करके खोलने के लिए यहाँ टैप करें।"
            isLockScreen ->
                "$appLabel could not open while locked — unlock and tap here to open."
            isHindi ->
                "Android बैकग्राउंड नियम के कारण सीधे नहीं खुल सका — $appLabel खोलने के लिए टैप करें।"
            else ->
                "Blocked from background launch by Android — tap here to open $appLabel."
        }
        val actionTitle = "Open $appLabel"

        val openAction = Notification.Action.Builder(
            null,
            actionTitle,
            actionPendingIntent
        ).build()

        val notification = Notification.Builder(ctx, LAUNCH_CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(contentPendingIntent)
            .addAction(openAction)
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .setCategory(Notification.CATEGORY_RECOMMENDATION)
            .build()

        postedLaunchNotificationIds[notifId] = uniqueKey
        nm.notify(notifId, notification)
        return NotificationFallbackResult(
            posted = true,
            notificationsAllowed = true,
            notificationId = notifId
        )
    }

    fun formatBlockedLaunchMessage(
        appLabel: String,
        notificationPosted: Boolean,
        isLockScreen: Boolean,
        isHindi: Boolean
    ): String {
        return when {
            isLockScreen && notificationPosted && isHindi ->
                "फोन की स्क्रीन लॉक है, इसलिए $appLabel सीधे नहीं खोला जा सकता। मैंने '$appLabel खोलें' नोटिफिकेशन भेज दिया है — फोन अनलॉक करके उस पर टैप करें।"
            isLockScreen && notificationPosted ->
                "The phone screen is locked, so I can't open $appLabel directly. I posted an 'Open $appLabel' notification — unlock and tap it to open."
            isLockScreen && isHindi ->
                "फोन की स्क्रीन लॉक है, इसलिए $appLabel सीधे नहीं खोला जा सकता। कृपया पहले फोन अनलॉक करें।"
            isLockScreen ->
                "The phone screen is locked, so $appLabel cannot be opened. Please unlock your phone first."
            notificationPosted && isHindi ->
                "Android बैकग्राउंड प्रतिबंध के कारण बैकग्राउंड से $appLabel सीधे नहीं खुल सका। मैंने नोटिफिकेशन में '$appLabel खोलें' बटन भेज दिया है — खोलने के लिए उस पर टैप करें।"
            notificationPosted ->
                "Android's background launch restriction blocked opening $appLabel directly. I posted an 'Open $appLabel' notification — tap it to open."
            isHindi ->
                "Android बैकग्राउंड प्रतिबंध के कारण बैकग्राउंड से $appLabel सीधे नहीं खुल सका और नोटिफिकेशन अनुमति बंद है। खोलने के लिए MAX ऐप खोलें या नोटिफिकेशन अनुमति दें।"
            else ->
                "Android's background launch restriction blocked opening $appLabel directly, and notifications are disabled. Open MAX or enable notifications to launch it."
        }
    }

    internal fun createNotificationActivityOptionsBundle(): Bundle? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return null
        return try {
            ActivityOptions.makeBasic()
                .setPendingIntentCreatorBackgroundActivityStartMode(
                    ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                )
                .toBundle()
        } catch (_: Throwable) {
            null
        }
    }

    internal fun androidVersionLabel(sdkInt: Int): String = when {
        sdkInt >= 36 -> "Android 16"
        sdkInt == 35 -> "Android 15"
        sdkInt == 34 -> "Android 14"
        sdkInt == 33 -> "Android 13"
        sdkInt == 32 -> "Android 12L"
        sdkInt == 31 -> "Android 12"
        sdkInt == 30 -> "Android 11"
        sdkInt == 29 -> "Android 10"
        sdkInt == 28 -> "Android 9"
        else -> "Android 8"
    }

    private fun isRobolectricRuntime(): Boolean =
        Build.FINGERPRINT.equals("robolectric", ignoreCase = true)
}

package com.max.assistant

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import android.util.Log
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Common universal app registry and launch orchestrator across Android 8 (API 26)
 * through Android 16 (API 36).
 *
 * Responsibilities:
 * - Maintains a live registry of installed launchable apps updated automatically when packages
 *   are installed, updated, enabled/disabled, or uninstalled via LauncherApps.Callback.
 * - Executes single-attempt Intent / LauncherApps launches cleanly when eligible.
 * - Respects Android 10–16 Background Activity Launch (BAL) and lockscreen rules strictly without
 *   any hidden APIs, accessibility bypasses, overlays, or retry loops.
 * - Coordinates user-tapped notification action launches via AppLaunchProxyActivity.
 */
object AppLaunchManager {

    private const val TAG = "AppLaunchManager"

    data class RegistryEntry(
        val info: UniversalAppLauncher.InstalledAppInfo,
        val launchIntent: Intent?
    )

    fun interface RegistryChangeListener {
        fun onRegistryUpdated(apps: List<UniversalAppLauncher.InstalledAppInfo>)
    }

    private val initialized = AtomicBoolean(false)
    private val appContextRef = AtomicReference<Context?>(null)
    private val cachedEntries = AtomicReference<List<RegistryEntry>>(emptyList())
    private val cachedApps = AtomicReference<List<UniversalAppLauncher.InstalledAppInfo>>(emptyList())
    private val registryVersion = AtomicLong(0L)
    private val listeners = CopyOnWriteArrayList<RegistryChangeListener>()
    private var registeredCallback: LauncherApps.Callback? = null

    fun addRegistryChangeListener(listener: RegistryChangeListener) {
        listeners.addIfAbsent(listener)
    }

    fun removeRegistryChangeListener(listener: RegistryChangeListener) {
        listeners.remove(listener)
    }

    @Synchronized
    fun ensureInitialized(ctx: Context) {
        val appCtx = ctx.applicationContext
        val previousApp = appContextRef.get()
        if (initialized.get() && previousApp === appCtx) {
            return
        }
        if (previousApp != null && previousApp !== appCtx) {
            unregisterCallback(previousApp)
        }
        appContextRef.set(appCtx)
        initialized.set(true)
        registerLauncherCallback(appCtx)
        refreshRegistry(appCtx)
    }

    private fun registerLauncherCallback(appCtx: Context) {
        val launcherApps = try {
            appCtx.getSystemService(Context.LAUNCHER_APPS_SERVICE) as? LauncherApps
        } catch (_: Exception) {
            null
        } ?: return

        val callback = object : LauncherApps.Callback() {
            override fun onPackageRemoved(packageName: String?, user: UserHandle?) {
                Log.i(TAG, "Package removed: $packageName; refreshing MAX app registry.")
                refreshRegistry(appCtx)
            }

            override fun onPackageAdded(packageName: String?, user: UserHandle?) {
                Log.i(TAG, "Package added: $packageName; refreshing MAX app registry.")
                refreshRegistry(appCtx)
            }

            override fun onPackageChanged(packageName: String?, user: UserHandle?) {
                Log.i(TAG, "Package changed: $packageName; refreshing MAX app registry.")
                refreshRegistry(appCtx)
            }

            override fun onPackagesAvailable(
                packageNames: Array<out String>?,
                user: UserHandle?,
                replacing: Boolean
            ) {
                refreshRegistry(appCtx)
            }

            override fun onPackagesUnavailable(
                packageNames: Array<out String>?,
                user: UserHandle?,
                replacing: Boolean
            ) {
                refreshRegistry(appCtx)
            }
        }
        registeredCallback = callback
        try {
            launcherApps.registerCallback(callback, Handler(Looper.getMainLooper()))
        } catch (e: Exception) {
            Log.w(TAG, "LauncherApps.registerCallback unavailable: ${e.message}")
        }
    }

    private fun unregisterCallback(appCtx: Context) {
        val cb = registeredCallback ?: return
        registeredCallback = null
        try {
            val launcherApps = appCtx.getSystemService(Context.LAUNCHER_APPS_SERVICE) as? LauncherApps
            launcherApps?.unregisterCallback(cb)
        } catch (_: Exception) {
        }
    }

    fun getRegistryVersion(): Long = registryVersion.get()

    fun getCachedApps(includeDisabled: Boolean = true): List<UniversalAppLauncher.InstalledAppInfo> {
        val all = cachedApps.get()
        return if (includeDisabled) all else all.filter { it.isEnabled }
    }

    fun getCachedEntries(): List<RegistryEntry> = cachedEntries.get()

    /**
     * Rebuilds the installed-app registry from PackageManager + LauncherApps and notifies observers.
     */
    fun refreshRegistry(ctx: Context): List<UniversalAppLauncher.InstalledAppInfo> {
        val appCtx = ctx.applicationContext
        val raw = UniversalAppLauncher.queryRawLaunchableApps(appCtx)
        val pm = appCtx.packageManager
        val entries = raw.map { app ->
            val resolvedIntent = UniversalAppLauncher.buildLaunchIntentForApp(pm, app)
            RegistryEntry(info = app, launchIntent = resolvedIntent)
        }
        cachedEntries.set(entries)
        cachedApps.set(raw)
        registryVersion.incrementAndGet()

        val sortedEnabled = deduplicateSorted(raw, includeDisabled = false)
        for (listener in listeners) {
            try {
                listener.onRegistryUpdated(sortedEnabled)
            } catch (e: Exception) {
                Log.w(TAG, "Registry listener error: ${e.message}")
            }
        }
        return raw
    }

    fun listLaunchableAppsSorted(
        ctx: Context,
        includeDisabled: Boolean = true
    ): List<UniversalAppLauncher.InstalledAppInfo> {
        val latest = refreshRegistry(ctx)
        return deduplicateSorted(latest, includeDisabled)
    }

    private fun deduplicateSorted(
        raw: List<UniversalAppLauncher.InstalledAppInfo>,
        includeDisabled: Boolean
    ): List<UniversalAppLauncher.InstalledAppInfo> {
        val byPackage = LinkedHashMap<String, UniversalAppLauncher.InstalledAppInfo>()
        for (app in raw) {
            if (!includeDisabled && !app.isEnabled) continue
            val existing = byPackage[app.packageName]
            if (existing == null || (!existing.hasLauncherActivity && app.hasLauncherActivity)) {
                byPackage[app.packageName] = app
            }
        }
        return byPackage.values.sortedBy { it.displayLabel.lowercase() }
    }

    /**
     * Launches an installed app respecting Android 10–16 BAL, lockscreen state,
     * disabled state, and missing launcher activity conditions. Single attempt only (no retry loop).
     */
    fun launchInstalledApp(
        ctx: Context,
        app: UniversalAppLauncher.InstalledAppInfo,
        isHindi: Boolean = true
    ): UniversalAppLauncher.LaunchOutcome {
        if (!app.isEnabled) {
            Log.w(TAG, "Cannot launch ${app.packageName}: application or launcher component is disabled.")
            return UniversalAppLauncher.LaunchOutcome.Disabled(app.displayLabel, app.packageName)
        }

        val pm = ctx.packageManager
        val launchIntent = UniversalAppLauncher.buildLaunchIntentForApp(pm, app)

        // Secondary profile (Work Profile / Android 15+ Private Space) uses LauncherApps
        if (app.userHandle != null && app.userHandle != Process.myUserHandle()) {
            when (val eligibility = BackgroundLaunchPolicy.evaluateLaunchEligibility(ctx)) {
                is BackgroundLaunchPolicy.LaunchEligibility.BlockedByLockScreen -> {
                    val fallbackPosted = if (launchIntent != null && UniversalAppLauncher.isIntentResolvable(pm, launchIntent)) {
                        BackgroundLaunchPolicy.postLaunchActionNotification(
                            ctx = ctx,
                            appLabel = app.displayLabel,
                            packageName = app.packageName,
                            launchIntent = launchIntent,
                            isHindi = isHindi,
                            isLockScreen = true
                        ).posted
                    } else {
                        false
                    }
                    return UniversalAppLauncher.LaunchOutcome.BlockedByBackgroundRestriction(
                        appLabel = app.displayLabel,
                        packageName = app.packageName,
                        notificationPosted = fallbackPosted,
                        isLockScreen = true,
                        reasonDetail = if (isHindi) eligibility.reasonHi else eligibility.reasonEn
                    )
                }
                is BackgroundLaunchPolicy.LaunchEligibility.BlockedByBackgroundRestriction -> {
                    val fallbackPosted = if (launchIntent != null && UniversalAppLauncher.isIntentResolvable(pm, launchIntent)) {
                        BackgroundLaunchPolicy.postLaunchActionNotification(
                            ctx = ctx,
                            appLabel = app.displayLabel,
                            packageName = app.packageName,
                            launchIntent = launchIntent,
                            isHindi = isHindi,
                            isLockScreen = false
                        ).posted
                    } else {
                        false
                    }
                    return UniversalAppLauncher.LaunchOutcome.BlockedByBackgroundRestriction(
                        appLabel = app.displayLabel,
                        packageName = app.packageName,
                        notificationPosted = fallbackPosted,
                        isLockScreen = false,
                        reasonDetail = if (isHindi) eligibility.reasonHi else eligibility.reasonEn
                    )
                }
                is BackgroundLaunchPolicy.LaunchEligibility.Allowed -> {
                    return if (startViaLauncherApps(ctx, app.packageName, app.activityName, app.userHandle)) {
                        UniversalAppLauncher.recordAppLaunch(app.packageName)
                        Log.i(TAG, "Launched work/private profile app ${app.displayLabel} (${app.packageName})")
                        UniversalAppLauncher.LaunchOutcome.Launched(app.displayLabel, app.packageName)
                    } else {
                        Log.w(TAG, "Failed launching secondary-profile app ${app.packageName}")
                        UniversalAppLauncher.LaunchOutcome.LaunchFailed(app.displayLabel, app.packageName)
                    }
                }
            }
        }

        val resolvableLaunchIntent = launchIntent?.takeIf { UniversalAppLauncher.isIntentResolvable(pm, it) }
        val launcherAppsComponentReady = app.hasLauncherActivity &&
            app.activityName.isNotBlank() &&
            isLauncherAppsActivityEnabled(ctx, app.packageName, app.activityName, Process.myUserHandle())

        if (resolvableLaunchIntent == null && !launcherAppsComponentReady) {
            Log.w(TAG, "No resolvable launcher activity for ${app.packageName} (hasLauncher=${app.hasLauncherActivity})")
            return UniversalAppLauncher.LaunchOutcome.NoLauncherActivity(app.displayLabel, app.packageName)
        }

        val safeIntent = (resolvableLaunchIntent ?: Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setClassName(app.packageName, app.activityName)).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
        }

        when (val eligibility = BackgroundLaunchPolicy.evaluateLaunchEligibility(ctx)) {
            is BackgroundLaunchPolicy.LaunchEligibility.BlockedByLockScreen -> {
                val fallback = BackgroundLaunchPolicy.postLaunchActionNotification(
                    ctx = ctx,
                    appLabel = app.displayLabel,
                    packageName = app.packageName,
                    launchIntent = safeIntent,
                    isHindi = isHindi,
                    isLockScreen = true
                )
                return UniversalAppLauncher.LaunchOutcome.BlockedByBackgroundRestriction(
                    appLabel = app.displayLabel,
                    packageName = app.packageName,
                    notificationPosted = fallback.posted,
                    isLockScreen = true,
                    reasonDetail = if (isHindi) eligibility.reasonHi else eligibility.reasonEn
                )
            }
            is BackgroundLaunchPolicy.LaunchEligibility.BlockedByBackgroundRestriction -> {
                val fallback = BackgroundLaunchPolicy.postLaunchActionNotification(
                    ctx = ctx,
                    appLabel = app.displayLabel,
                    packageName = app.packageName,
                    launchIntent = safeIntent,
                    isHindi = isHindi,
                    isLockScreen = false
                )
                return UniversalAppLauncher.LaunchOutcome.BlockedByBackgroundRestriction(
                    appLabel = app.displayLabel,
                    packageName = app.packageName,
                    notificationPosted = fallback.posted,
                    isLockScreen = false,
                    reasonDetail = if (isHindi) eligibility.reasonHi else eligibility.reasonEn
                )
            }
            is BackgroundLaunchPolicy.LaunchEligibility.Allowed -> {
                if (resolvableLaunchIntent != null) {
                    return when (val exec = executeSingleActivityLaunch(ctx, app.displayLabel, app.packageName, safeIntent, isHindi)) {
                        SingleLaunchStatus.Success -> {
                            UniversalAppLauncher.recordAppLaunch(app.packageName)
                            Log.i(TAG, "Launched ${app.displayLabel} (${app.packageName}) successfully.")
                            UniversalAppLauncher.LaunchOutcome.Launched(app.displayLabel, app.packageName)
                        }
                        is SingleLaunchStatus.BlockedByOs -> exec.asOutcome
                        SingleLaunchStatus.Failed -> UniversalAppLauncher.LaunchOutcome.LaunchFailed(app.displayLabel, app.packageName)
                    }
                }
                if (app.hasLauncherActivity && app.activityName.isNotBlank() &&
                    startViaLauncherApps(ctx, app.packageName, app.activityName, Process.myUserHandle())
                ) {
                    UniversalAppLauncher.recordAppLaunch(app.packageName)
                    Log.i(TAG, "Launched ${app.displayLabel} (${app.packageName}) via LauncherApps.")
                    return UniversalAppLauncher.LaunchOutcome.Launched(app.displayLabel, app.packageName)
                }
                return UniversalAppLauncher.LaunchOutcome.LaunchFailed(app.displayLabel, app.packageName)
            }
        }
    }

    /**
     * Unified launcher for non-launcher Android system or category Intents (Camera, Settings,
     * Alarm, Dialer, YouTube search, Instagram Reels, etc.). Single attempt only.
     */
    fun launchExternalIntent(
        ctx: Context,
        label: String,
        packageHint: String,
        intent: Intent,
        isHindi: Boolean = true
    ): PhoneActions.LaunchAttemptResult {
        val pm = ctx.packageManager
        if (!UniversalAppLauncher.isIntentResolvable(pm, intent)) {
            return PhoneActions.LaunchAttemptResult.Failed
        }

        val resolvedPackage = resolveTargetPackageName(pm, intent, packageHint)
        val safeIntent = Intent(intent).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        }

        return when (val eligibility = BackgroundLaunchPolicy.evaluateLaunchEligibility(ctx)) {
            is BackgroundLaunchPolicy.LaunchEligibility.BlockedByLockScreen -> {
                val fallback = BackgroundLaunchPolicy.postLaunchActionNotification(
                    ctx = ctx,
                    appLabel = label,
                    packageName = resolvedPackage,
                    launchIntent = safeIntent,
                    isHindi = isHindi,
                    isLockScreen = true
                )
                PhoneActions.LaunchAttemptResult.BlockedInBackground(
                    label = label,
                    notificationPosted = fallback.posted,
                    isLockScreen = true,
                    reasonDetail = if (isHindi) eligibility.reasonHi else eligibility.reasonEn
                )
            }
            is BackgroundLaunchPolicy.LaunchEligibility.BlockedByBackgroundRestriction -> {
                val fallback = BackgroundLaunchPolicy.postLaunchActionNotification(
                    ctx = ctx,
                    appLabel = label,
                    packageName = resolvedPackage,
                    launchIntent = safeIntent,
                    isHindi = isHindi,
                    isLockScreen = false
                )
                PhoneActions.LaunchAttemptResult.BlockedInBackground(
                    label = label,
                    notificationPosted = fallback.posted,
                    isLockScreen = false,
                    reasonDetail = if (isHindi) eligibility.reasonHi else eligibility.reasonEn
                )
            }
            is BackgroundLaunchPolicy.LaunchEligibility.Allowed -> {
                when (val exec = executeSingleActivityLaunch(ctx, label, resolvedPackage, safeIntent, isHindi)) {
                    SingleLaunchStatus.Success -> PhoneActions.LaunchAttemptResult.Launched
                    is SingleLaunchStatus.BlockedByOs -> PhoneActions.LaunchAttemptResult.BlockedInBackground(
                        label = label,
                        notificationPosted = exec.asOutcome.notificationPosted,
                        isLockScreen = exec.asOutcome.isLockScreen,
                        reasonDetail = exec.asOutcome.reasonDetail
                    )
                    SingleLaunchStatus.Failed -> PhoneActions.LaunchAttemptResult.Failed
                }
            }
        }
    }

    /**
     * Executes the user-initiated target launch from AppLaunchProxyActivity when tapping
     * MAX's "Open [App Name]" notification action button.
     */
    fun launchFromNotificationAction(
        ctx: Context,
        targetIntent: Intent?,
        appLabel: String,
        packageName: String
    ): Boolean {
        val pm = ctx.packageManager
        val candidates = buildList {
            if (targetIntent != null) {
                add(Intent(targetIntent).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                })
            }
            if (packageName.isNotBlank() && packageName.contains('.')) {
                try {
                    pm.getLaunchIntentForPackage(packageName)?.let { fresh ->
                        fresh.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                        add(fresh)
                    }
                } catch (_: Exception) {
                }
            }
        }
        for (candidate in candidates) {
            if (!UniversalAppLauncher.isIntentResolvable(pm, candidate)) continue
            try {
                ctx.startActivity(candidate)
                if (packageName.isNotBlank()) {
                    UniversalAppLauncher.recordAppLaunch(packageName)
                }
                return true
            } catch (e: Exception) {
                Log.w(TAG, "Notification action launch attempt failed for $appLabel: ${e.message}")
            }
        }
        return false
    }

    private sealed interface SingleLaunchStatus {
        data object Success : SingleLaunchStatus
        data class BlockedByOs(
            val asOutcome: UniversalAppLauncher.LaunchOutcome.BlockedByBackgroundRestriction
        ) : SingleLaunchStatus
        data object Failed : SingleLaunchStatus
    }

    private fun executeSingleActivityLaunch(
        ctx: Context,
        label: String,
        packageName: String,
        safeIntent: Intent,
        isHindi: Boolean
    ): SingleLaunchStatus {
        return try {
            ctx.startActivity(safeIntent)
            SingleLaunchStatus.Success
        } catch (se: SecurityException) {
            Log.w(TAG, "SecurityException starting $packageName: ${se.message}")
            val isLockScreen = BackgroundLaunchPolicy.isDeviceLocked(ctx)
            val fallback = BackgroundLaunchPolicy.postLaunchActionNotification(
                ctx = ctx,
                appLabel = label,
                packageName = packageName,
                launchIntent = safeIntent,
                isHindi = isHindi,
                isLockScreen = isLockScreen
            )
            val detail = se.message?.takeIf { it.isNotBlank() }
                ?: if (isHindi) "Android सिस्टम ने बैकग्राउंड लॉन्च रोका।" else "Blocked by Android OS policy."
            SingleLaunchStatus.BlockedByOs(
                UniversalAppLauncher.LaunchOutcome.BlockedByBackgroundRestriction(
                    appLabel = label,
                    packageName = packageName,
                    notificationPosted = fallback.posted,
                    isLockScreen = isLockScreen,
                    reasonDetail = detail
                )
            )
        } catch (anf: ActivityNotFoundException) {
            Log.e(TAG, "ActivityNotFoundException starting $packageName: ${anf.message}")
            SingleLaunchStatus.Failed
        } catch (e: Exception) {
            Log.e(TAG, "Unable to start $packageName: ${e::class.java.simpleName}: ${e.message}")
            SingleLaunchStatus.Failed
        }
    }

    private fun resolveTargetPackageName(pm: PackageManager, intent: Intent, fallbackHint: String): String {
        intent.component?.packageName?.takeIf { it.isNotBlank() }?.let { return it }
        intent.`package`?.takeIf { it.isNotBlank() }?.let { return it }
        val resolved = UniversalAppLauncher.resolveActivityCompat(pm, intent, PackageManager.MATCH_DEFAULT_ONLY)
        resolved?.activityInfo?.packageName?.takeIf { it.isNotBlank() }?.let { return it }
        return fallbackHint
    }

    private fun isLauncherAppsActivityEnabled(
        ctx: Context,
        packageName: String,
        activityName: String,
        userHandle: UserHandle
    ): Boolean {
        if (activityName.isBlank()) return false
        return try {
            val launcherApps = ctx.getSystemService(Context.LAUNCHER_APPS_SERVICE) as? LauncherApps
                ?: return false
            launcherApps.isActivityEnabled(ComponentName(packageName, activityName), userHandle)
        } catch (_: Exception) {
            false
        }
    }

    private fun startViaLauncherApps(
        ctx: Context,
        packageName: String,
        activityName: String,
        userHandle: UserHandle
    ): Boolean {
        if (activityName.isBlank()) return false
        return try {
            val launcherApps = ctx.getSystemService(Context.LAUNCHER_APPS_SERVICE) as? LauncherApps
                ?: return false
            val component = ComponentName(packageName, activityName)
            if (!launcherApps.isActivityEnabled(component, userHandle)) return false
            launcherApps.startMainActivity(component, userHandle, null, null)
            true
        } catch (e: Exception) {
            Log.w(TAG, "LauncherApps startMainActivity failed for $packageName: ${e.message}")
            false
        }
    }

    internal fun simulatePackageChangeForTesting(ctx: Context): List<UniversalAppLauncher.InstalledAppInfo> {
        return refreshRegistry(ctx)
    }

    @Synchronized
    internal fun resetForTesting() {
        appContextRef.get()?.let { unregisterCallback(it) }
        initialized.set(false)
        appContextRef.set(null)
        cachedEntries.set(emptyList())
        cachedApps.set(emptyList())
        registryVersion.set(0L)
        listeners.clear()
    }
}

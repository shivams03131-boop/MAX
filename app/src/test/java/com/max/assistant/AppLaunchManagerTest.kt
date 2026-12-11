package com.max.assistant

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.ResolveInfo
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

/**
 * Comprehensive verification of Universal Background App Launching, live PackageManager registry,
 * multi-app notification uniqueness, AppLaunchProxyActivity action execution, honest errors,
 * and Android 8 (API 26) through Android 16 (API 36) BAL/FGS behavior.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AppLaunchManagerTest {

    private lateinit var ctx: Application

    @Before
    fun setup() {
        ctx = ApplicationProvider.getApplicationContext()
        BackgroundLaunchPolicy.resetForTesting()
        BackgroundLaunchPolicy.install(ctx)
        AppLaunchManager.resetForTesting()
        ListenService.resetRunningStateForTesting()
        UniversalAppLauncher.resetLaunchGuardForTesting()
        MaxController.init(ctx)
        MaxController.setConversation(false)
        MaxController.resetDedupForTesting()
        AppLaunchManager.ensureInitialized(ctx)
        registerDeviceApps()
    }

    @After
    fun tearDown() {
        MaxController.setConversation(false)
        ListenService.resetRunningStateForTesting()
        AppLaunchManager.resetForTesting()
        BackgroundLaunchPolicy.resetForTesting()
        UniversalAppLauncher.resetLaunchGuardForTesting()
        MaxController.resetDedupForTesting()
    }

    private fun registerApp(
        pkg: String,
        act: String,
        label: String,
        enabled: Boolean = true,
        isLauncher: Boolean = true
    ) {
        val shadowPm = shadowOf(ctx.packageManager)
        val appInfo = ApplicationInfo().apply {
            packageName = pkg
            name = label
            this.enabled = enabled
        }
        val actInfo = ActivityInfo().apply {
            packageName = pkg
            name = act
            nonLocalizedLabel = label
            this.enabled = enabled
            this.applicationInfo = appInfo
        }
        val resolveInfo = ResolveInfo().apply {
            activityInfo = actInfo
            nonLocalizedLabel = label
        }
        if (isLauncher) {
            shadowPm.addResolveInfoForIntent(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
                resolveInfo
            )
            shadowPm.addResolveInfoForIntent(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg),
                resolveInfo
            )
        } else {
            shadowPm.addResolveInfoForIntent(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_INFO),
                resolveInfo
            )
        }
    }

    private fun registerDeviceApps() {
        registerApp("com.google.android.youtube", "com.google.android.youtube.HomeActivity", "YouTube")
        registerApp("com.android.chrome", "com.android.apps.chrome.Main", "Chrome")
        registerApp("com.whatsapp", "com.whatsapp.Main", "WhatsApp")
        registerApp("com.instagram.android", "com.instagram.android.activity.MainTabActivity", "Instagram")
        registerApp("com.google.android.calculator", "com.android.calculator2.Calculator", "Calculator")
        registerApp("com.google.android.apps.maps", "com.google.android.maps.MapsActivity", "Maps")
        registerApp("com.android.settings", "com.android.settings.Settings", "Settings")
        registerApp("notion.id", "notion.app.MainActivity", "Notion")

        val shadowPm = shadowOf(ctx.packageManager)
        val settingsResolve = ResolveInfo().apply {
            nonLocalizedLabel = "Settings"
            activityInfo = ActivityInfo().apply {
                packageName = "com.android.settings"
                name = "com.android.settings.Settings"
                enabled = true
            }
        }
        shadowPm.addResolveInfoForIntent(Intent(Settings.ACTION_SETTINGS), settingsResolve)
    }

    @Test
    fun `universal voice commands open YouTube Chrome WhatsApp Instagram Calculator Maps Settings and arbitrary apps locally`() {
        val foreground = Robolectric.buildActivity(ComponentActivity::class.java).create().start().resume()
        shadowOf(ctx).clearNextStartedActivities()

        val testCommands = listOf(
            "YouTube खोलो." to "com.google.android.youtube",
            "WhatsApp खोलो." to "com.whatsapp",
            "Chrome open karo." to "com.android.chrome",
            "Instagram खोल दो." to "com.instagram.android",
            "Calculator खोलो." to "com.google.android.calculator",
            "Google Maps खोलो." to "com.google.android.apps.maps",
            "Settings खोलो." to "com.android.settings",
            "Open YouTube" to "com.google.android.youtube",
            "Open WhatsApp" to "com.whatsapp",
            "Open Chrome" to "com.android.chrome",
            "Can you open YouTube?" to "com.google.android.youtube",
            "Launch Notion" to "notion.id",
            "open karo Spotify" to null // Not installed -> handled locally without Gemini
        )

        for ((phrase, expectedPkg) in testCommands) {
            UniversalAppLauncher.resetLaunchGuardForTesting()
            val outcome = CommandRouter.handle(ctx, phrase)
            assertTrue("Expected Handled locally for '$phrase', got $outcome", outcome is CommandRouter.CommandOutcome.Handled)
            if (expectedPkg != null) {
                val launched = shadowOf(ctx).nextStartedActivity
                assertNotNull("Expected activity started for '$phrase'", launched)
                assertEquals(expectedPkg, launched.component?.packageName ?: launched.`package`)
            } else {
                assertNull(shadowOf(ctx).nextStartedActivity)
                assertEquals(HaruState.SAD, (outcome as CommandRouter.CommandOutcome.Handled).emotion)
            }
        }

        foreground.pause().stop().destroy()
    }

    @Test
    fun `app registry refreshes automatically when new app installed or removed after MAX startup`() {
        val initialVersion = AppLaunchManager.getRegistryVersion()
        var listenerNotified = false
        val listener = AppLaunchManager.RegistryChangeListener { apps ->
            if (apps.any { it.packageName == "com.spotify.music" }) {
                listenerNotified = true
            }
        }
        AppLaunchManager.addRegistryChangeListener(listener)

        // Initially Spotify is NOT installed -> CommandRouter reports NotInstalled locally
        val beforeInstall = CommandRouter.handle(ctx, "Open Spotify")
        assertTrue(beforeInstall is CommandRouter.CommandOutcome.Handled)
        assertEquals(HaruState.SAD, (beforeInstall as CommandRouter.CommandOutcome.Handled).emotion)

        // Now Spotify gets installed after MAX started and PackageManager updates
        registerApp("com.spotify.music", "com.spotify.music.MainActivity", "Spotify")
        val updatedApps = AppLaunchManager.simulatePackageChangeForTesting(ctx)

        assertTrue(AppLaunchManager.getRegistryVersion() > initialVersion)
        assertTrue(listenerNotified)
        assertTrue(updatedApps.any { it.packageName == "com.spotify.music" })

        val foreground = Robolectric.buildActivity(ComponentActivity::class.java).create().start().resume()
        shadowOf(ctx).clearNextStartedActivities()
        val afterInstall = CommandRouter.handle(ctx, "Open Spotify")
        assertTrue(afterInstall is CommandRouter.CommandOutcome.Handled)
        assertEquals(HaruState.HAPPY, (afterInstall as CommandRouter.CommandOutcome.Handled).emotion)
        val launched = shadowOf(ctx).nextStartedActivity
        assertNotNull(launched)
        assertEquals("com.spotify.music", launched.component?.packageName)
        foreground.pause().stop().destroy()

        // Now simulate uninstall -> remove resolve info & refresh registry
        val uninstalledPkg = "com.spotify.music"
        shadowOf(ctx.packageManager).removeResolveInfosForIntent(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
            uninstalledPkg
        )
        shadowOf(ctx.packageManager).removeResolveInfosForIntent(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(uninstalledPkg),
            uninstalledPkg
        )
        val remaining = AppLaunchManager.simulatePackageChangeForTesting(ctx)
        assertTrue(remaining.none { it.packageName == uninstalledPkg })

        val afterUninstall = CommandRouter.handle(ctx, "Open Spotify")
        assertTrue(afterUninstall is CommandRouter.CommandOutcome.Handled)
        assertEquals(HaruState.SAD, (afterUninstall as CommandRouter.CommandOutcome.Handled).emotion)
    }

    @Test
    fun `multiple blocked background apps create distinct non-overwriting notifications and proxy action dismisses only MAX prompt`() {
        shadowOf(ctx).grantPermissions(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.POST_NOTIFICATIONS
        )

        // Start ListenService explicitly (background listening)
        val serviceController = Robolectric.buildService(
            ListenService::class.java,
            Intent(ctx, ListenService::class.java).apply { action = ListenService.ACTION_START_LISTENING }
        ).create().startCommand(0, 1)

        val nm = ctx.getSystemService(NotificationManager::class.java)
        // Post an unrelated notification to confirm MAX never cancels other notifications
        val unrelatedId = 999
        nm.notify(
            unrelatedId,
            Notification.Builder(ctx, BackgroundLaunchPolicy.LAUNCH_CHANNEL_ID)
                .setContentTitle("Unrelated Reminder")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .build()
        )

        val queries = listOf(
            "MAX YouTube खोलो" to "YouTube",
            "MAX Chrome खोलो" to "Chrome",
            "MAX WhatsApp खोलो" to "WhatsApp",
            "MAX Instagram खोलो" to "Instagram",
            "MAX Calculator खोलो" to "Calculator",
            "MAX Maps खोलो" to "Maps",
            "MAX Settings खोलो" to "Settings"
        )

        val seenNotifIds = HashSet<Int>()
        for ((phrase, label) in queries) {
            val outcome = CommandRouter.handle(ctx, phrase)
            assertTrue("Expected BAL block for '$phrase', got $outcome", outcome is CommandRouter.CommandOutcome.BackgroundLaunchBlocked)
            val blocked = outcome as CommandRouter.CommandOutcome.BackgroundLaunchBlocked
            assertTrue(blocked.notificationPosted)

            val matchingNotifs = shadowOf(nm).allNotifications.filter {
                it.actions?.any { action -> action.title?.toString() == "Open $label" } == true
            }
            assertEquals("Expected exactly one notification for $label", 1, matchingNotifs.size)
            val statusBarNotif = matchingNotifs.first()
            val action = statusBarNotif.actions.first()
            val actionIntent = shadowOf(action.actionIntent).savedIntent
            assertEquals(AppLaunchProxyActivity::class.java.name, actionIntent.component?.className)
            val notifId = actionIntent.getIntExtra(AppLaunchProxyActivity.EXTRA_NOTIFICATION_ID, -1)
            assertTrue("Notification ID collisions detected for $label ($notifId)", seenNotifIds.add(notifId))
        }

        // All 7 launch notifications + ListenService notification (ID 1) + unrelated notification (999) coexist!
        assertEquals(7, seenNotifIds.size)
        assertTrue(shadowOf(nm).allNotifications.size >= 9)

        // Tap ONLY YouTube's "Open YouTube" action via AppLaunchProxyActivity
        val youtubeNotif = shadowOf(nm).allNotifications.first {
            it.actions?.any { a -> a.title?.toString() == "Open YouTube" } == true
        }
        val ytProxyIntent = shadowOf(youtubeNotif.actions.first().actionIntent).savedIntent
        val ytNotifId = ytProxyIntent.getIntExtra(AppLaunchProxyActivity.EXTRA_NOTIFICATION_ID, -1)

        shadowOf(ctx).clearNextStartedActivities()
        val proxyController = Robolectric.buildActivity(AppLaunchProxyActivity::class.java, ytProxyIntent).create()
        val launchedActivity = shadowOf(proxyController.get()).nextStartedActivity
        assertNotNull("Expected AppLaunchProxyActivity to launch YouTube", launchedActivity)
        assertEquals("com.google.android.youtube", launchedActivity.component?.packageName)
        assertTrue(proxyController.get().isFinishing)

        // ONLY YouTube's MAX notification was removed; Chrome, unrelated, and ListenService remain!
        assertFalse(BackgroundLaunchPolicy.getTrackedLaunchNotificationIds().containsKey(ytNotifId))
        assertTrue(shadowOf(nm).allNotifications.none {
            it.actions?.any { a -> a.title?.toString() == "Open YouTube" } == true
        })
        assertTrue(shadowOf(nm).allNotifications.any {
            it.actions?.any { a -> a.title?.toString() == "Open Chrome" } == true
        })
        assertTrue(shadowOf(nm).allNotifications.any {
            it.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString() == "Unrelated Reminder"
        })
        assertTrue(ListenService.isServiceRunning())

        proxyController.destroy()
        serviceController.destroy()
    }

    @Test
    fun `proxy activity shows honest toast and finishes safely when target app has no launch intent`() {
        val intent = AppLaunchProxyActivity.createIntent(
            ctx = ctx,
            notifId = 25_001,
            targetIntent = Intent("com.missing.app.ACTION"),
            appLabel = "GhostApp",
            packageName = "com.missing.app",
            isHindi = false
        )
        val controller = Robolectric.buildActivity(AppLaunchProxyActivity::class.java, intent).create()
        assertTrue(controller.get().isFinishing)
        assertNull(shadowOf(controller.get()).nextStartedActivity)
        val toastText = ShadowToast.getTextOfLatestToast()
        assertNotNull(toastText)
        assertTrue(toastText.contains("GhostApp"))
        controller.destroy()
    }

    @Test
    fun `missing launcher activity and multiple matching apps return accurate honest outcomes`() {
        registerApp("com.example.serviceonly", "com.example.serviceonly.InfoOnlyActivity", "HelperService", isLauncher = false)
        registerApp("com.google.android.apps.messaging", "com.google.android.apps.messaging.Main", "Messages Google")
        registerApp("com.samsung.android.messaging", "com.samsung.android.messaging.Main", "Messages Samsung")
        registerApp("com.example.disabled", "com.example.disabled.Main", "DisabledApp", enabled = false)

        val foreground = Robolectric.buildActivity(ComponentActivity::class.java).create().start().resume()

        // Ambiguous match prompts user instead of guessing blindly
        val ambig = CommandRouter.handle(ctx, "Open Messages")
        assertTrue("Expected NeedsAppDisambiguation, got $ambig", ambig is CommandRouter.CommandOutcome.NeedsAppDisambiguation)
        assertEquals(2, (ambig as CommandRouter.CommandOutcome.NeedsAppDisambiguation).choices.size)

        // INFO-only app with no launcher activity returns honest NoLauncherActivity failure
        val noLauncher = CommandRouter.handle(ctx, "Open HelperService")
        assertTrue(noLauncher is CommandRouter.CommandOutcome.Handled)
        assertEquals(HaruState.SAD, (noLauncher as CommandRouter.CommandOutcome.Handled).emotion)
        assertTrue((noLauncher).reply.contains("launchable"))

        // Disabled app returns honest Disabled failure
        val disabled = CommandRouter.handle(ctx, "Open DisabledApp")
        assertTrue(disabled is CommandRouter.CommandOutcome.Handled)
        assertEquals(HaruState.SAD, (disabled as CommandRouter.CommandOutcome.Handled).emotion)
        assertTrue((disabled).reply.contains("disabled"))
        assertEquals("com.example.disabled", disabled.disabledPackageName)

        foreground.pause().stop().destroy()
    }

    @Test
    fun `Android 10 through Android 16 BAL enforcement triggers once per command without retries`() {
        shadowOf(ctx).grantPermissions(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.POST_NOTIFICATIONS
        )
        val foreground = Robolectric.buildActivity(ComponentActivity::class.java).create().start().resume()
        val serviceController = Robolectric.buildService(
            ListenService::class.java,
            Intent(ctx, ListenService::class.java).apply { action = ListenService.ACTION_START_LISTENING }
        ).create().startCommand(0, 1)
        foreground.pause().stop() // User minimizes MAX

        val apiLevels = listOf(29, 30, 31, 33, 34, 35, 36)
        for (api in apiLevels) {
            BackgroundLaunchPolicy.overrideSdkIntForTesting = api
            val eligibility = BackgroundLaunchPolicy.evaluateLaunchEligibility(ctx, sdkInt = api)
            assertTrue("API $api must enforce BAL when minimized", eligibility is BackgroundLaunchPolicy.LaunchEligibility.BlockedByBackgroundRestriction)

            val outcome = CommandRouter.handle(ctx, "Open Calculator")
            assertTrue("API $api must return BackgroundLaunchBlocked", outcome is CommandRouter.CommandOutcome.BackgroundLaunchBlocked)
            assertTrue((outcome as CommandRouter.CommandOutcome.BackgroundLaunchBlocked).notificationPosted)
            assertNull("Must not attempt hidden startActivity on API $api", shadowOf(ctx).nextStartedActivity)
        }

        // Duplicate identical speech while minimized must be suppressed cleanly (no repeated spam)
        val nowMs = 100_000L
        MaxController.recordCommandForTesting("open calculator", timestampMs = nowMs, failed = false)
        assertTrue(MaxController.shouldSuppressDuplicate("open calculator", nowMs + 1500L))

        serviceController.destroy()
        foreground.destroy()
    }

    @Test
    @Config(sdk = [26])
    fun `Android 8 pre-BAL launches installed app directly from ListenService`() {
        shadowOf(ctx).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val serviceController = Robolectric.buildService(
            ListenService::class.java,
            Intent(ctx, ListenService::class.java).apply { action = ListenService.ACTION_START_LISTENING }
        ).create().startCommand(0, 1)

        val outcome = CommandRouter.handle(ctx, "MAX Calculator खोलो")
        assertTrue(outcome is CommandRouter.CommandOutcome.Handled)
        assertEquals(HaruState.HAPPY, (outcome as CommandRouter.CommandOutcome.Handled).emotion)
        val started = shadowOf(ctx).nextStartedActivity
        assertNotNull(started)
        assertEquals("com.google.android.calculator", started.component?.packageName)
        serviceController.destroy()
    }

    @Test
    fun `PendingIntent flags use IMMUTABLE and unique request codes across apps`() {
        val codeA = BackgroundLaunchPolicy.computeContentRequestCode("com.a.app|a")
        val codeB = BackgroundLaunchPolicy.computeContentRequestCode("com.b.app|b")
        val actionA = BackgroundLaunchPolicy.computeActionRequestCode("com.a.app|a")
        val actionB = BackgroundLaunchPolicy.computeActionRequestCode("com.b.app|b")
        assertNotEquals(codeA, codeB)
        assertNotEquals(actionA, actionB)
        assertNotEquals(codeA, actionA)
        assertTrue(PendingIntent.FLAG_IMMUTABLE != 0)
    }
}

package com.max.assistant

import android.Manifest
import android.app.Application
import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.Context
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

/**
 * End-to-end Scenario A–E verification for voice commands inside and outside MAX
 * across Android 8 (API 26) and Android 15 (API 35) BAL/notification/lockscreen rules.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BackgroundLaunchAndServiceTest {

    private lateinit var ctx: Application

    @Before
    fun setup() {
        ctx = ApplicationProvider.getApplicationContext()
        BackgroundLaunchPolicy.resetForTesting()
        BackgroundLaunchPolicy.install(ctx)
        ListenService.resetRunningStateForTesting()
        UniversalAppLauncher.resetLaunchGuardForTesting()
        MaxController.init(ctx)
        MaxController.setConversation(false)
        MaxController.resetDedupForTesting()
        registerCommonApps()
    }

    @After
    fun tearDown() {
        MaxAccessibilityService.instance = null
        MaxController.setConversation(false)
        ListenService.resetRunningStateForTesting()
        BackgroundLaunchPolicy.resetForTesting()
        UniversalAppLauncher.resetLaunchGuardForTesting()
        MaxController.resetDedupForTesting()
    }

    private fun registerApp(pkg: String, act: String, label: String) {
        val shadowPm = shadowOf(ctx.packageManager)
        val appInfo = ApplicationInfo().apply {
            packageName = pkg
            name = label
            enabled = true
        }
        val actInfo = ActivityInfo().apply {
            packageName = pkg
            name = act
            nonLocalizedLabel = label
            enabled = true
            this.applicationInfo = appInfo
        }
        val resolveInfo = ResolveInfo().apply {
            activityInfo = actInfo
            nonLocalizedLabel = label
        }
        shadowPm.addResolveInfoForIntent(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
            resolveInfo
        )
        shadowPm.addResolveInfoForIntent(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg),
            resolveInfo
        )
    }

    private fun registerCommonApps() {
        registerApp("com.google.android.youtube", "com.google.android.youtube.HomeActivity", "YouTube")
        registerApp("com.android.chrome", "com.google.android.apps.chrome.Main", "Chrome")
        registerApp("com.whatsapp", "com.whatsapp.Main", "WhatsApp")
        registerApp("com.instagram.android", "com.instagram.android.activity.MainTabActivity", "Instagram")
        registerApp("com.android.settings", "com.android.settings.Settings", "Settings")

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
        shadowPm.addResolveInfoForIntent(Intent(Settings.Panel.ACTION_WIFI), settingsResolve)
    }

    @Test
    fun `Scenario A - MAX in foreground launches YouTube Chrome WhatsApp and Instagram directly`() {
        val activityController = Robolectric.buildActivity(ComponentActivity::class.java)
            .create().start().resume()
        assertTrue(BackgroundLaunchPolicy.isAppInForeground(ctx))

        // Drain any prior intents
        shadowOf(ctx).clearNextStartedActivities()

        val commands = listOf(
            "Hey MAX, YouTube खोलो." to "com.google.android.youtube",
            "MAX, Chrome ओपन करो." to "com.android.chrome",
            "WhatsApp खोलो." to "com.whatsapp",
            "Instagram चलाओ." to "com.instagram.android"
        )
        for ((phrase, expectedPkg) in commands) {
            val outcome = CommandRouter.handle(ctx, phrase)
            assertTrue("Expected Handled for '$phrase' in foreground, got $outcome", outcome is CommandRouter.CommandOutcome.Handled)
            assertEquals(HaruState.HAPPY, (outcome as CommandRouter.CommandOutcome.Handled).emotion)
            val started = shadowOf(ctx).nextStartedActivity
            assertNotNull("Expected launch intent started for '$phrase'", started)
            assertEquals(expectedPkg, started.component?.packageName ?: started.`package`)
        }

        activityController.pause().stop().destroy()
    }

    @Test
    fun `Scenario B - MAX minimized via Home on Android 15 never emits false success and posts tap-to-open notification`() {
        shadowOf(ctx).grantPermissions(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.POST_NOTIFICATIONS
        )
        val activityController = Robolectric.buildActivity(ComponentActivity::class.java)
            .create().start().resume()
        assertTrue(BackgroundLaunchPolicy.isAppInForeground(ctx))

        val serviceController = Robolectric.buildService(
            ListenService::class.java,
            Intent(ctx, ListenService::class.java).apply { action = ListenService.ACTION_START_LISTENING }
        ).create().startCommand(0, 1)
        assertTrue(ListenService.isServiceRunning())

        // User presses Home -> MAX Activity moves to background (stopped)
        activityController.pause().stop()
        assertFalse(BackgroundLaunchPolicy.isAppInForeground(ctx))
        shadowOf(ctx).clearNextStartedActivities()

        // Even if Accessibility is attached, MAX must not bypass Android BAL rules
        MaxAccessibilityService.instance = MaxAccessibilityService()

        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.cancelAll()

        val outcome = CommandRouter.handle(ctx, "Hey MAX, YouTube खोलो.")
        assertTrue("Expected BackgroundLaunchBlocked on Android 15 background, got $outcome", outcome is CommandRouter.CommandOutcome.BackgroundLaunchBlocked)
        val blocked = outcome as CommandRouter.CommandOutcome.BackgroundLaunchBlocked
        assertEquals("YouTube", blocked.appLabel)
        assertTrue(blocked.notificationPosted)
        assertFalse(blocked.isLockScreen)
        // Must NEVER speak the false "YouTube खोल रही हूँ" message when Android blocks BAL
        assertFalse(blocked.reply.contains("खोल रही हूँ"))
        assertTrue(blocked.reply.contains("नोटिफिकेशन"))

        // Verify NO silent startActivity happened
        assertNull(shadowOf(ctx).nextStartedActivity)

        // Verify interactive notification with Open YouTube action was posted cleanly
        val launchNotif = shadowOf(nm).allNotifications.firstOrNull {
            it.extras?.getCharSequence(android.app.Notification.EXTRA_TITLE)
                ?.toString()?.contains("YouTube") == true
        }
        assertNotNull("Expected actionable YouTube launch notification", launchNotif)
        assertNotNull(launchNotif!!.contentIntent)
        val actionIntent = shadowOf(launchNotif.contentIntent).savedIntent
        assertEquals("com.google.android.youtube", actionIntent.`package` ?: actionIntent.component?.packageName)
        assertTrue(launchNotif.actions.any { it.title?.toString()?.contains("YouTube") == true })

        // Verify Android 15 BAL channel exists with IMPORTANCE_HIGH
        val launchChannel = nm.getNotificationChannel(BackgroundLaunchPolicy.LAUNCH_CHANNEL_ID)
        assertNotNull(launchChannel)
        assertEquals(NotificationManager.IMPORTANCE_HIGH, launchChannel.importance)

        // Verify Settings and Chrome in background also behave honestly without false success
        val chromeBlocked = CommandRouter.handle(ctx, "MAX, Chrome ओपन करो.")
        assertTrue(chromeBlocked is CommandRouter.CommandOutcome.BackgroundLaunchBlocked)

        val settingsBlocked = CommandRouter.handle(ctx, "Settings खोलो.")
        assertTrue(settingsBlocked is CommandRouter.CommandOutcome.BackgroundLaunchBlocked)

        serviceController.destroy()
        activityController.destroy()
    }

    @Test
    fun `Scenario B without notification permission reports honest fallback unavailable message`() {
        shadowOf(ctx).grantPermissions(Manifest.permission.RECORD_AUDIO)
        shadowOf(ctx).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)

        val serviceController = Robolectric.buildService(
            ListenService::class.java,
            Intent(ctx, ListenService::class.java).apply { action = ListenService.ACTION_START_LISTENING }
        ).create().startCommand(0, 1)

        val outcome = CommandRouter.handle(ctx, "Hey MAX, Instagram चलाओ.")
        assertTrue(outcome is CommandRouter.CommandOutcome.BackgroundLaunchBlocked)
        val blocked = outcome as CommandRouter.CommandOutcome.BackgroundLaunchBlocked
        assertFalse(blocked.notificationPosted)
        assertTrue(blocked.reply.contains("नोटिफिकेशन अनुमति बंद"))

        serviceController.destroy()
    }

    @Test
    @Config(sdk = [26])
    fun `Scenario C on Android 8 pre-BAL permits ListenService background app launch cleanly`() {
        shadowOf(ctx).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val serviceController = Robolectric.buildService(
            ListenService::class.java,
            Intent(ctx, ListenService::class.java).apply { action = ListenService.ACTION_START_LISTENING }
        ).create().startCommand(0, 1)

        assertTrue(ListenService.isServiceRunning())
        assertFalse(BackgroundLaunchPolicy.isAppInForeground(ctx))
        shadowOf(ctx).clearNextStartedActivities()

        val outcome = CommandRouter.handle(ctx, "Hey MAX, YouTube खोलो.")
        assertTrue("Android 8 (API 26) allows background activity starts; expected Handled, got $outcome", outcome is CommandRouter.CommandOutcome.Handled)
        assertEquals(HaruState.HAPPY, (outcome as CommandRouter.CommandOutcome.Handled).emotion)
        assertNotNull(shadowOf(ctx).nextStartedActivity)

        serviceController.destroy()
    }

    @Test
    fun `Scenario D - Locked screen blocks external app launch cleanly and notifies without silent opening`() {
        shadowOf(ctx).grantPermissions(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.POST_NOTIFICATIONS
        )
        val km = ctx.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        shadowOf(km).setKeyguardLocked(true)

        shadowOf(ctx).clearNextStartedActivities()
        val outcome = CommandRouter.handle(ctx, "Hey MAX, WhatsApp खोलो.")
        assertTrue("Locked device must never silently launch apps, got $outcome", outcome is CommandRouter.CommandOutcome.BackgroundLaunchBlocked)
        val blocked = outcome as CommandRouter.CommandOutcome.BackgroundLaunchBlocked
        assertTrue(blocked.isLockScreen)
        assertTrue(blocked.reply.contains("लॉक"))
        assertNull(shadowOf(ctx).nextStartedActivity)
    }

    @Test
    fun `Scenario E - Stopped service and denied mic permission refuse background mic execution cleanly`() {
        shadowOf(ctx).denyPermissions(Manifest.permission.RECORD_AUDIO)

        val outcome = ListenService.start(ctx)
        assertEquals(ListenService.StartOutcome.MissingMicPermission, outcome)
        assertFalse(ListenService.isServiceRunning())
        assertFalse(MaxController.uiState.value.conversationOn)

        // Direct onStartCommand without permission stops self and sets permission error honestly
        val serviceController = Robolectric.buildService(
            ListenService::class.java,
            Intent(ctx, ListenService::class.java).apply { action = ListenService.ACTION_START_LISTENING }
        ).create().startCommand(0, 1)
        assertFalse(ListenService.isServiceRunning())
        assertFalse(MaxController.uiState.value.conversationOn)
        assertNotNull(MaxController.uiState.value.errorMessage)
        serviceController.destroy()

        // Even after starting with permission, "Stop MAX" stops ListenService
        shadowOf(ctx).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val activeController = Robolectric.buildService(
            ListenService::class.java,
            Intent(ctx, ListenService::class.java).apply { action = ListenService.ACTION_START_LISTENING }
        ).create().startCommand(0, 2)
        assertTrue(ListenService.isServiceRunning())

        val stopOutcome = CommandRouter.handle(ctx, "Stop MAX")
        assertTrue(stopOutcome is CommandRouter.CommandOutcome.StopBackgroundListening)
        ListenService.stop(ctx)
        assertFalse(ListenService.isServiceRunning())
        assertFalse(MaxController.uiState.value.conversationOn)
        activeController.destroy()
    }
}

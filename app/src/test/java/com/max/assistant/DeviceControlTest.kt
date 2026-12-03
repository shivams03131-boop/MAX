package com.max.assistant

import android.Manifest
import android.app.Application
import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Build
import android.provider.AlarmClock
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.max.assistant.ui.theme.MaxTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowCameraCharacteristics
import org.robolectric.shadows.ShadowCameraManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DeviceControlTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val ctx: Context
        get() = ApplicationProvider.getApplicationContext()

    @After
    fun tearDown() {
        UniversalAppLauncher.resetLaunchGuardForTesting()
        MaxController.setStateForTesting {
            it.copy(
                showDeviceControls = false,
                showInstalledApps = false,
                installedApps = emptyList(),
                installedAppsQuery = "",
                pendingDeviceAction = null,
                pendingDevicePermission = null
            )
        }
    }

    private fun registerResolvableAction(action: String) {
        val shadowPm = shadowOf(ctx.packageManager)
        val ri = ResolveInfo().apply {
            nonLocalizedLabel = "System"
            activityInfo = ActivityInfo().apply {
                packageName = "com.android.settings"
                name = "com.android.settings.Activity"
                enabled = true
            }
        }
        shadowPm.addResolveInfoForIntent(Intent(action), ri)
    }

    @Test
    fun `torch commands handle missing hardware honestly and toggle camera flash when present`() {
        // 1. No flash hardware -> never claim success
        val noFlash = CommandRouter.handle(ctx, "Hey MAX, torch on करो.")
        assertTrue(noFlash is CommandRouter.CommandOutcome.Handled)
        assertEquals(HaruState.SAD, (noFlash as CommandRouter.CommandOutcome.Handled).emotion)

        // 2. Camera with back flash registered -> toggle ON and OFF locally
        val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val shadowCm = Shadow.extract<ShadowCameraManager>(cm)
        val chars = ShadowCameraCharacteristics.newCameraCharacteristics()
        val shadowChars = Shadow.extract<ShadowCameraCharacteristics>(chars)
        shadowChars.set(CameraCharacteristics.FLASH_INFO_AVAILABLE, true)
        shadowChars.set(CameraCharacteristics.LENS_FACING, CameraCharacteristics.LENS_FACING_BACK)
        shadowCm.addCamera("0", chars)

        val onCommands = listOf("Hey MAX, torch on करो.", "टॉर्च चालू करो.")
        for (cmd in onCommands) {
            val res = CommandRouter.handle(ctx, cmd)
            assertTrue("Expected Handled for $cmd", res is CommandRouter.CommandOutcome.Handled)
            assertEquals(HaruState.HAPPY, (res as CommandRouter.CommandOutcome.Handled).emotion)
        }

        val offCommands = listOf("MAX, flashlight बंद करो.", "Flashlight off.")
        for (cmd in offCommands) {
            val res = CommandRouter.handle(ctx, cmd)
            assertTrue("Expected Handled for $cmd", res is CommandRouter.CommandOutcome.Handled)
            assertEquals(HaruState.IDLE, (res as CommandRouter.CommandOutcome.Handled).emotion)
        }
    }

    @Test
    fun `wifi commands respect Android 10 plus restrictions and open settings panel`() {
        registerResolvableAction(Settings.Panel.ACTION_WIFI)
        registerResolvableAction(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)
        registerResolvableAction(Settings.ACTION_WIFI_SETTINGS)

        for (cmd in listOf("Wi-Fi on करो.", "Wi-Fi बंद करो.", "Wi-Fi settings खोलो.")) {
            val res = CommandRouter.handle(ctx, cmd)
            assertTrue("Expected Handled for $cmd", res is CommandRouter.CommandOutcome.Handled)
            val started = shadowOf(ctx as Application).nextStartedActivity
            assertNotNull("Expected settings/panel intent for $cmd", started)
        }
    }

    @Test
    fun `wifi off on Android 8 to 9 requests confirmation before disconnecting`() {
        val res = DeviceCommandParser.tryHandle(
            ctx,
            "wi-fi बंद करो",
            isHindi = true,
            sdkInt = Build.VERSION_CODES.P
        )
        assertTrue(res is CommandRouter.CommandOutcome.NeedsDeviceConfirmation)
        assertEquals(
            DeviceCommandParser.ConfirmedActionType.DISABLE_WIFI_LEGACY,
            (res as CommandRouter.CommandOutcome.NeedsDeviceConfirmation).actionType
        )
    }

    @Test
    fun `hotspot commands open official hotspot and tethering settings honestly`() {
        registerResolvableAction("android.settings.TETHER_SETTINGS")
        registerResolvableAction(Settings.ACTION_WIRELESS_SETTINGS)

        for (cmd in listOf("Hotspot चालू करो.", "Hotspot बंद करो.", "Hotspot settings खोलो.")) {
            val res = CommandRouter.handle(ctx, cmd)
            assertTrue(res is CommandRouter.CommandOutcome.Handled)
            assertEquals(HaruState.IDLE, (res as CommandRouter.CommandOutcome.Handled).emotion)
            val started = shadowOf(ctx as Application).nextStartedActivity
            assertNotNull(started)
        }
    }

    @Test
    fun `bluetooth commands enforce BLUETOOTH_CONNECT on Android 12 plus and use supported system flows`() {
        registerResolvableAction(BluetoothAdapter.ACTION_REQUEST_ENABLE)
        registerResolvableAction(Settings.ACTION_BLUETOOTH_SETTINGS)

        // Ensure bluetooth manager exists in Robolectric; test both denied & granted states when adapter is present
        val hasBt = DeviceControlManager.isBluetoothSupported(ctx)
        if (hasBt) {
            shadowOf(ctx as Application).denyPermissions(Manifest.permission.BLUETOOTH_CONNECT)
            val needsPerm = CommandRouter.handle(ctx, "Bluetooth on करो.")
            assertTrue(needsPerm is CommandRouter.CommandOutcome.NeedsDevicePermission)
            assertEquals(
                DeviceControlManager.PermissionKind.BLUETOOTH_CONNECT,
                (needsPerm as CommandRouter.CommandOutcome.NeedsDevicePermission).permission
            )

            shadowOf(ctx as Application).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
            val reqEnable = CommandRouter.handle(ctx, "Bluetooth on करो.")
            assertTrue(reqEnable is CommandRouter.CommandOutcome.Handled)
            val intentOn = shadowOf(ctx as Application).nextStartedActivity
            assertNotNull(intentOn)

            val offRes = CommandRouter.handle(ctx, "Bluetooth off करो.")
            assertTrue(offRes is CommandRouter.CommandOutcome.Handled)
            val intentOff = shadowOf(ctx as Application).nextStartedActivity
            assertEquals(Settings.ACTION_BLUETOOTH_SETTINGS, intentOff?.action)
        }

        val settingsRes = CommandRouter.handle(ctx, "Bluetooth settings खोलो.")
        assertTrue(settingsRes is CommandRouter.CommandOutcome.Handled)
        assertEquals(
            Settings.ACTION_BLUETOOTH_SETTINGS,
            shadowOf(ctx as Application).nextStartedActivity?.action
        )
    }

    @Test
    fun `volume commands adjust and set exact percentages across Media and Ringtone streams`() {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val mediaMax = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(10)
        am.setStreamVolume(AudioManager.STREAM_MUSIC, mediaMax / 2, 0)

        val raiseRes = CommandRouter.handle(ctx, "Volume बढ़ाओ.")
        assertTrue(raiseRes is CommandRouter.CommandOutcome.Handled)

        val lowerRes = CommandRouter.handle(ctx, "Volume कम करो.")
        assertTrue(lowerRes is CommandRouter.CommandOutcome.Handled)

        val pctRes = CommandRouter.handle(ctx, "Media volume 50% करो.")
        assertTrue(pctRes is CommandRouter.CommandOutcome.Handled)
        val newMediaVol = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        val expectedIndex = kotlin.math.round(mediaMax * 0.5f).toInt().coerceIn(0, mediaMax)
        assertEquals(expectedIndex, newMediaVol)
        val expectedPct = kotlin.math.round((newMediaVol.toFloat() / mediaMax.toFloat()) * 100f).toInt()
        assertTrue(
            "Expected reply to contain $expectedPct% but was ${(pctRes as CommandRouter.CommandOutcome.Handled).reply}",
            pctRes.reply.contains("$expectedPct%")
        )

        val ringRes = CommandRouter.handle(ctx, "Ringtone volume बढ़ाओ.")
        assertTrue(ringRes is CommandRouter.CommandOutcome.Handled)

        val muteRes = CommandRouter.handle(ctx, "Volume mute करो.")
        assertTrue(muteRes is CommandRouter.CommandOutcome.Handled)
    }

    @Test
    fun `brightness commands require WRITE_SETTINGS permission and open Auto brightness settings`() {
        registerResolvableAction(Settings.ACTION_DISPLAY_SETTINGS)

        val deniedRes = CommandRouter.handle(ctx, "Brightness 50% करो.")
        assertTrue(
            "Expected NeedsDevicePermission(WRITE_SETTINGS) when canWrite=false, got $deniedRes",
            deniedRes is CommandRouter.CommandOutcome.NeedsDevicePermission ||
                DeviceControlManager.hasWriteSettingsPermission(ctx)
        )

        val autoRes = CommandRouter.handle(ctx, "Auto brightness settings खोलो.")
        assertTrue(autoRes is CommandRouter.CommandOutcome.Handled)
        assertEquals(
            Settings.ACTION_DISPLAY_SETTINGS,
            shadowOf(ctx as Application).nextStartedActivity?.action
        )
    }

    @Test
    fun `battery network device info timers and all system settings route locally without Gemini`() {
        // Sticky battery broadcast
        val batteryIntent = Intent(Intent.ACTION_BATTERY_CHANGED).apply {
            putExtra(BatteryManager.EXTRA_LEVEL, 82)
            putExtra(BatteryManager.EXTRA_SCALE, 100)
            putExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_CHARGING)
            putExtra(BatteryManager.EXTRA_PLUGGED, BatteryManager.BATTERY_PLUGGED_AC)
            putExtra(BatteryManager.EXTRA_TEMPERATURE, 315)
        }
        ctx.sendStickyBroadcast(batteryIntent)

        val batRes = CommandRouter.handle(ctx, "Battery percentage बताओ")
        assertTrue(batRes is CommandRouter.CommandOutcome.Handled)
        assertTrue((batRes as CommandRouter.CommandOutcome.Handled).reply.contains("82%"))

        val netRes = CommandRouter.handle(ctx, "Current network status")
        assertTrue(netRes is CommandRouter.CommandOutcome.Handled)

        val infoRes = CommandRouter.handle(ctx, "Device information")
        assertTrue(infoRes is CommandRouter.CommandOutcome.Handled)
        assertTrue((infoRes as CommandRouter.CommandOutcome.Handled).reply.contains("Android"))

        registerResolvableAction(AlarmClock.ACTION_SET_TIMER)
        val timerRes = CommandRouter.handle(ctx, "5 मिनट का टाइमर लगाओ")
        assertTrue(timerRes is CommandRouter.CommandOutcome.Handled)
        val timerIntent = shadowOf(ctx as Application).nextStartedActivity
        assertEquals(AlarmClock.ACTION_SET_TIMER, timerIntent?.action)
        assertEquals(300, timerIntent?.getIntExtra(AlarmClock.EXTRA_LENGTH, 0))

        val settingsCommands = listOf(
            "Open Display Settings." to Settings.ACTION_DISPLAY_SETTINGS,
            "Open Sound Settings." to Settings.ACTION_SOUND_SETTINGS,
            "Open Battery Settings." to Intent.ACTION_POWER_USAGE_SUMMARY,
            "Open App Settings." to Settings.ACTION_APPLICATION_SETTINGS,
            "Open Storage Settings." to Settings.ACTION_INTERNAL_STORAGE_SETTINGS,
            "Open Date and Time Settings." to Settings.ACTION_DATE_SETTINGS,
            "Open Language Settings." to Settings.ACTION_LOCALE_SETTINGS,
            "Open Accessibility Settings." to Settings.ACTION_ACCESSIBILITY_SETTINGS,
            "Open Location Settings." to Settings.ACTION_LOCATION_SOURCE_SETTINGS,
            "Open Security Settings." to Settings.ACTION_SECURITY_SETTINGS,
            "Airplane mode on करो" to Settings.ACTION_AIRPLANE_MODE_SETTINGS
        )
        for ((phrase, expectedAction) in settingsCommands) {
            registerResolvableAction(expectedAction)
            val out = CommandRouter.handle(ctx, phrase)
            assertTrue("Expected local Handled for '$phrase'", out is CommandRouter.CommandOutcome.Handled)
            assertNotNull("Expected settings activity launched for '$phrase'", shadowOf(ctx as Application).nextStartedActivity)
        }
    }

    @Test
    fun `MaxScreen opens and closes DeviceControlScreen with all status and slider sections`() {
        MaxController.init(composeRule.activity)
        composeRule.setContent {
            MaxTheme {
                MaxScreen(useLive2D = false)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("device_controls_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("device_control_screen").assertIsDisplayed()
        composeRule.onNodeWithTag("dc_battery_card").assertIsDisplayed()
        composeRule.onNodeWithTag("dc_torch_tile").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("dc_wifi_tile").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("dc_bluetooth_tile").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("dc_hotspot_tile").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("dc_dnd_tile").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("dc_sliders_card").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("dc_permissions_card").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("device_control_back_button").performClick()
        composeRule.waitForIdle()
        assertFalse(MaxController.uiState.value.showDeviceControls)
    }
}

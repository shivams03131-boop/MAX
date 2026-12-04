package com.max.assistant

import android.Manifest
import android.app.Application
import android.app.Notification
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.speech.SpeechRecognizer
import androidx.activity.ComponentActivity
import androidx.test.core.app.ApplicationProvider
import java.time.Duration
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
import org.robolectric.shadows.ShadowPowerManager

/**
 * Comprehensive verification of MAX permanent background listening, SpeechListener lifecycle,
 * timeout/error recovery, notification Stop/Retry actions, and Android 8–16 FGS/BAL policy rules.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26, 28, 29, 30, 31, 33, 34, 35])
class Android8To16BackgroundVoiceTest {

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
    }

    @After
    fun tearDown() {
        MaxController.setConversation(false)
        ListenService.resetRunningStateForTesting()
        BackgroundLaunchPolicy.resetForTesting()
        UniversalAppLauncher.resetLaunchGuardForTesting()
        MaxController.resetDedupForTesting()
    }

    @Test
    fun `prohibited background start on Android 12 to 16 refuses ListenService without crash`() {
        shadowOf(ctx).grantPermissions(Manifest.permission.RECORD_AUDIO)

        // No visible Activity exists in this process -> prohibited on Android 12–16
        assertFalse(BackgroundLaunchPolicy.canStartMicrophoneForegroundService(ctx, sdkInt = 31))
        assertFalse(BackgroundLaunchPolicy.canStartMicrophoneForegroundService(ctx, sdkInt = 36))

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val outcome = ListenService.start(ctx, sdkInt = Build.VERSION.SDK_INT)
            assertTrue(
                "Expected Restricted outcome on API ${Build.VERSION.SDK_INT}, got $outcome",
                outcome is ListenService.StartOutcome.Restricted
            )
            assertFalse(ListenService.isServiceRunning())
        }

        // Also after MAX was open and minimized via Home -> prohibited on Android 12–16
        val activity = Robolectric.buildActivity(ComponentActivity::class.java)
            .create().start().resume()
        assertTrue(BackgroundLaunchPolicy.isAppInForeground(ctx))
        activity.pause().stop()
        assertFalse(BackgroundLaunchPolicy.isAppInForeground(ctx))
        assertFalse(BackgroundLaunchPolicy.canStartMicrophoneForegroundService(ctx, sdkInt = 35))
        assertFalse(BackgroundLaunchPolicy.canStartMicrophoneForegroundService(ctx, sdkInt = 36))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            assertTrue(ListenService.start(ctx) is ListenService.StartOutcome.Restricted)
            assertFalse(ListenService.isServiceRunning())
        }
        activity.destroy()
    }

    @Test
    fun `explicit user start while MAX is visible succeeds across all Android versions and survives Home minimize`() {
        shadowOf(ctx).grantPermissions(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.POST_NOTIFICATIONS
        )
        val activity = Robolectric.buildActivity(ComponentActivity::class.java)
            .create().start().resume()
        assertTrue(BackgroundLaunchPolicy.isAppInForeground(ctx))
        assertTrue(BackgroundLaunchPolicy.canStartMicrophoneForegroundService(ctx, sdkInt = 36))

        val startOutcome = ListenService.start(ctx)
        assertEquals(ListenService.StartOutcome.Started, startOutcome)

        val serviceController = Robolectric.buildService(
            ListenService::class.java,
            Intent(ctx, ListenService::class.java).apply { action = ListenService.ACTION_START_LISTENING }
        ).create().startCommand(0, 1)

        assertTrue(ListenService.isServiceRunning())
        assertTrue(MaxController.uiState.value.conversationOn)

        val notification = ListenService.buildNotification(ctx, ListenService.currentSubtitle(ctx))
        assertTrue(notification.flags and Notification.FLAG_ONGOING_EVENT != 0)
        assertNotNull(notification.contentIntent)
        val actions = notification.actions.orEmpty()
        assertTrue(actions.any { it.title?.toString() == ctx.getString(R.string.notification_action_stop) })

        // User presses Home -> MAX moves to background -> ListenService stays alive + notification remains
        activity.pause().stop()
        MaxController.onAppVisibilityChanged(inForeground = false, ctx = ctx)
        assertFalse(BackgroundLaunchPolicy.isAppInForeground(ctx))
        assertTrue(ListenService.isServiceRunning())
        assertTrue(MaxController.uiState.value.conversationOn)

        // Switching back to MAX foreground re-syncs without stopping or duplicating service
        activity.start().resume()
        MaxController.onAppVisibilityChanged(inForeground = true, ctx = ctx)
        assertEquals(ListenService.StartOutcome.AlreadyRunning, ListenService.start(ctx))
        assertTrue(ListenService.isServiceRunning())

        // Tapping Stop Listening stops immediately
        serviceController.withIntent(
            Intent(ctx, ListenService::class.java).apply { action = ListenService.ACTION_STOP_LISTENING }
        ).startCommand(0, 2)
        assertFalse(ListenService.isServiceRunning())
        assertFalse(MaxController.uiState.value.conversationOn)

        serviceController.destroy()
        activity.destroy()
    }

    @Test
    fun `ListenService null intent and API 34-35 onTimeout stop capture and release wake lock`() {
        shadowOf(ctx).grantPermissions(Manifest.permission.RECORD_AUDIO)

        // Null intent delivered directly by system must never start capture implicitly
        val nullService = Robolectric.buildService(ListenService::class.java).create().get()
        nullService.onStartCommand(null, 0, 1)
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(ListenService.isServiceRunning())
        assertFalse(MaxController.uiState.value.conversationOn)

        // Active session stopped by onTimeout / stop
        val activeController = Robolectric.buildService(
            ListenService::class.java,
            Intent(ctx, ListenService::class.java).apply { action = ListenService.ACTION_START_LISTENING }
        ).create().startCommand(0, 2)
        val service = activeController.get()
        assertTrue(ListenService.isServiceRunning())
        assertTrue(MaxController.uiState.value.conversationOn)

        val wakeLockBeforeStop = ShadowPowerManager.getLatestWakeLock()
        assertNotNull(wakeLockBeforeStop)
        assertTrue(wakeLockBeforeStop!!.isHeld)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            service.onTimeout(2, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            service.onTimeout(2)
        } else {
            activeController.withIntent(
                Intent(ctx, ListenService::class.java).apply { action = ListenService.ACTION_STOP_LISTENING }
            ).startCommand(0, 3)
        }

        assertFalse(ListenService.isServiceRunning())
        assertFalse(MaxController.uiState.value.conversationOn)
        assertFalse(wakeLockBeforeStop.isHeld)
        activeController.destroy()
    }

    @Test
    fun `repeated transient contention when switched to YouTube or Chrome recovers automatically`() {
        shadowOf(ctx).grantPermissions(Manifest.permission.RECORD_AUDIO)
        MaxController.setConversation(true)

        val busyError = SpeechListener.mapSpeechError(SpeechRecognizer.ERROR_RECOGNIZER_BUSY, isHindi = false)
        val audioError = SpeechListener.mapSpeechError(SpeechRecognizer.ERROR_AUDIO, isHindi = true)
        val disconnectedError = SpeechListener.mapSpeechError(
            SpeechListener.ERROR_SERVER_DISCONNECTED_COMPAT,
            isHindi = true
        )
        assertTrue(busyError.isRetryable)
        assertTrue(audioError.isRetryable)
        assertTrue(disconnectedError.isNetworkError)

        repeat(MaxController.MAX_REAL_ERROR_RETRIES + 2) { idx ->
            val err = when (idx % 3) {
                0 -> busyError
                1 -> audioError
                else -> disconnectedError
            }
            MaxController.handleSpeechErrorInfo(err)
        }
        assertTrue(MaxController.uiState.value.conversationOn)
        assertTrue(MaxController.uiState.value.canRetrySpeech)
        assertNotNull(MaxController.uiState.value.errorMessage)

        val notifWithError = ListenService.buildNotification(ctx, ListenService.currentSubtitle(ctx))
        assertTrue(
            notifWithError.actions.orEmpty().any { it.title?.toString() == ctx.getString(R.string.btn_retry) }
        )

        val noMatchSilence = SpeechListener.mapSpeechError(SpeechRecognizer.ERROR_NO_MATCH, isHindi = false)
        MaxController.handleSpeechErrorInfo(noMatchSilence)
        assertEquals(0, MaxController.consecutiveSpeechErrors)
        assertNull(MaxController.uiState.value.errorMessage)
        assertTrue(MaxController.uiState.value.conversationOn)
    }

    @Test
    fun `SpeechListener recovers partial transcript without onBeginningOfSpeech, rejects stale callbacks, and runs watchdog`() {
        shadowOf(ctx).grantPermissions(Manifest.permission.RECORD_AUDIO)

        val shadowPm = shadowOf(ctx.packageManager)
        val serviceInfo = ServiceInfo().apply {
            packageName = "com.test.recognition"
            name = "TestRecognitionService"
            enabled = true
        }
        val resolveInfo = android.content.pm.ResolveInfo().apply {
            this.serviceInfo = serviceInfo
        }
        shadowPm.addResolveInfoForIntent(
            Intent("android.speech.RecognitionService"),
            resolveInfo
        )

        val finals = mutableListOf<String>()
        val errors = mutableListOf<SpeechListener.SpeechErrorInfo>()
        val listener = SpeechListener(
            initialContext = ctx,
            onFinal = { finals.add(it) },
            onErrorInfo = { errors.add(it) }
        )

        // Session 1: partial speech arrives WITHOUT onBeginningOfSpeech, then ERROR_NO_MATCH fires -> recovered!
        listener.start()
        assertTrue(listener.isCurrentlyListening())
        val firstSessionListener = listener.currentListenerForTesting
        assertNotNull(firstSessionListener)

        // Duplicate non-forced start must not overwrite session 1
        listener.start(forceRestart = false)
        assertTrue(firstSessionListener === listener.currentListenerForTesting)

        firstSessionListener!!.onReadyForSpeech(Bundle())
        firstSessionListener.onPartialResults(Bundle().apply {
            putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf("Hey MAX YouTube खोलो"))
        })
        firstSessionListener.onError(SpeechRecognizer.ERROR_NO_MATCH)
        assertEquals(listOf("Hey MAX YouTube खोलो"), finals)
        assertFalse(listener.isCurrentlyListening())

        // Session 2: stale callback from session 1 must be completely ignored
        listener.start()
        val secondSessionListener = listener.currentListenerForTesting
        assertTrue(secondSessionListener !== firstSessionListener)
        firstSessionListener.onError(SpeechRecognizer.ERROR_AUDIO)
        assertTrue(listener.isCurrentlyListening())
        assertTrue(errors.isEmpty())

        // Advance main looper past 22s watchdog -> hangs recover cleanly instead of getting stuck forever
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(23))
        assertFalse(listener.isCurrentlyListening())
        assertEquals(1, errors.size)
        assertTrue(errors.first().isSilenceTimeout)

        // Verify n-best selection favors wake-word hypothesis & compat error classification
        val wakeNBest = Bundle().apply {
            putStringArrayList(
                SpeechRecognizer.RESULTS_RECOGNITION,
                arrayListOf("hey mac", "Hey MAX YouTube खोलो")
            )
        }
        assertEquals("Hey MAX YouTube खोलो", SpeechListener.selectBestHypothesis(wakeNBest))
        assertTrue(SpeechListener.mapSpeechError(SpeechListener.ERROR_TOO_MANY_REQUESTS_COMPAT, false).suggestedBackoffMs >= 8000L)
        assertTrue(SpeechListener.mapSpeechError(SpeechListener.ERROR_LANGUAGE_UNAVAILABLE_COMPAT, true).isServiceUnavailable)

        listener.stop()
    }

    @Test
    @Config(sdk = [35])
    fun `manifest declares targetSdk 36 compliance, microphone FGS type, and wake lock permission`() {
        val pkgInfo = ctx.packageManager.getPackageInfo(
            ctx.packageName,
            PackageManager.GET_PERMISSIONS or PackageManager.GET_SERVICES
        )
        assertEquals(36, pkgInfo.applicationInfo!!.targetSdkVersion)
        assertEquals(26, pkgInfo.applicationInfo!!.minSdkVersion)

        val requested = pkgInfo.requestedPermissions.orEmpty().toSet()
        assertTrue(requested.contains(Manifest.permission.RECORD_AUDIO))
        assertTrue(requested.contains(Manifest.permission.FOREGROUND_SERVICE))
        assertTrue(requested.contains(Manifest.permission.FOREGROUND_SERVICE_MICROPHONE))
        assertTrue(requested.contains(Manifest.permission.POST_NOTIFICATIONS))
        assertTrue(requested.contains(Manifest.permission.WAKE_LOCK))

        val listenSvcInfo = pkgInfo.services?.firstOrNull { it.name.endsWith("ListenService") }
        assertNotNull(listenSvcInfo)
        assertEquals(
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
            listenSvcInfo!!.foregroundServiceType
        )
        assertFalse(listenSvcInfo.exported)
    }
}

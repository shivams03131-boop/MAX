package com.max.assistant

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import android.speech.SpeechRecognizer
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26, 35])
class BackgroundVoiceAndWakeWordTest {

    private lateinit var ctx: Application

    @Before
    fun setup() {
        ctx = ApplicationProvider.getApplicationContext()
        ListenService.resetRunningStateForTesting()
        MaxController.init(ctx)
        MaxController.setConversation(false)
    }

    @After
    fun tearDown() {
        MaxController.setConversation(false)
        ListenService.resetRunningStateForTesting()
    }

    @Test
    fun `ListenService refuses to start without RECORD_AUDIO permission`() {
        shadowOf(ctx).denyPermissions(Manifest.permission.RECORD_AUDIO)

        val outcome = ListenService.start(ctx)
        assertEquals(ListenService.StartOutcome.MissingMicPermission, outcome)
        assertFalse(ListenService.isServiceRunning())
        assertFalse(MaxController.uiState.value.conversationOn)
    }

    @Test
    fun `ListenService notification includes content intent and Stop Listening action`() {
        val notification = ListenService.buildNotification(
            ctx,
            ctx.getString(R.string.notification_listening_wake_subtitle)
        )
        assertNotNull(notification.contentIntent)
        assertTrue(notification.flags and android.app.Notification.FLAG_ONGOING_EVENT != 0)
        val actions = notification.actions
        assertNotNull(actions)
        assertTrue(actions.any { it.title.toString() == ctx.getString(R.string.notification_action_stop) })

        val nm = ctx.getSystemService(NotificationManager::class.java)
        assertNotNull(nm.getNotificationChannel(ListenService.CHANNEL_ID))
    }

    @Test
    fun `ListenService lifecycle handles start, duplicate start guard, and ACTION_STOP_LISTENING`() {
        shadowOf(ctx).grantPermissions(Manifest.permission.RECORD_AUDIO)

        val controller = Robolectric.buildService(
            ListenService::class.java,
            Intent(ctx, ListenService::class.java).apply { action = ListenService.ACTION_START_LISTENING }
        ).create().startCommand(0, 1)

        assertTrue(ListenService.isServiceRunning())
        assertTrue(MaxController.uiState.value.conversationOn)

        // Starting again while active must not start a duplicate instance
        val duplicateOutcome = ListenService.start(ctx)
        assertEquals(ListenService.StartOutcome.AlreadyRunning, duplicateOutcome)

        // Tapping notification "Stop Listening" shuts down cleanly
        val stopIntent = Intent(ctx, ListenService::class.java).apply {
            action = ListenService.ACTION_STOP_LISTENING
        }
        controller.withIntent(stopIntent).startCommand(0, 2)
        assertFalse(ListenService.isServiceRunning())
        assertFalse(MaxController.uiState.value.conversationOn)
    }

    @Test
    fun `Silence cycles do not kill Always-Listen mode while permission error stops it immediately`() {
        shadowOf(ctx).grantPermissions(Manifest.permission.RECORD_AUDIO)
        MaxController.setConversation(true)

        val noMatch = SpeechListener.mapSpeechError(SpeechRecognizer.ERROR_NO_MATCH, isHindi = true)
        val timeout = SpeechListener.mapSpeechError(SpeechRecognizer.ERROR_SPEECH_TIMEOUT, isHindi = false)
        assertTrue(noMatch.isSilenceTimeout)
        assertTrue(timeout.isSilenceTimeout)

        // Simulate 12 consecutive quiet listening windows
        repeat(6) {
            MaxController.handleSpeechErrorInfo(noMatch)
            MaxController.handleSpeechErrorInfo(timeout)
        }
        assertEquals(0, MaxController.consecutiveSpeechErrors)
        assertTrue(MaxController.uiState.value.conversationOn)

        // Simulate real error (network) backoff increment
        val netErr = SpeechListener.mapSpeechError(SpeechRecognizer.ERROR_NETWORK, isHindi = false)
        MaxController.handleSpeechErrorInfo(netErr)
        assertEquals(1, MaxController.consecutiveSpeechErrors)
        assertTrue(MaxController.uiState.value.conversationOn)

        // Permission loss must disable listening immediately
        val permErr = SpeechListener.mapSpeechError(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS, isHindi = true)
        MaxController.handleSpeechErrorInfo(permErr)
        assertFalse(MaxController.uiState.value.conversationOn)
    }

    @Test
    fun `Wake word detector accurately distinguishes Hey MAX, Hello MAX, Stop MAX, and unrelated speech`() {
        // Greet-only wake phrases open listening window
        assertEquals(
            MaxController.WakeAction.WAKE_AND_LISTEN,
            MaxController.detectWakeUtterance("Hey MAX").action
        )
        assertEquals(
            MaxController.WakeAction.WAKE_AND_LISTEN,
            MaxController.detectWakeUtterance("Hello MAX").action
        )
        assertEquals(
            MaxController.WakeAction.WAKE_AND_LISTEN,
            MaxController.detectWakeUtterance("हे मैक्स").action
        )
        assertEquals(
            MaxController.WakeAction.WAKE_AND_LISTEN,
            MaxController.detectWakeUtterance("हेलो मैक्स").action
        )

        // Direct command with wake word extracts inner command
        val cmdWake = MaxController.detectWakeUtterance("Hey MAX, Rahul को कॉल करो")
        assertEquals(MaxController.WakeAction.WAKE_WITH_COMMAND, cmdWake.action)
        assertEquals("Rahul को कॉल करो", cmdWake.commandText)

        // Stop MAX stops listening immediately
        assertEquals(
            MaxController.WakeAction.STOP_LISTENING,
            MaxController.detectWakeUtterance("Stop MAX").action
        )
        assertEquals(
            MaxController.WakeAction.STOP_LISTENING,
            MaxController.detectWakeUtterance("स्टॉप मैक्स").action
        )
        val stopOutcome = CommandRouter.handle(ctx, "Stop MAX")
        assertTrue(stopOutcome is CommandRouter.CommandOutcome.StopBackgroundListening)

        // Unrelated speech & partial substring "maximum" must NOT wake MAX
        assertEquals(
            MaxController.WakeAction.NONE,
            MaxController.detectWakeUtterance("Set maximum volume now").action
        )
        assertEquals(
            MaxController.WakeAction.NONE,
            MaxController.detectWakeUtterance("How is the weather outside").action
        )
    }
}

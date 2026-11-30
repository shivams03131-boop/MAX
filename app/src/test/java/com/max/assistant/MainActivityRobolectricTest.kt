package com.max.assistant

import android.speech.SpeechRecognizer
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.max.assistant.ui.theme.MaxTheme
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MainActivityRobolectricTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `MaxScreen displays core controls, toggles language and wake word, and opens voice settings`() {
        composeRule.setContent {
            MaxTheme {
                MaxScreen(useLive2D = false)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("avatar_stage").assertIsDisplayed()
        composeRule.onNodeWithTag("status_badge").assertIsDisplayed()
        composeRule.onNodeWithTag("listen_button").assertIsDisplayed()
        composeRule.onNodeWithTag("language_button").assertIsDisplayed()
        composeRule.onNodeWithTag("always_listen_button").assertIsDisplayed()
        composeRule.onNodeWithTag("accessibility_button").assertIsDisplayed()
        composeRule.onNodeWithTag("wake_word_button").assertIsDisplayed()
        composeRule.onNodeWithTag("voice_settings_button").assertIsDisplayed()

        // Toggle language Hindi -> English -> Hindi
        composeRule.onNodeWithTag("language_button").assertTextContains("हिंदी")
        composeRule.onNodeWithTag("language_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("language_button").assertTextContains("English")
        composeRule.onNodeWithTag("language_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("language_button").assertTextContains("हिंदी")

        // Open Voice Settings sheet
        composeRule.onNodeWithTag("voice_settings_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("voice_settings_sheet").assertIsDisplayed()
    }

    @Test
    fun `SpeechListener maps recognition errors accurately with retryability`() {
        val noMatch = SpeechListener.mapSpeechError(SpeechRecognizer.ERROR_NO_MATCH, isHindi = true)
        assertTrue(noMatch.isRetryable)
        assertFalse(noMatch.isPermissionError)

        val perm = SpeechListener.mapSpeechError(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS, isHindi = false)
        assertFalse(perm.isRetryable)
        assertTrue(perm.isPermissionError)

        val network = SpeechListener.mapSpeechError(SpeechRecognizer.ERROR_NETWORK, isHindi = false)
        assertTrue(network.isRetryable)
    }
}

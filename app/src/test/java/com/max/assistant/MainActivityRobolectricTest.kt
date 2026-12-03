package com.max.assistant

import android.speech.SpeechRecognizer
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.max.assistant.ui.theme.MaxTheme
import org.junit.After
import org.junit.Assert.assertEquals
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

    @After
    fun tearDown() {
        UniversalAppLauncher.resetLaunchGuardForTesting()
        MaxController.setStateForTesting {
            it.copy(
                conversationOn = false,
                showDeviceControls = false,
                showInstalledApps = false,
                showAvatarPackSheet = false,
                previewNewCharacter = false,
                installedApps = emptyList(),
                installedAppsQuery = "",
                pendingContacts = emptyList(),
                pendingCall = null,
                pendingComment = null,
                pendingAppChoices = emptyList(),
                pendingDeviceAction = null,
                pendingDevicePermission = null
            )
        }
    }

    @Test
    fun `MaxScreen displays core controls, toggles language and wake word, and opens voice settings`() {
        composeRule.setContent {
            MaxTheme {
                MaxScreen(useLive2D = false)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("avatar_stage").assertIsDisplayed()
        composeRule.onNodeWithTag("max_fullbody_artwork_stage").assertIsDisplayed()
        composeRule.onNodeWithTag("status_badge").assertIsDisplayed()
        composeRule.onNodeWithTag("listen_button").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("language_button").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("always_listen_button").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("accessibility_button").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("wake_word_button").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("voice_settings_button").performScrollTo().assertIsDisplayed()

        // Toggle language Hindi -> English -> Hindi
        composeRule.onNodeWithTag("language_button").performScrollTo().assertTextContains("हिंदी")
        composeRule.onNodeWithTag("language_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("language_button").assertTextContains("English")
        composeRule.onNodeWithTag("language_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("language_button").assertTextContains("हिंदी")

        // Open Voice Settings sheet
        composeRule.onNodeWithTag("voice_settings_button").performScrollTo().performClick()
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

    @Test
    fun `MaxScreen renders background status, contact disambiguation, call dial confirmation, and comment preview cards`() {
        MaxController.init(composeRule.activity)
        MaxController.setStateForTesting {
            it.copy(
                conversationOn = true,
                wakeWordOn = true,
                pendingContacts = listOf(
                    PhoneActions.ContactCandidate("Rahul Office", "9876543210"),
                    PhoneActions.ContactCandidate("Rahul Home", "9123456789")
                ),
                pendingCall = MaxController.PendingCall("Ananya", "9988776655", canDirectCall = true),
                pendingComment = MaxController.PendingSocialComment(
                    platform = "YouTube",
                    draftText = "Great video, very helpful explanation!",
                    topicHint = "helpful",
                    isHindi = false
                )
            )
        }

        composeRule.setContent {
            MaxTheme {
                MaxScreen(useLive2D = false)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("bg_listening_badge").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("pending_contacts_card").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("contact_choice_button_0").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("call_confirm_card").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("confirm_dial_button").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("confirm_direct_call_button").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("pending_comment_card").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("comment_draft_input").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("confirm_post_comment_button").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("regenerate_comment_button").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("cancel_comment_button").performScrollTo().assertIsDisplayed()

        // Selecting contact disambiguation moves it into pendingCall & clears pendingContacts
        composeRule.onNodeWithTag("contact_choice_button_1").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(MaxController.uiState.value.pendingContacts.isEmpty())
        assertTrue(MaxController.uiState.value.pendingCall?.displayName == "Rahul Home")
    }

    @Test
    fun `MaxScreen shows searchable InstalledAppsSheet and launches selected app`() {
        MaxController.init(composeRule.activity)
        val apps = listOf(
            UniversalAppLauncher.InstalledAppInfo("com.spotify.music", "MainActivity", "Spotify"),
            UniversalAppLauncher.InstalledAppInfo("com.google.android.calculator", "Calculator", "Calculator"),
            UniversalAppLauncher.InstalledAppInfo("com.facebook.katana", "LoginActivity", "Facebook")
        )
        MaxController.setStateForTesting {
            it.copy(
                showInstalledApps = true,
                installedApps = apps,
                installedAppsQuery = ""
            )
        }

        composeRule.setContent {
            MaxTheme {
                MaxScreen(useLive2D = false)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("installed_apps_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("installed_apps_search").assertIsDisplayed()
        composeRule.onNodeWithTag("installed_apps_list").assertIsDisplayed()
        composeRule.onNodeWithTag("installed_app_row_0").assertIsDisplayed()

        // Filter down to Spotify and verify search narrows row 0 to Spotify
        composeRule.onNodeWithTag("installed_apps_search").performTextInput("Spotify")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("installed_app_row_0").assertTextContains("Spotify")

        // Close button dismisses the sheet
        composeRule.onNodeWithTag("installed_apps_close_button").performClick()
        composeRule.waitForIdle()
        assertFalse(MaxController.uiState.value.showInstalledApps)
    }

    @Test
    fun `MaxScreen opens AvatarPackSheet displaying original character artwork and toggles preview mode`() {
        MaxController.init(composeRule.activity)
        composeRule.setContent {
            MaxTheme {
                MaxScreen(useLive2D = false)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("avatar_pack_info_button").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("avatar_pack_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("avatar_preview_mode_switch").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("avatar_concept_portrait_image").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("avatar_concept_sheet_image").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("avatar_preview_mode_switch").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(MaxController.uiState.value.previewNewCharacter)

        composeRule.onNodeWithTag("avatar_pack_close_button").performClick()
        composeRule.waitForIdle()
        assertFalse(MaxController.uiState.value.showAvatarPackSheet)
    }
}

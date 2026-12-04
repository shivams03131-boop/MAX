package com.max.assistant

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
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
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NavigationAndGuardianTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @After
    fun tearDown() {
        val ctx = composeRule.activity
        ctx.getSharedPreferences(MaxPreferenceStore.PREFS_NAME, Context.MODE_PRIVATE)
            .edit().clear().commit()
        File(ctx.filesDir, "max_memories.json").delete()
        File(ctx.filesDir, "backups").deleteRecursively()
        MaxController.setStateForTesting {
            it.copy(
                conversationOn = false,
                showDeviceControls = false,
                showInstalledApps = false,
                showAvatarPackSheet = false,
                showPersonalityRgbSheet = false,
                personalization = AssistantPersonalization()
            )
        }
    }

    @Test
    fun `Bottom navigation switches between Home, Studios, Guardian, Settings and opens studio screens`() {
        MaxController.init(composeRule.activity)
        composeRule.setContent {
            MaxTheme {
                MaxScreen(useLive2D = false)
            }
        }
        composeRule.waitForIdle()

        // Home is visible initially along with bottom navigation
        composeRule.onNodeWithTag("main_bottom_nav").assertIsDisplayed()
        composeRule.onNodeWithTag("avatar_stage").assertIsDisplayed()

        // Navigate to Studios tab -> open Mind -> add safe memory -> go back
        composeRule.onNodeWithTag("nav_tab_STUDIOS").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("studios_hub_screen").assertIsDisplayed()

        composeRule.onNodeWithTag("hub_card_mind").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("mind_screen").assertIsDisplayed()

        composeRule.onNodeWithTag("mind_new_memory_input").performTextInput("Prefer dark amber theme")
        composeRule.onNodeWithTag("mind_save_memory_button").performClick()
        composeRule.waitForIdle()
        assertEquals(1, MaxMindStore.loadMemories(composeRule.activity).size)

        composeRule.onNodeWithTag("mind_back").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("studios_hub_screen").assertIsDisplayed()

        // Open Backup & Restore -> create snapshot -> verify listed -> go back
        composeRule.onNodeWithTag("hub_card_backup").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("backup_screen").assertIsDisplayed()
        composeRule.onNodeWithTag("backup_create_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(BackupRestoreManager.listBackups(composeRule.activity).isNotEmpty())
        composeRule.onNodeWithTag("backup_back").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Navigate to Guardian tab and inspect Voice Guardian, Watchman, and Automation subtabs
        composeRule.onNodeWithTag("nav_tab_GUARDIAN").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("guardian_hub_screen").assertIsDisplayed()
        composeRule.onNodeWithTag("voice_guardian_emergency_stop").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertFalse(MaxController.uiState.value.conversationOn)

        composeRule.onNodeWithTag("guardian_tab_WATCHMAN").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("watchman_applock_switch").assertIsDisplayed()

        composeRule.onNodeWithTag("guardian_tab_AUTOMATION").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("automation_start_timer_button").assertIsDisplayed()

        // Navigate to Settings tab and switch CharacterStyle + BackgroundTheme
        composeRule.onNodeWithTag("nav_tab_SETTINGS").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_screen").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_char_GOLDEN_AMBER").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_bg_TWILIGHT_GARDEN").performScrollTo().performClick()
        composeRule.waitForIdle()

        val savedPrefs = MaxPreferenceStore(composeRule.activity).loadPersonalization()
        assertEquals(CharacterStyle.GOLDEN_AMBER, savedPrefs.characterStyle)
        assertEquals(BackgroundTheme.TWILIGHT_GARDEN, savedPrefs.backgroundTheme)
    }
}

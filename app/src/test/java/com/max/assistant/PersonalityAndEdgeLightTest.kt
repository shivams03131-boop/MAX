package com.max.assistant

import android.content.Context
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
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PersonalityAndEdgeLightTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var ctx: Context

    @Before
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        ctx.getSharedPreferences(MaxPreferenceStore.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @After
    fun tearDown() {
        ctx.getSharedPreferences(MaxPreferenceStore.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        MaxController.setStateForTesting {
            it.copy(
                haruState = HaruState.IDLE,
                personalityMode = PersonalityMode.SWEET_AND_CARING,
                rgbSettings = RgbEdgeSettings(),
                showPersonalityRgbSheet = false
            )
        }
    }

    @Test
    fun `three personality modes preserve core identity safety and distinct tone instructions`() {
        val prompts = PersonalityMode.entries.associateWith { GeminiBrain.buildSystemPrompt(it) }
        prompts.values.forEach { prompt ->
            assertTrue(prompt.contains("You are MAX"))
            assertTrue(prompt.contains("Hindi"))
            assertTrue(prompt.contains("Hinglish"))
            assertTrue(prompt.contains("English"))
            assertTrue(prompt.contains("never claim to be a human or romantic partner"))
        }
        assertTrue(prompts[PersonalityMode.SWEET_AND_CARING]!!.contains("WITHOUT any romantic partner roleplay"))
        assertTrue(prompts[PersonalityMode.CALM_AND_SUPPORTIVE]!!.contains("serene, patient"))
        assertTrue(prompts[PersonalityMode.BEST_FRIEND]!!.contains("best friend"))
        assertNotEquals(prompts[PersonalityMode.SWEET_AND_CARING], prompts[PersonalityMode.BEST_FRIEND])
    }

    @Test
    fun `MaxPreferenceStore persists personality mode and sanitized RGB edge settings`() {
        val store = MaxPreferenceStore(ctx)
        assertEquals(PersonalityMode.SWEET_AND_CARING, store.loadPersonalityMode())
        assertTrue(store.loadRgbSettings().enabled)
        assertEquals(RgbEdgeTheme.RAINBOW, store.loadRgbSettings().theme)

        store.savePersonalityMode(PersonalityMode.BEST_FRIEND)
        val saved = store.saveRgbSettings(
            RgbEdgeSettings(
                enabled = false,
                theme = RgbEdgeTheme.CYAN,
                speed = 99f,
                brightness = 0.01f,
                thicknessDp = 50f
            )
        )

        assertEquals(RgbEdgeSettings.MAX_SPEED, saved.speed, 0.001f)
        assertEquals(RgbEdgeSettings.MIN_BRIGHTNESS, saved.brightness, 0.001f)
        assertEquals(RgbEdgeSettings.MAX_THICKNESS_DP, saved.thicknessDp, 0.001f)

        val reloadedStore = MaxPreferenceStore(ctx)
        assertEquals(PersonalityMode.BEST_FRIEND, reloadedStore.loadPersonalityMode())
        val reloadedRgb = reloadedStore.loadRgbSettings()
        assertFalse(reloadedRgb.enabled)
        assertEquals(RgbEdgeTheme.CYAN, reloadedRgb.theme)
        assertEquals(RgbEdgeSettings.MAX_SPEED, reloadedRgb.speed, 0.001f)
    }

    @Test
    fun `computeEdgeLightMode maps assistant activity and toggle into expected animation modes`() {
        assertEquals(EdgeLightMotionMode.OFF, computeEdgeLightMode(enabled = false, isUiActive = true, haruState = HaruState.LISTENING))
        assertEquals(EdgeLightMotionMode.OFF, computeEdgeLightMode(enabled = true, isUiActive = false, haruState = HaruState.SPEAKING))
        assertEquals(EdgeLightMotionMode.OFF, computeEdgeLightMode(enabled = true, isUiActive = true, haruState = HaruState.ERROR))
        assertEquals(EdgeLightMotionMode.LISTENING, computeEdgeLightMode(enabled = true, isUiActive = true, haruState = HaruState.LISTENING))
        assertEquals(EdgeLightMotionMode.SPEAKING, computeEdgeLightMode(enabled = true, isUiActive = true, haruState = HaruState.SPEAKING))
        assertEquals(EdgeLightMotionMode.IDLE, computeEdgeLightMode(enabled = true, isUiActive = true, haruState = HaruState.IDLE))
    }

    @Test
    fun `MaxScreen lets user select personalities, preview, customize RGB themes, and toggle edge overlay`() {
        MaxController.init(composeRule.activity)
        composeRule.setContent {
            MaxTheme {
                MaxScreen(useLive2D = false)
            }
        }
        composeRule.waitForIdle()

        // RGB Edge Light overlay is visible by default when enabled
        composeRule.onNodeWithTag("rgb_edge_lighting_overlay").assertExists()

        // Open Personality & RGB sheet from AvatarStage pill
        composeRule.onNodeWithTag("personality_rgb_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("personality_rgb_sheet").assertIsDisplayed()

        // Verify all 3 personality cards exist & switch to Best Friend
        composeRule.onNodeWithTag("personality_card_SWEET_AND_CARING").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("personality_card_CALM_AND_SUPPORTIVE").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("personality_card_BEST_FRIEND").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(PersonalityMode.BEST_FRIEND, MaxController.uiState.value.personalityMode)

        // Verify RGB preview strip, theme chips, sliders, and switch
        composeRule.onNodeWithTag("rgb_preview_strip").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("rgb_theme_PURPLE").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(RgbEdgeTheme.PURPLE, MaxController.uiState.value.rgbSettings.theme)

        composeRule.onNodeWithTag("rgb_theme_CYAN").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(RgbEdgeTheme.CYAN, MaxController.uiState.value.rgbSettings.theme)

        composeRule.onNodeWithTag("rgb_speed_slider").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("rgb_brightness_slider").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("rgb_thickness_slider").performScrollTo().assertIsDisplayed()

        // Toggle RGB OFF
        composeRule.onNodeWithTag("rgb_enable_switch").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertFalse(MaxController.uiState.value.rgbSettings.enabled)

        // Close sheet
        composeRule.onNodeWithTag("personality_rgb_done_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertFalse(MaxController.uiState.value.showPersonalityRgbSheet)

        // Verify persistence across new MaxPreferenceStore read
        val persisted = MaxPreferenceStore(composeRule.activity)
        assertEquals(PersonalityMode.BEST_FRIEND, persisted.loadPersonalityMode())
        assertEquals(RgbEdgeTheme.CYAN, persisted.loadRgbSettings().theme)
        assertFalse(persisted.loadRgbSettings().enabled)
    }
}

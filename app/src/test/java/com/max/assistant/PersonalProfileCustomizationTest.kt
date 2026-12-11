package com.max.assistant

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import com.max.assistant.ui.theme.MaxTheme
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PersonalProfileCustomizationTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var ctx: Context

    @Before
    fun setUp() {
        ctx = composeRule.activity
        UserIdentityStore.clearAllMemory(ctx)
        MaxPreferenceStore(ctx).clearUserProfileSnapshot()
        MaxController.resetDedupForTesting()
        MaxController.init(ctx)
        MaxController.clearAllUserMemory(ctx)
    }

    @After
    fun tearDown() {
        UserIdentityStore.clearAllMemory(ctx)
        MaxPreferenceStore(ctx).clearUserProfileSnapshot()
        MaxController.resetDedupForTesting()
        MaxController.setStateForTesting {
            it.copy(
                conversationOn = false,
                pendingIdentityConfirmation = null,
                userIdentity = UserIdentityStore.UserIdentityProfile(),
                reply = "",
                heard = ""
            )
        }
    }

    @Test
    fun `1_settings_personal_profile_save_edit_and_reset_sync_storage_and_prefs`() {
        composeRule.setContent {
            MaxTheme {
                MaxScreen(useLive2D = false)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("nav_tab_SETTINGS").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_identity_card").assertIsDisplayed()

        // Fill My Name, select SONA preset, fill Nickname, and Save Profile
        composeRule.onNodeWithTag("identity_full_name_input").performScrollTo().performTextInput("Shivam")
        composeRule.onNodeWithTag("assistant_preset_SONA").performScrollTo().performClick()
        composeRule.onNodeWithTag("identity_nickname_input").performScrollTo().performTextInput("Shivu")
        composeRule.onNodeWithTag("identity_save_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Summary card shows after saving
        composeRule.onNodeWithTag("identity_saved_summary").performScrollTo().assertIsDisplayed()

        val saved = UserIdentityStore.loadProfile(ctx)
        assertEquals("Shivam", saved.fullName)
        assertEquals("SONA", saved.resolvedAssistantName())
        assertEquals("Shivu", saved.nickname)

        val prefsSnap = MaxPreferenceStore(ctx).loadUserProfileSnapshot()
        assertNotNull(prefsSnap)
        assertEquals("SONA", prefsSnap!!.assistantName)
        assertEquals("Shivam", prefsSnap.fullName)
        assertEquals("Shivu", prefsSnap.nickname)

        // Tap Edit, customize assistant name to Aria, save again
        composeRule.onNodeWithTag("identity_edit_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("assistant_name_input").performScrollTo().performTextClearance()
        composeRule.onNodeWithTag("assistant_name_input").performTextInput("Aria")
        composeRule.onNodeWithTag("identity_save_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertEquals("Aria", UserIdentityStore.loadProfile(ctx).resolvedAssistantName())
        assertEquals("Aria", MaxPreferenceStore(ctx).loadAssistantName())

        // Tap Reset and verify default MAX + cleared user names
        composeRule.onNodeWithTag("identity_reset_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        val afterReset = UserIdentityStore.loadProfile(ctx)
        assertEquals("", afterReset.fullName)
        assertEquals("", afterReset.nickname)
        assertEquals("MAX", afterReset.resolvedAssistantName())
        assertEquals("MAX", MaxPreferenceStore(ctx).loadAssistantName())
    }

    @Test
    fun `2_personalized_greeting_and_identity_queries_reflect_custom_assistant_name`() {
        val profile = (UserIdentityStore.saveProfile(
            ctx,
            UserIdentityStore.UserIdentityProfile(
                fullName = "Shivam",
                preferredName = "Shivam",
                nickname = "Shivu",
                assistantName = "SONA",
                languagePreference = UserIdentityStore.LanguagePreference.HINGLISH,
                addressMode = UserIdentityStore.AddressMode.PREFERRED_NAME,
                confirmedName = true
            )
        ) as UserIdentityStore.SaveOutcome.Saved).data
        MaxController.refreshUserIdentityState(ctx)

        val hiGreeting = MaxController.buildPersonalizedGreeting(
            PersonalityMode.SWEET_AND_CARING,
            profile,
            isHindi = true
        )
        assertTrue(hiGreeting.contains("Shivam"))
        assertTrue(hiGreeting.contains("SONA"))
        assertTrue(hiGreeting.contains("सकती हूँ"))

        val enGreeting = MaxController.buildPersonalizedGreeting(
            PersonalityMode.SWEET_AND_CARING,
            profile,
            isHindi = false
        )
        assertTrue(enGreeting.contains("Shivam"))
        assertTrue(enGreeting.contains("SONA"))

        val askEn = CommandRouter.handle(ctx, "What is your name?") as CommandRouter.CommandOutcome.Handled
        assertTrue(askEn.reply.contains("SONA"))
        assertTrue(askEn.reply.contains("Shivam"))

        val askHi = CommandRouter.handle(ctx, "तुम्हारा नाम क्या है?") as CommandRouter.CommandOutcome.Handled
        assertTrue(askHi.reply.contains("SONA"))
        assertTrue(askHi.reply.contains("असिस्टेंट हूँ"))
    }

    @Test
    fun `3_custom_assistant_wake_stop_and_voice_rename_confirmation`() {
        // Rename assistant via voice -> confirmation gated
        MaxController.handleVoiceCommandForTesting("Call yourself SONA")
        val pending = MaxController.uiState.value.pendingIdentityConfirmation
        assertNotNull(pending)
        assertEquals(IdentityVoiceCommandParser.PendingIdentityKind.SET_ASSISTANT_NAME, pending!!.kind)
        assertEquals("SONA", pending.targetName)
        assertEquals("MAX", UserIdentityStore.loadProfile(ctx).resolvedAssistantName())

        MaxController.handleVoiceCommandForTesting("Yes")
        assertNull(MaxController.uiState.value.pendingIdentityConfirmation)
        assertEquals("SONA", UserIdentityStore.loadProfile(ctx).resolvedAssistantName())
        assertEquals("SONA", MaxController.uiState.value.userIdentity.resolvedAssistantName())

        // Wake phrase stripping works with custom assistant name
        val stripped = CommandRouter.stripLeadingWakePhrase("Hey SONA, What is my name?", "SONA")
        assertEquals("What is my name?", stripped)

        // Stop phrase recognizes custom assistant name
        assertTrue(CommandRouter.isStopVoiceCommand("Stop SONA", "SONA"))
        assertTrue(CommandRouter.isStopVoiceCommand("SONA stop", "SONA"))
    }

    @Test
    fun `4_gemini_system_prompt_injects_custom_assistant_and_user_profile`() = runBlocking {
        val saved = (UserIdentityStore.saveProfile(
            ctx,
            UserIdentityStore.UserIdentityProfile(
                fullName = "Shivam",
                preferredName = "Shivam",
                nickname = "Shivu",
                assistantName = "JARVIS",
                languagePreference = UserIdentityStore.LanguagePreference.HINGLISH,
                addressMode = UserIdentityStore.AddressMode.PREFERRED_NAME,
                confirmedName = true
            )
        ) as UserIdentityStore.SaveOutcome.Saved).data

        val systemPrompt = GeminiBrain.buildSystemPrompt(
            personalityMode = PersonalityMode.BEST_FRIEND,
            assistantName = saved.resolvedAssistantName(),
            userIdentity = saved
        )
        assertTrue(systemPrompt.contains("You are JARVIS"))
        assertTrue(systemPrompt.contains("girl AI assistant"))
        assertTrue(systemPrompt.contains("कर रही हूँ"))
        assertTrue(systemPrompt.contains("Preferred way to address user: Shivam"))
        assertTrue(systemPrompt.contains("User's Nickname: Shivu"))
        assertTrue(systemPrompt.contains("without repeating their name in every sentence"))

        var capturedPrompt = ""
        val brain = GeminiBrain(
            context = ctx,
            requestExecutor = { _, _, _, prompt, _ ->
                capturedPrompt = prompt
                "Hello Shivam! Main JARVIS hoon, bataiye kya kaam hai?"
            }
        )
        val result = brain.ask("Mera schedule batao")
        assertTrue(result is GeminiBrain.Result.Success)
        assertTrue(capturedPrompt.contains("Preferred way to address user: Shivam"))
    }

    @Test
    fun `5_female_voice_and_hinglish_detection_preserved_with_custom_assistant`() {
        assertTrue(
            MaxVoice.shouldUseHindiVoice(
                "Hello Shivam! मैं SONA हूँ, आज मैं आपकी क्या मदद कर सकती हूँ?",
                MaxVoice.VoiceLanguagePref.AUTO
            )
        )
        assertTrue(
            MaxVoice.shouldUseHindiVoice(
                "Main SONA hoon, aapki kya madad kar sakti hoon?",
                MaxVoice.VoiceLanguagePref.AUTO
            )
        )
        assertFalse(
            MaxVoice.shouldUseHindiVoice(
                "Hello Shivam! I am SONA, how can I help you?",
                MaxVoice.VoiceLanguagePref.AUTO
            )
        )

        val maleVoice = MaxVoice.VoiceCandidate("hi-in-x-hid-local", "hi-IN", false)
        val femaleVoice = MaxVoice.VoiceCandidate("hi-in-x-hia-female-local", "hi-IN", false)
        val picked = MaxVoice.selectVoiceForLanguage(listOf(maleVoice, femaleVoice), languageCode = "hi")
        assertEquals(femaleVoice.name, picked.selected?.name)
        assertTrue(picked.status.isVerifiedFemale)
    }

    @Test
    fun `6_web_profile_sync_bridge_and_dashboard_two_way_sync`() {
        var syncedMsg = ""
        val bridge = WebProfileSyncManager.WebProfileBridge(ctx) { _, msg ->
            syncedMsg = msg
        }

        val payload = JSONObject()
            .put("syncSource", "web_dashboard")
            .put(
                "identityProfile",
                JSONObject()
                    .put("fullName", "Shivam Verma")
                    .put("preferredName", "Shivam")
                    .put("nickname", "Shivu")
                    .put("assistantName", "SONA")
                    .put("languagePreference", "HINGLISH")
                    .put("addressMode", "PREFERRED_NAME")
            )

        val saveResponse = JSONObject(bridge.saveProfileFromWeb(payload.toString()))
        assertTrue(saveResponse.getBoolean("ok"))

        val loaded = UserIdentityStore.loadProfile(ctx)
        assertEquals("Shivam Verma", loaded.fullName)
        assertEquals("Shivu", loaded.nickname)
        assertEquals("SONA", loaded.resolvedAssistantName())
        assertEquals("SONA", MaxPreferenceStore(ctx).loadAssistantName())

        val html = WebProfileSyncManager.buildWebDashboardHtml(ctx)
        assertTrue(html.contains("SONA"))
        assertTrue(html.contains("Shivam Verma"))

        // Sensitive secret injection from Web Dashboard must be blocked cleanly
        val badPayload = JSONObject()
            .put("identityProfile", JSONObject().put("fullName", "api_key=AIzaSySecret1234567890"))
        val badRes = JSONObject(bridge.saveProfileFromWeb(badPayload.toString()))
        assertFalse(badRes.getBoolean("ok"))

        // Reset from Web Dashboard restores default MAX
        val resetRes = JSONObject(bridge.resetProfileFromWeb())
        assertTrue(resetRes.getBoolean("ok"))
        assertEquals("MAX", UserIdentityStore.loadProfile(ctx).resolvedAssistantName())
        assertEquals("", UserIdentityStore.loadProfile(ctx).fullName)
        assertTrue(syncedMsg.isNotEmpty() || resetRes.getString("message").contains("MAX"))
    }

    @Test
    fun `7_memory_dashboard_displays_assistant_name_and_web_sync_controls`() {
        UserIdentityStore.saveProfile(
            ctx,
            UserIdentityStore.UserIdentityProfile(
                fullName = "Shivam",
                preferredName = "Shivam",
                nickname = "Shivu",
                assistantName = "SONA",
                confirmedName = true
            )
        )

        composeRule.setContent {
            MaxTheme {
                MemoryDashboardScreen(onBack = {})
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("dashboard_section_identity").assertIsDisplayed()
        composeRule.onNodeWithTag("dashboard_section_web_sync").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("dashboard_open_web_sync_btn").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("dashboard_export_web_html_btn").performScrollTo().assertIsDisplayed()
    }
}

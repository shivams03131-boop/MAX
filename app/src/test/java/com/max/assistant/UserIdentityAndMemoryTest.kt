package com.max.assistant

import android.content.Context
import android.net.ConnectivityManager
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
import org.json.JSONArray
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class UserIdentityAndMemoryTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var ctx: Context

    @Before
    fun setUp() {
        ctx = composeRule.activity
        UserIdentityStore.clearAllMemory(ctx)
        MaxController.resetDedupForTesting()
        MaxController.init(ctx)
        MaxController.clearAllUserMemory(ctx)
    }

    @After
    fun tearDown() {
        UserIdentityStore.clearAllMemory(ctx)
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
    fun `1_first_time_user_name_requires_confirmation_before_saving_and_greets_by_name`() {
        // Before user confirms, profile must remain empty
        MaxController.handleVoiceCommandForTesting("Hey MAX, मेरा नाम Shivam है।")
        val pending = MaxController.uiState.value.pendingIdentityConfirmation
        assertNotNull(pending)
        assertEquals("Shivam", pending!!.targetName)
        assertEquals("", UserIdentityStore.loadProfile(ctx).preferredName)

        // User confirms via Hindi affirmative
        MaxController.handleVoiceCommandForTesting("हाँ")
        composeRule.waitForIdle()
        assertNull(MaxController.uiState.value.pendingIdentityConfirmation)
        val saved = UserIdentityStore.loadProfile(ctx)
        assertEquals("Shivam", saved.preferredName)
        assertTrue(saved.confirmedName)

        // Personalized greeting includes Shivam naturally
        val greeting = MaxController.buildPersonalizedGreeting(
            PersonalityMode.SWEET_AND_CARING,
            saved,
            isHindi = true
        )
        assertTrue(greeting.contains("Shivam"))
    }

    @Test
    fun `2_asking_my_name_offline_answers_accurately_for_hindi_english_and_hinglish`() {
        UserIdentityStore.setConfirmedPreferredName(ctx, "Shivam")

        val hinglish = CommandRouter.handle(ctx, "Mera naam kya hai?") as CommandRouter.CommandOutcome.Handled
        assertTrue(hinglish.reply.contains("Shivam"))

        val hindi = CommandRouter.handle(ctx, "मेरा नाम क्या है?") as CommandRouter.CommandOutcome.Handled
        assertTrue(hindi.reply.contains("Shivam"))

        val english = CommandRouter.handle(ctx, "What is my name?") as CommandRouter.CommandOutcome.Handled
        assertTrue(english.reply.contains("Shivam"))

        val rememberEn = CommandRouter.handle(ctx, "Do you remember my name?") as CommandRouter.CommandOutcome.Handled
        assertTrue(rememberEn.reply.contains("Shivam"))

        val addressHi = CommandRouter.handle(ctx, "तुम मुझे किस नाम से बुलाते हो?") as CommandRouter.CommandOutcome.Handled
        assertTrue(addressHi.reply.contains("Shivam"))
    }

    @Test
    fun `3_changing_name_replaces_preferred_name_without_duplicate_user_profiles`() {
        UserIdentityStore.setConfirmedPreferredName(ctx, "Shivam")
        assertEquals("Shivam", UserIdentityStore.loadProfile(ctx).preferredName)

        MaxController.handleVoiceCommandForTesting("मेरा नाम बदलकर Rahul कर दो।")
        assertNotNull(MaxController.uiState.value.pendingIdentityConfirmation)
        // Before yes, old name still active
        assertEquals("Shivam", UserIdentityStore.loadProfile(ctx).preferredName)

        MaxController.handleVoiceCommandForTesting("Yes")
        val updated = UserIdentityStore.loadProfile(ctx)
        assertEquals("Rahul", updated.preferredName)
        assertEquals("Rahul", updated.activeDisplayName())
        assertEquals("Rahul", MaxController.uiState.value.userIdentity.preferredName)
        // Single profile, old name is no longer active Preferred Name
        assertEquals(1, updated.savedNames.count { it.equals("Rahul", ignoreCase = true) })
    }

    @Test
    fun `4_nickname_usage_and_address_style_plus_tts_pronunciation`() {
        val outcome = UserIdentityStore.saveProfile(
            ctx,
            UserIdentityStore.UserIdentityProfile(
                fullName = "Shivam Kumar",
                preferredName = "Shivam",
                nickname = "Shivu",
                pronunciation = "शिवू",
                languagePreference = UserIdentityStore.LanguagePreference.HINGLISH,
                addressMode = UserIdentityStore.AddressMode.NICKNAME,
                confirmedName = true
            )
        ) as UserIdentityStore.SaveOutcome.Saved

        assertEquals("Shivu", outcome.data.activeDisplayName())

        // TTS replaces nickname with pronunciation while keeping UI text readable
        val displayGreeting = MaxController.buildPersonalizedGreeting(
            PersonalityMode.BEST_FRIEND,
            outcome.data,
            isHindi = true
        )
        assertTrue(displayGreeting.contains("Shivu"))
        val ttsSpoken = UserIdentityStore.applyTtsPronunciation(displayGreeting, outcome.data)
        assertTrue(ttsSpoken.contains("शिवू"))
        assertFalse(ttsSpoken.contains("Shivu"))
    }

    @Test
    fun `5_other_people_name_recognition_and_same_name_disambiguation`() {
        // Voice save friend Rahul -> confirmation required
        MaxController.handleVoiceCommandForTesting("मेरे दोस्त Rahul को याद रखना")
        val pending = MaxController.uiState.value.pendingIdentityConfirmation
        assertNotNull(pending)
        assertEquals("Rahul", pending!!.targetName)
        assertEquals("Friend", pending.relationship)
        assertTrue(UserIdentityStore.loadPeople(ctx).isEmpty())

        MaxController.handleVoiceCommandForTesting("हाँ")
        assertEquals(1, UserIdentityStore.loadPeople(ctx).size)

        // Add a second distinct Rahul with different relationship (Colleague) + note
        UserIdentityStore.addOrUpdatePerson(ctx, "Rahul", "Colleague", "Android architecture team")
        UserIdentityStore.addOrUpdatePerson(ctx, "Pooja", "Sister", "Birthday in May")

        val allPeople = UserIdentityStore.loadPeople(ctx)
        assertEquals(3, allPeople.size)
        assertEquals(2, allPeople.count { it.name.equals("Rahul", ignoreCase = true) })

        // Querying Rahul returns both distinct Rahuls cleanly
        val rahulLookup = CommandRouter.handle(ctx, "Rahul के बारे में मैंने क्या बताया था?") as CommandRouter.CommandOutcome.Handled
        assertTrue(rahulLookup.reply.contains("Friend"))
        assertTrue(rahulLookup.reply.contains("Colleague"))
        assertTrue(rahulLookup.reply.contains("Android architecture team"))

        // Querying Pooja returns Sister
        val poojaLookup = CommandRouter.handle(ctx, "What did I tell you about Pooja?") as CommandRouter.CommandOutcome.Handled
        assertTrue(poojaLookup.reply.contains("Sister"))
        assertTrue(poojaLookup.reply.contains("Birthday in May"))
    }

    @Test
    fun `6_persistence_across_app_restart_and_controller_reload`() {
        UserIdentityStore.setConfirmedPreferredName(ctx, "Shivam")
        UserIdentityStore.addOrUpdatePerson(ctx, "Amit", "Friend", "Loves chess")
        MaxMindStore.saveMemory(ctx, "User prefers short morning news summaries", MaxMindStore.MemoryCategory.PREFERENCE)

        // Simulate app restart reloading persisted state
        MaxController.setStateForTesting {
            it.copy(userIdentity = UserIdentityStore.UserIdentityProfile())
        }
        MaxController.reloadPersistedPreferences(ctx)

        assertEquals("Shivam", MaxController.uiState.value.userIdentity.preferredName)
        assertEquals(1, UserIdentityStore.loadPeople(ctx).size)
        assertEquals(1, MaxMindStore.loadMemories(ctx).size)
    }

    @Test
    fun `7_gemini_ai_prompt_receives_user_identity_and_people_memory_safely`() = runBlocking {
        UserIdentityStore.saveProfile(
            ctx,
            UserIdentityStore.UserIdentityProfile(
                fullName = "Shivam",
                preferredName = "Shivam",
                nickname = "Shivu",
                languagePreference = UserIdentityStore.LanguagePreference.HINGLISH,
                addressMode = UserIdentityStore.AddressMode.PREFERRED_NAME,
                confirmedName = true
            )
        )
        UserIdentityStore.addOrUpdatePerson(ctx, "Rahul", "Friend", "Lives in Pune")

        var capturedPrompt = ""
        val brain = GeminiBrain(
            context = ctx,
            requestExecutor = { _, _, _, prompt, _ ->
                capturedPrompt = prompt
                "Hello Shivam! Pune ka mausam aaj suhana hoga."
            }
        )
        val res = brain.ask("Rahul ko Pune ke baare mein kya suggest karu?")
        assertTrue(res is GeminiBrain.Result.Success)
        assertTrue(capturedPrompt.contains("Preferred way to address user: Shivam"))
        assertTrue(capturedPrompt.contains("Known person: Rahul (Friend)"))
        assertTrue(capturedPrompt.contains("NEVER repeat it in every sentence"))
        assertTrue(capturedPrompt.contains("never guess unconfirmed facts"))
    }

    @Test
    fun `8_memory_edit_delete_export_import_secret_blocking_and_clear_all`() {
        UserIdentityStore.setConfirmedPreferredName(ctx, "Shivam")
        val pSaved = UserIdentityStore.addOrUpdatePerson(ctx, "Rahul", "Friend", "College buddy") as UserIdentityStore.SaveOutcome.Saved
        val mSaved = MaxMindStore.saveMemory(ctx, "Likes herbal tea", MaxMindStore.MemoryCategory.PREFERENCE) as MaxMindStore.SaveMemoryResult.Saved

        // Edit person & memory
        UserIdentityStore.editPerson(ctx, pSaved.data.id, "Rahul Verma", "Best Friend", "College buddy in Delhi")
        MaxMindStore.updateMemory(ctx, mSaved.entry.id, "Likes masala chai", MaxMindStore.MemoryCategory.PREFERENCE)
        assertEquals("Rahul Verma", UserIdentityStore.loadPeople(ctx).first().name)
        assertEquals("Likes masala chai", MaxMindStore.loadMemories(ctx).first().content)

        // Export all JSON & test BackupRestoreManager integration
        val exported = UserIdentityStore.exportAllMemoryJson(ctx)
        assertEquals("Shivam", exported.getJSONObject("identityProfile").getString("preferredName"))
        assertEquals(1, exported.getJSONArray("people").length())

        val backup = BackupRestoreManager.createBackup(ctx)
        assertTrue(backup.memoryCount >= 1)

        // Clear All wipes everything cleanly
        UserIdentityStore.clearAllMemory(ctx)
        assertEquals("", UserIdentityStore.loadProfile(ctx).preferredName)
        assertTrue(UserIdentityStore.loadPeople(ctx).isEmpty())
        assertTrue(MaxMindStore.loadMemories(ctx).isEmpty())

        // Import JSON with an injected secret -> restores safe items & blocks secret
        val dirtyJson = JSONObject(exported.toString()).apply {
            getJSONArray("memories").put(
                JSONObject().put("content", "My ATM pin is 9988 and password=secret123").put("category", "REMINDER")
            )
        }
        val importSummary = UserIdentityStore.importAllMemoryJson(ctx, dirtyJson)
        assertTrue(importSummary.profileRestored)
        assertEquals(1, importSummary.peopleImported)
        assertEquals(1, importSummary.blockedSensitiveCount)
        assertEquals("Shivam", UserIdentityStore.loadProfile(ctx).preferredName)
        assertEquals(1, MaxMindStore.loadMemories(ctx).size)

        // Delete individual item works cleanly
        val memId = MaxMindStore.loadMemories(ctx).first().id
        MaxMindStore.deleteMemory(ctx, memId)
        assertTrue(MaxMindStore.loadMemories(ctx).isEmpty())
    }

    @Test
    fun `9_offline_preferred_name_lookup_and_greeting_work_without_network`() {
        UserIdentityStore.setConfirmedPreferredName(ctx, "Shivam")
        MaxController.refreshUserIdentityState(ctx)

        // Simulate device offline
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        shadowOf(cm).setDefaultNetworkActive(false)
        @Suppress("DEPRECATION")
        shadowOf(cm).setActiveNetworkInfo(null)

        // "Hello MAX" locally greets with Preferred Name offline without crashing
        MaxController.handleVoiceCommandForTesting("Hello MAX")
        assertTrue(MaxController.uiState.value.reply.contains("Shivam"))

        // "What is my name?" responds offline immediately
        MaxController.handleVoiceCommandForTesting("What is my name?")
        assertTrue(MaxController.uiState.value.reply.contains("Shivam"))
    }

    @Test
    fun `10_settings_identity_form_and_memory_dashboard_ui_end_to_end`() {
        composeRule.setContent {
            MaxTheme {
                MaxScreen(useLive2D = false)
            }
        }
        composeRule.waitForIdle()

        // Go to Settings -> edit My Name, Preferred Name, Nickname, Pronunciation -> Save
        composeRule.onNodeWithTag("nav_tab_SETTINGS").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_identity_card").assertIsDisplayed()

        composeRule.onNodeWithTag("identity_full_name_input").performScrollTo().performTextInput("Shivam Sharma")
        composeRule.onNodeWithTag("identity_preferred_name_input").performScrollTo().performTextInput("Shivam")
        composeRule.onNodeWithTag("identity_nickname_input").performScrollTo().performTextInput("Shivu")
        composeRule.onNodeWithTag("identity_pronunciation_input").performScrollTo().performTextInput("शिवम")
        composeRule.onNodeWithTag("identity_lang_HINGLISH").performScrollTo().performClick()
        composeRule.onNodeWithTag("identity_save_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        val savedProfile = UserIdentityStore.loadProfile(ctx)
        assertEquals("Shivam Sharma", savedProfile.fullName)
        assertEquals("Shivam", savedProfile.preferredName)
        assertEquals("Shivu", savedProfile.nickname)
        assertEquals("शिवम", savedProfile.pronunciation)
        assertEquals(UserIdentityStore.LanguagePreference.HINGLISH, savedProfile.languagePreference)

        // Open Memory Management Dashboard from Settings
        composeRule.onNodeWithTag("settings_open_memory_dashboard").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("memory_dashboard_screen").assertIsDisplayed()
        composeRule.onNodeWithTag("dashboard_section_identity").assertIsDisplayed()
        composeRule.onNodeWithTag("dashboard_section_saved_names").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("dashboard_section_people").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("dashboard_section_conversation_memory").performScrollTo().assertIsDisplayed()

        // Add person via dashboard dialog
        composeRule.onNodeWithTag("dashboard_add_person_btn").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("person_dialog_name_input").performTextInput("Rahul")
        composeRule.onNodeWithTag("person_dialog_rel_input").performTextInput("Friend")
        composeRule.onNodeWithTag("person_dialog_notes_input").performTextInput("Studies computer science")
        composeRule.onNodeWithTag("person_dialog_save_btn").performClick()
        composeRule.waitForIdle()
        assertEquals(1, UserIdentityStore.loadPeople(ctx).size)

        // Clear All Memory via confirmation dialog
        composeRule.onNodeWithTag("dashboard_clear_all_btn").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("confirm_clear_all_memory_btn").performClick()
        composeRule.waitForIdle()
        assertEquals("", UserIdentityStore.loadProfile(ctx).preferredName)
        assertTrue(UserIdentityStore.loadPeople(ctx).isEmpty())
    }
}

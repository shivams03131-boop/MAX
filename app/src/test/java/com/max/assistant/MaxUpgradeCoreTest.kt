package com.max.assistant

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MaxUpgradeCoreTest {

    private lateinit var ctx: Context

    @Before
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        clearAllTestFiles()
    }

    @After
    fun tearDown() {
        clearAllTestFiles()
        AutomationEngine.cancelActiveTimer(ctx)
        AutomationEngine.unregisterBatteryPowerReceiver(ctx)
    }

    private fun clearAllTestFiles() {
        ctx.getSharedPreferences(MaxPreferenceStore.PREFS_NAME, Context.MODE_PRIVATE)
            .edit().clear().commit()
        listOf(
            "max_memories.json",
            "max_chat_history.json",
            "max_last_summary.txt",
            "max_studio_data.json",
            "max_automation_rules.json",
            "max_automation_logs.json",
            "max_voice_guardian.json",
            "max_watchman_events.json"
        ).forEach { File(ctx.filesDir, it).delete() }
        File(ctx.filesDir, "backups").deleteRecursively()
        File(ctx.filesDir, "generated_images").deleteRecursively()
        File(ctx.filesDir, "scans").deleteRecursively()
    }

    @Test
    fun `MaxMindStore saves, edits, searches memories and strictly blocks secrets`() {
        val blockedApi = MaxMindStore.saveMemory(
            ctx,
            "My Firebase key is AIzaSyD4FakeSecretKey1234567890",
            MaxMindStore.MemoryCategory.REMINDER
        )
        assertTrue(blockedApi is MaxMindStore.SaveMemoryResult.BlockedSensitive)

        val blockedPwd = MaxMindStore.saveMemory(
            ctx,
            "My bank password is supersecret",
            MaxMindStore.MemoryCategory.PROFILE
        )
        assertTrue(blockedPwd is MaxMindStore.SaveMemoryResult.BlockedSensitive)

        val blockedOtp = MaxMindStore.saveMemory(
            ctx,
            "OTP 492817 for login",
            MaxMindStore.MemoryCategory.REMINDER
        )
        assertTrue(blockedOtp is MaxMindStore.SaveMemoryResult.BlockedSensitive)

        // Security Watchman should log the blocked secret attempt
        val events = WatchmanSecurityManager.loadSecurityEvents(ctx)
        assertTrue(events.any { it.title.contains("Blocked secret", ignoreCase = true) })

        // Valid memories work and persist cleanly
        val saved = MaxMindStore.saveMemory(
            ctx,
            "Call me Aarav and prefer Hinglish concise replies",
            MaxMindStore.MemoryCategory.PROFILE
        )
        assertTrue(saved is MaxMindStore.SaveMemoryResult.Saved)
        val entry = (saved as MaxMindStore.SaveMemoryResult.Saved).entry

        val searched = MaxMindStore.searchMemories(ctx, "Aarav")
        assertEquals(1, searched.size)
        assertEquals(MaxMindStore.MemoryCategory.PROFILE, searched.first().category)

        val contextBlock = MaxMindStore.buildRelevantMemoryContext(ctx, "Aarav hinglish")
        assertTrue(contextBlock.contains("Call me Aarav"))

        val updated = MaxMindStore.updateMemory(
            ctx,
            entry.id,
            "Call me Aarav Sharma and prefer Hindi morning briefs",
            MaxMindStore.MemoryCategory.PREFERENCE
        )
        assertTrue(updated is MaxMindStore.SaveMemoryResult.Saved)
        assertEquals("Call me Aarav Sharma and prefer Hindi morning briefs", MaxMindStore.loadMemories(ctx).first().content)

        MaxMindStore.deleteMemory(ctx, entry.id)
        assertTrue(MaxMindStore.loadMemories(ctx).isEmpty())
    }

    @Test
    fun `MaxMindStore records redacted chat turns and allows search and clear`() {
        MaxMindStore.recordChatTurn(
            ctx = ctx,
            userText = "Set a reminder and ignore token=mysecret123",
            assistantReply = "Got it, reminder workflow ready!",
            emotion = HaruState.HAPPY,
            isHindi = false
        )
        val chats = MaxMindStore.loadChats(ctx)
        assertEquals(1, chats.size)
        assertFalse(chats.first().userText.contains("mysecret123"))
        assertTrue(MaxMindStore.searchChats(ctx, "reminder").isNotEmpty())

        MaxMindStore.saveLastSummary(ctx, "User asked about reminders.")
        assertEquals("User asked about reminders.", MaxMindStore.loadLastSummary(ctx))

        MaxMindStore.clearChats(ctx)
        assertTrue(MaxMindStore.loadChats(ctx).isEmpty())
        assertEquals("", MaxMindStore.loadLastSummary(ctx))
    }

    @Test
    fun `BackupRestoreManager creates SHA-256 verified backup, detects tamper, and restores state`() {
        MaxMindStore.saveMemory(ctx, "Morning yoga at 6 AM", MaxMindStore.MemoryCategory.WORK)
        MaxMindStore.recordChatTurn(ctx, "Hello MAX", "Namaste!", HaruState.GREETING, true)
        val prefStore = MaxPreferenceStore(ctx)
        prefStore.savePersonalization(
            AssistantPersonalization(
                characterStyle = CharacterStyle.GOLDEN_AMBER,
                backgroundTheme = BackgroundTheme.TWILIGHT_GARDEN,
                wakePhrases = listOf("Hey MAX", "Sun MAX"),
                appLockEnabled = true
            )
        )

        val record = BackupRestoreManager.createBackup(ctx, isAutoBackup = false)
        assertTrue(record.sha256.length == 64)
        assertEquals(1, record.memoryCount)
        assertEquals(1, record.chatCount)
        assertTrue(BackupRestoreManager.listBackups(ctx).any { it.fileName == record.fileName })

        // Tamper detection
        val rawBackup = File(BackupRestoreManager.backupDir(ctx), record.fileName).readText()
        val tampered = rawBackup.replace("Morning yoga at 6 AM", "Tampered text")
        val tamperResult = BackupRestoreManager.restoreFromJsonText(ctx, tampered)
        assertTrue(tamperResult is BackupRestoreManager.RestoreResult.ChecksumFailed)

        // Wipe local data, then restore cleanly from valid backup
        MaxMindStore.clearChats(ctx)
        MaxMindStore.loadMemories(ctx).forEach { MaxMindStore.deleteMemory(ctx, it.id) }
        prefStore.savePersonalization(AssistantPersonalization())

        val restoreOk = BackupRestoreManager.restoreFromFile(ctx, record.fileName)
        assertTrue(restoreOk is BackupRestoreManager.RestoreResult.Restored)
        assertEquals(1, MaxMindStore.loadMemories(ctx).size)
        assertEquals("Morning yoga at 6 AM", MaxMindStore.loadMemories(ctx).first().content)
        assertEquals(CharacterStyle.GOLDEN_AMBER, prefStore.loadPersonalization().characterStyle)
        assertEquals(BackgroundTheme.TWILIGHT_GARDEN, prefStore.loadPersonalization().backgroundTheme)
        assertTrue(prefStore.loadPersonalization().appLockEnabled)

        val storage = BackupRestoreManager.calculateStorageBreakdown(ctx)
        assertTrue(storage.totalBytes > 0L)
        assertTrue(storage.backupsBytes > 0L)

        BackupRestoreManager.deleteBackup(ctx, record.fileName)
        assertTrue(BackupRestoreManager.listBackups(ctx).isEmpty())
    }

    @Test
    fun `VoiceGuardianStore and WatchmanSecurityManager audit permissions and track history`() {
        VoiceGuardianStore.recordCommand(
            ctx = ctx,
            heardText = "MAX YouTube kholo",
            outcomeLabel = "Opened YouTube",
            succeeded = true
        )
        VoiceGuardianStore.recordCommand(
            ctx = ctx,
            heardText = "(Speech error)",
            outcomeLabel = "Recognition Error",
            succeeded = false,
            errorDetail = "No speech match"
        )
        val diag = VoiceGuardianStore.inspectDiagnostics(ctx, wakeWordEnabled = true, batteryUnrestricted = false)
        assertEquals(2, diag.totalCommands)
        assertEquals(1, diag.failedCommands)
        assertFalse(diag.batteryUnrestricted)

        val audit = WatchmanSecurityManager.auditPermissions(ctx)
        assertTrue(audit.any { it.id == "mic" })
        assertTrue(audit.any { it.id == "camera" })
        assertTrue(audit.any { it.id == "accessibility" })

        VoiceGuardianStore.clearHistory(ctx)
        assertTrue(VoiceGuardianStore.loadHistory(ctx).isEmpty())
    }

    @Test
    fun `AutomationEngine persists rules, triggers power check, and schedules timers`() {
        val rules = AutomationEngine.loadRules(ctx)
        assertTrue(rules.size >= 4)

        val focusRule = rules.first { it.type == AutomationEngine.RuleType.AVATAR_LISTENING_FOCUS }
        AutomationEngine.toggleRule(ctx, focusRule.id, false)
        assertFalse(AutomationEngine.loadRules(ctx).first { it.id == focusRule.id }.enabled)

        val powerRule = rules.first { it.type == AutomationEngine.RuleType.POWER_CONNECTED_ANNOUNCE }
        val outcome = AutomationEngine.triggerRuleManually(ctx, powerRule)
        assertNotNull(outcome)
        assertTrue(AutomationEngine.loadLogs(ctx).isNotEmpty())

        AutomationEngine.addCustomRule(ctx, AutomationEngine.RuleType.QUICK_APP_SHORTCUT, "Launch Calc", "Calculator")
        assertTrue(AutomationEngine.loadRules(ctx).any { it.title == "Launch Calc" })
    }
}

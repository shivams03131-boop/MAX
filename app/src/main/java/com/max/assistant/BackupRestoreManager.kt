package com.max.assistant

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Checksum-verified local & SAF Backup and Restore manager for MAX AI.
 * Backs up approved memories, chat history, personality/RGB/personalization prefs,
 * automation rules, and Studio data. Transparently documents excluded OS/APK items.
 */
object BackupRestoreManager {

    data class BackupRecord(
        val fileName: String,
        val createdAtMs: Long,
        val sizeBytes: Long,
        val sha256: String,
        val memoryCount: Int,
        val chatCount: Int,
        val isAutoBackup: Boolean
    )

    data class StorageBreakdown(
        val mindBytes: Long,
        val backupsBytes: Long,
        val generatedImagesBytes: Long,
        val scansBytes: Long,
        val studiosBytes: Long
    ) {
        val totalBytes: Long
            get() = mindBytes + backupsBytes + generatedImagesBytes + scansBytes + studiosBytes
    }

    sealed interface RestoreResult {
        data class Restored(val memories: Int, val chats: Int, val sha256: String) : RestoreResult
        data class ChecksumFailed(val expected: String, val actual: String) : RestoreResult
        data class Error(val detail: String) : RestoreResult
    }

    private const val DIR_BACKUPS = "backups"
    private const val PREF_LAST_AUTO_BACKUP_MS = "last_auto_backup_ms"

    fun backupDir(ctx: Context): File =
        File(ctx.filesDir, DIR_BACKUPS).apply { mkdirs() }

    fun createBackup(ctx: Context, isAutoBackup: Boolean = false): BackupRecord {
        val payload = buildPayloadJson(ctx)
        val payloadText = payload.toString()
        val sha256 = sha256Hex(payloadText)
        val now = System.currentTimeMillis()
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(now))
        val prefix = if (isAutoBackup) "max_auto_" else "max_backup_"
        val fileName = "${prefix}${stamp}.json"
        val wrapper = JSONObject()
            .put("schemaVersion", 1)
            .put("app", "MAX AI")
            .put("createdAtMs", now)
            .put("isAutoBackup", isAutoBackup)
            .put("sha256", sha256)
            .put("payload", payload)

        val target = File(backupDir(ctx), fileName)
        target.writeText(wrapper.toString(2))

        val memories = MaxMindStore.loadMemories(ctx).size
        val chats = MaxMindStore.loadChats(ctx).size
        if (isAutoBackup) {
            ctx.getSharedPreferences(MaxPreferenceStore.PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putLong(PREF_LAST_AUTO_BACKUP_MS, now)
                .apply()
        }
        return BackupRecord(
            fileName = fileName,
            createdAtMs = now,
            sizeBytes = target.length(),
            sha256 = sha256,
            memoryCount = memories,
            chatCount = chats,
            isAutoBackup = isAutoBackup
        )
    }

    fun runScheduledBackupIfDue(ctx: Context, minIntervalMs: Long = 24L * 60 * 60 * 1000L): BackupRecord? {
        val prefs = MaxPreferenceStore(ctx).loadPersonalization()
        if (!prefs.scheduledBackupEnabled) return null
        val sp = ctx.getSharedPreferences(MaxPreferenceStore.PREFS_NAME, Context.MODE_PRIVATE)
        val lastMs = sp.getLong(PREF_LAST_AUTO_BACKUP_MS, 0L)
        if (System.currentTimeMillis() - lastMs < minIntervalMs) return null
        return createBackup(ctx, isAutoBackup = true)
    }

    fun listBackups(ctx: Context): List<BackupRecord> {
        val files = backupDir(ctx).listFiles()?.filter { it.isFile && it.name.endsWith(".json") }
            ?: return emptyList()
        return files.mapNotNull { file ->
            runCatching {
                val root = JSONObject(file.readText())
                val payload = root.getJSONObject("payload")
                val mind = payload.optJSONObject("mind")
                BackupRecord(
                    fileName = file.name,
                    createdAtMs = root.optLong("createdAtMs", file.lastModified()),
                    sizeBytes = file.length(),
                    sha256 = root.optString("sha256", ""),
                    memoryCount = mind?.optJSONArray("memories")?.length() ?: 0,
                    chatCount = mind?.optJSONArray("chats")?.length() ?: 0,
                    isAutoBackup = root.optBoolean("isAutoBackup", false)
                )
            }.getOrNull()
        }.sortedByDescending { it.createdAtMs }
    }

    fun deleteBackup(ctx: Context, fileName: String) {
        File(backupDir(ctx), fileName).delete()
    }

    fun restoreFromFile(ctx: Context, fileName: String): RestoreResult {
        val file = File(backupDir(ctx), fileName)
        if (!file.isFile) return RestoreResult.Error("Backup file not found: $fileName")
        return restoreFromJsonText(ctx, file.readText())
    }

    fun exportBackupToUri(ctx: Context, fileName: String, uri: Uri): Boolean {
        val source = File(backupDir(ctx), fileName)
        if (!source.isFile) return false
        return runCatching {
            ctx.contentResolver.openOutputStream(uri)?.use { out ->
                source.inputStream().use { inp -> inp.copyTo(out) }
            } != null
        }.getOrDefault(false)
    }

    fun importBackupFromUri(ctx: Context, uri: Uri): RestoreResult {
        return try {
            val raw = ctx.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                ?: return RestoreResult.Error("Unable to open selected backup file.")
            restoreFromJsonText(ctx, raw)
        } catch (e: Exception) {
            RestoreResult.Error(e.message ?: "Failed to read backup file.")
        }
    }

    fun restoreFromJsonText(ctx: Context, rawText: String): RestoreResult {
        return try {
            val root = JSONObject(rawText)
            val expectedSha = root.optString("sha256", "").trim()
            val payload = root.optJSONObject("payload")
                ?: return RestoreResult.Error("Invalid MAX backup format (missing payload).")
            val actualSha = sha256Hex(payload.toString())
            if (expectedSha.isNotBlank() && !expectedSha.equals(actualSha, ignoreCase = true)) {
                return RestoreResult.ChecksumFailed(expectedSha, actualSha)
            }

            payload.optJSONObject("mind")?.let { MaxMindStore.importJson(ctx, it) }
            val identityPayload = JSONObject().apply {
                payload.optJSONObject("identityProfile")?.let { put("identityProfile", it) }
                payload.optJSONArray("people")?.let { put("people", it) }
            }
            if (identityPayload.length() > 0) {
                UserIdentityStore.importAllMemoryJson(ctx, identityPayload)
            }

            payload.optJSONObject("preferences")?.let { prefObj ->
                val store = MaxPreferenceStore(ctx)
                PersonalityMode.entries.firstOrNull { it.name == prefObj.optString("personality") }
                    ?.let { store.savePersonalityMode(it) }
                prefObj.optJSONObject("rgb")?.let { rgb ->
                    val theme = RgbEdgeTheme.entries.firstOrNull { it.name == rgb.optString("theme") }
                        ?: RgbEdgeTheme.RAINBOW
                    store.saveRgbSettings(
                        RgbEdgeSettings(
                            enabled = rgb.optBoolean("enabled", true),
                            theme = theme,
                            speed = rgb.optDouble("speed", 1.0).toFloat(),
                            brightness = rgb.optDouble("brightness", 0.85).toFloat(),
                            thicknessDp = rgb.optDouble("thicknessDp", 3.5).toFloat()
                        )
                    )
                }
                prefObj.optJSONObject("personalization")?.let { p ->
                    val charStyle = CharacterStyle.entries.firstOrNull { it.name == p.optString("characterStyle") }
                        ?: CharacterStyle.LIVE2D_HARU
                    val bgTheme = BackgroundTheme.entries.firstOrNull { it.name == p.optString("backgroundTheme") }
                        ?: BackgroundTheme.ANIME_HOUSE
                    val wakeArr = p.optJSONArray("wakePhrases") ?: JSONArray()
                    val phrases = (0 until wakeArr.length()).map { wakeArr.optString(it) }
                    store.savePersonalization(
                        AssistantPersonalization(
                            characterStyle = charStyle,
                            backgroundTheme = bgTheme,
                            wakePhrases = phrases,
                            appLockEnabled = p.optBoolean("appLockEnabled", false),
                            scheduledBackupEnabled = p.optBoolean("scheduledBackupEnabled", true),
                            watchmanAlertsEnabled = p.optBoolean("watchmanAlertsEnabled", true),
                            lowBatteryAlertThreshold = p.optInt("lowBatteryAlertThreshold", 18)
                        )
                    )
                }
            }

            payload.optJSONArray("automationRules")?.let { AutomationEngine.importRulesJson(ctx, it) }
            payload.optJSONObject("studioData")?.let { StudioDataStore.importJson(ctx, it) }

            RestoreResult.Restored(
                memories = MaxMindStore.loadMemories(ctx).size,
                chats = MaxMindStore.loadChats(ctx).size,
                sha256 = actualSha
            )
        } catch (e: Exception) {
            RestoreResult.Error(e.message ?: "Invalid or corrupted backup file.")
        }
    }

    fun calculateStorageBreakdown(ctx: Context): StorageBreakdown {
        val dir = ctx.filesDir
        val mindBytes = listOf(
            "max_memories.json",
            "max_chat_history.json",
            "max_last_summary.txt",
            "max_identity_profile.json",
            "max_people_memory.json"
        ).sumOf { File(dir, it).takeIf(File::isFile)?.length() ?: 0L }
        val backupsBytes = folderSize(backupDir(ctx))
        val imagesBytes = folderSize(File(dir, "generated_images"))
        val scansBytes = folderSize(File(dir, "scans"))
        val studiosBytes = listOf("max_studio_data.json", "max_automation_rules.json", "max_voice_guardian.json")
            .sumOf { File(dir, it).takeIf(File::isFile)?.length() ?: 0L }
        return StorageBreakdown(
            mindBytes = mindBytes,
            backupsBytes = backupsBytes,
            generatedImagesBytes = imagesBytes,
            scansBytes = scansBytes,
            studiosBytes = studiosBytes
        )
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        return String.format(Locale.US, "%.2f MB", mb)
    }

    private fun folderSize(folder: File): Long {
        if (!folder.exists()) return 0L
        if (folder.isFile) return folder.length()
        return folder.listFiles()?.sumOf { folderSize(it) } ?: 0L
    }

    private fun buildPayloadJson(ctx: Context): JSONObject {
        val store = MaxPreferenceStore(ctx)
        val rgb = store.loadRgbSettings()
        val p = store.loadPersonalization()
        val wakeArr = JSONArray().apply { p.wakePhrases.forEach { put(it) } }

        val prefObj = JSONObject()
            .put("personality", store.loadPersonalityMode().name)
            .put(
                "rgb",
                JSONObject()
                    .put("enabled", rgb.enabled)
                    .put("theme", rgb.theme.name)
                    .put("speed", rgb.speed.toDouble())
                    .put("brightness", rgb.brightness.toDouble())
                    .put("thicknessDp", rgb.thicknessDp.toDouble())
            )
            .put(
                "personalization",
                JSONObject()
                    .put("characterStyle", p.characterStyle.name)
                    .put("backgroundTheme", p.backgroundTheme.name)
                    .put("wakePhrases", wakeArr)
                    .put("appLockEnabled", p.appLockEnabled)
                    .put("scheduledBackupEnabled", p.scheduledBackupEnabled)
                    .put("watchmanAlertsEnabled", p.watchmanAlertsEnabled)
                    .put("lowBatteryAlertThreshold", p.lowBatteryAlertThreshold)
            )

        return JSONObject()
            .put("mind", MaxMindStore.exportJson(ctx))
            .put("identityProfile", UserIdentityStore.profileToJson(UserIdentityStore.loadProfile(ctx)))
            .put("people", UserIdentityStore.peopleToJsonArray(UserIdentityStore.loadPeople(ctx)))
            .put("preferences", prefObj)
            .put("automationRules", AutomationEngine.exportRulesJson(ctx))
            .put("studioData", StudioDataStore.exportJson(ctx))
    }

    internal fun sha256Hex(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}

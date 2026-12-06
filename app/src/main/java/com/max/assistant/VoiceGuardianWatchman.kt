package com.max.assistant

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.speech.SpeechRecognizer
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * Voice Guardian: tracks voice command execution history, recognition errors, diagnostics,
 * wake phrases, and supports Emergency Stop Listening.
 */
object VoiceGuardianStore {

    data class VoiceCommandRecord(
        val id: String = UUID.randomUUID().toString(),
        val timestampMs: Long = System.currentTimeMillis(),
        val heardText: String,
        val outcomeLabel: String,
        val succeeded: Boolean,
        val errorDetail: String = ""
    )

    data class VoiceDiagnosticsSnapshot(
        val micGranted: Boolean,
        val postNotificationsGranted: Boolean,
        val listenServiceRunning: Boolean,
        val speechRecognizerAvailable: Boolean,
        val wakeWordEnabled: Boolean,
        val activeWakePhrases: List<String>,
        val batteryUnrestricted: Boolean,
        val totalCommands: Int,
        val failedCommands: Int
    )

    private const val FILE_VOICE_LOG = "max_voice_guardian.json"
    private const val MAX_RECORDS = 100
    private val lock = Any()

    fun recordCommand(
        ctx: Context,
        heardText: String,
        outcomeLabel: String,
        succeeded: Boolean,
        errorDetail: String = ""
    ) {
        val cleanHeard = GeminiBrain.redactSensitiveInfo(heardText.trim())
        if (cleanHeard.isEmpty() && errorDetail.isEmpty()) return
        synchronized(lock) {
            val list = loadHistory(ctx).toMutableList()
            list.add(
                0,
                VoiceCommandRecord(
                    heardText = cleanHeard.ifBlank { "(Speech error)" },
                    outcomeLabel = outcomeLabel,
                    succeeded = succeeded,
                    errorDetail = GeminiBrain.redactSensitiveInfo(errorDetail)
                )
            )
            writeLocked(ctx, list.take(MAX_RECORDS))
        }
    }

    fun loadHistory(ctx: Context): List<VoiceCommandRecord> = synchronized(lock) {
        val file = File(ctx.filesDir, FILE_VOICE_LOG)
        if (!file.isFile) return emptyList()
        return try {
            val arr = JSONArray(file.readText())
            (0 until arr.length()).mapNotNull { idx ->
                val obj = arr.optJSONObject(idx) ?: return@mapNotNull null
                VoiceCommandRecord(
                    id = obj.optString("id").ifBlank { UUID.randomUUID().toString() },
                    timestampMs = obj.optLong("timestampMs", 0L),
                    heardText = obj.optString("heardText"),
                    outcomeLabel = obj.optString("outcomeLabel"),
                    succeeded = obj.optBoolean("succeeded", true),
                    errorDetail = obj.optString("errorDetail", "")
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun clearHistory(ctx: Context) {
        synchronized(lock) {
            writeLocked(ctx, emptyList())
        }
    }

    fun inspectDiagnostics(
        ctx: Context,
        wakeWordEnabled: Boolean,
        batteryUnrestricted: Boolean
    ): VoiceDiagnosticsSnapshot {
        val mic = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        val notif = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        val speechAvailable = runCatching {
            SpeechRecognizer.isRecognitionAvailable(ctx)
        }.getOrDefault(false)
        val phrases = MaxPreferenceStore(ctx).loadPersonalization().wakePhrases
        val history = loadHistory(ctx)
        return VoiceDiagnosticsSnapshot(
            micGranted = mic,
            postNotificationsGranted = notif,
            listenServiceRunning = ListenService.isServiceRunning(),
            speechRecognizerAvailable = speechAvailable,
            wakeWordEnabled = wakeWordEnabled,
            activeWakePhrases = phrases,
            batteryUnrestricted = batteryUnrestricted,
            totalCommands = history.size,
            failedCommands = history.count { !it.succeeded }
        )
    }

    private fun writeLocked(ctx: Context, records: List<VoiceCommandRecord>) {
        val arr = JSONArray()
        records.forEach { r ->
            arr.put(
                JSONObject()
                    .put("id", r.id)
                    .put("timestampMs", r.timestampMs)
                    .put("heardText", r.heardText)
                    .put("outcomeLabel", r.outcomeLabel)
                    .put("succeeded", r.succeeded)
                    .put("errorDetail", r.errorDetail)
            )
        }
        File(ctx.filesDir, FILE_VOICE_LOG).writeText(arr.toString())
    }
}

/**
 * Watchman Security Module: live Android permission audit across MAX capabilities,
 * security event history, and alert triggers without fake antivirus claims.
 */
object WatchmanSecurityManager {

    enum class EventSeverity { INFO, WARNING, CRITICAL }

    data class PermissionAuditItem(
        val id: String,
        val title: String,
        val purpose: String,
        val granted: Boolean,
        val settingsAction: String
    )

    data class SecurityEvent(
        val id: String = UUID.randomUUID().toString(),
        val timestampMs: Long = System.currentTimeMillis(),
        val severity: EventSeverity,
        val title: String,
        val detail: String
    )

    private const val FILE_SECURITY_LOG = "max_watchman_events.json"
    private const val MAX_EVENTS = 80
    private val lock = Any()

    fun auditPermissions(ctx: Context): List<PermissionAuditItem> {
        val dev = DeviceControlManager.getStatusSnapshot(ctx)
        fun has(perm: String) =
            ContextCompat.checkSelfPermission(ctx, perm) == PackageManager.PERMISSION_GRANTED

        return buildList {
            add(
                PermissionAuditItem(
                    id = "mic",
                    title = "Microphone (RECORD_AUDIO)",
                    purpose = "Voice recognition & wake-word detection",
                    granted = has(Manifest.permission.RECORD_AUDIO),
                    settingsAction = "APP_DETAILS"
                )
            )
            add(
                PermissionAuditItem(
                    id = "camera",
                    title = "Camera (CAMERA)",
                    purpose = "Document capture for Scanner & OCR",
                    granted = has(Manifest.permission.CAMERA),
                    settingsAction = "APP_DETAILS"
                )
            )
            add(
                PermissionAuditItem(
                    id = "contacts",
                    title = "Contacts (READ_CONTACTS)",
                    purpose = "Lookup caller names when asked to call",
                    granted = has(Manifest.permission.READ_CONTACTS),
                    settingsAction = "APP_DETAILS"
                )
            )
            add(
                PermissionAuditItem(
                    id = "call",
                    title = "Phone Call (CALL_PHONE)",
                    purpose = "Optional direct call after confirmation",
                    granted = has(Manifest.permission.CALL_PHONE),
                    settingsAction = "APP_DETAILS"
                )
            )
            add(
                PermissionAuditItem(
                    id = "phone_state",
                    title = "Phone State (READ_PHONE_STATE)",
                    purpose = "Clear caller session & resume voice when calls end",
                    granted = has(Manifest.permission.READ_PHONE_STATE),
                    settingsAction = "APP_DETAILS"
                )
            )
            if (CallRoleHelper.isCallScreeningSupported()) {
                add(
                    PermissionAuditItem(
                        id = "call_screening",
                        title = "Caller ID Screening Role",
                        purpose = "Detect and announce incoming caller IDs on Android 10–15",
                        granted = CallRoleHelper.isCallScreeningRoleHeld(ctx),
                        settingsAction = "CALL_SCREENING"
                    )
                )
            }
            add(
                PermissionAuditItem(
                    id = "notifications",
                    title = "Notifications (POST_NOTIFICATIONS)",
                    purpose = "Foreground service badge, reminders & alerts",
                    granted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                        has(Manifest.permission.POST_NOTIFICATIONS),
                    settingsAction = "APP_NOTIFICATIONS"
                )
            )
            add(
                PermissionAuditItem(
                    id = "notif_access",
                    title = "Notification Reader Access",
                    purpose = "Read incoming messages aloud when requested",
                    granted = dev.hasNotificationListenerAccess,
                    settingsAction = "NOTIFICATION_LISTENER"
                )
            )
            add(
                PermissionAuditItem(
                    id = "accessibility",
                    title = "Accessibility Service",
                    purpose = "Screen scroll, back & user-confirmed actions",
                    granted = MaxAccessibilityService.instance != null,
                    settingsAction = "ACCESSIBILITY"
                )
            )
            add(
                PermissionAuditItem(
                    id = "write_settings",
                    title = "Modify System Settings",
                    purpose = "Adjust screen brightness via slider/voice",
                    granted = dev.canWriteSettings,
                    settingsAction = "WRITE_SETTINGS"
                )
            )
            add(
                PermissionAuditItem(
                    id = "dnd",
                    title = "Do Not Disturb Policy Access",
                    purpose = "Toggle Do Not Disturb mode on command",
                    granted = dev.hasDndAccess,
                    settingsAction = "DND_POLICY"
                )
            )
            add(
                PermissionAuditItem(
                    id = "battery",
                    title = "Battery Unrestricted Mode",
                    purpose = "Helps keep long background listening stable",
                    granted = MaxController.isIgnoringBatteryOptimizations(ctx),
                    settingsAction = "BATTERY"
                )
            )
        }
    }

    fun recordSecurityEvent(
        ctx: Context,
        severity: EventSeverity,
        title: String,
        detail: String
    ) {
        synchronized(lock) {
            val list = loadSecurityEvents(ctx).toMutableList()
            list.add(
                0,
                SecurityEvent(
                    severity = severity,
                    title = title,
                    detail = GeminiBrain.redactSensitiveInfo(detail)
                )
            )
            writeLocked(ctx, list.take(MAX_EVENTS))
        }
    }

    fun loadSecurityEvents(ctx: Context): List<SecurityEvent> = synchronized(lock) {
        val file = File(ctx.filesDir, FILE_SECURITY_LOG)
        if (!file.isFile) return emptyList()
        return try {
            val arr = JSONArray(file.readText())
            (0 until arr.length()).mapNotNull { idx ->
                val obj = arr.optJSONObject(idx) ?: return@mapNotNull null
                val sev = EventSeverity.entries.firstOrNull { it.name == obj.optString("severity") }
                    ?: EventSeverity.INFO
                SecurityEvent(
                    id = obj.optString("id").ifBlank { UUID.randomUUID().toString() },
                    timestampMs = obj.optLong("timestampMs", 0L),
                    severity = sev,
                    title = obj.optString("title"),
                    detail = obj.optString("detail")
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun clearSecurityEvents(ctx: Context) {
        synchronized(lock) {
            writeLocked(ctx, emptyList())
        }
    }

    private fun writeLocked(ctx: Context, events: List<SecurityEvent>) {
        val arr = JSONArray()
        events.forEach { e ->
            arr.put(
                JSONObject()
                    .put("id", e.id)
                    .put("timestampMs", e.timestampMs)
                    .put("severity", e.severity.name)
                    .put("title", e.title)
                    .put("detail", e.detail)
            )
        }
        File(ctx.filesDir, FILE_SECURITY_LOG).writeText(arr.toString())
    }
}

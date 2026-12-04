package com.max.assistant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * Event Triggers & Automation engine supporting real Android triggers, countdown timers,
 * battery/charging announcements, avatar focus reaction, persistent rule storage, and logs.
 */
object AutomationEngine {

    enum class RuleType(
        val defaultTitle: String,
        val triggerSummary: String,
        val actionSummary: String,
        val permissionNote: String
    ) {
        AVATAR_LISTENING_FOCUS(
            defaultTitle = "Listening Avatar Focus",
            triggerSummary = "When MAX starts listening for a voice command",
            actionSummary = "Highlight animated aura, visualizer & golden ring",
            permissionNote = "No extra system permission required"
        ),
        POWER_CONNECTED_ANNOUNCE(
            defaultTitle = "Charging Connected Alert",
            triggerSummary = "When charger cable is plugged in while MAX/service runs",
            actionSummary = "Log event & speak charging status in Hindi/English",
            permissionNote = "Active while MAX UI or foreground ListenService is running"
        ),
        LOW_BATTERY_ALERT(
            defaultTitle = "Low Battery Warning",
            triggerSummary = "When battery drops to or below threshold while unplugged",
            actionSummary = "Notify user & record Watchman battery alert",
            permissionNote = "Requires POST_NOTIFICATIONS on Android 13+ for heads-up alerts"
        ),
        SCHEDULED_TIMER(
            defaultTitle = "Voice / Studio Countdown Timer",
            triggerSummary = "User-configured countdown or scheduled reminder",
            actionSummary = "Fire MAX notification + voice completion alert",
            permissionNote = "Requires POST_NOTIFICATIONS on Android 13+ for alert banner"
        ),
        QUICK_APP_SHORTCUT(
            defaultTitle = "Quick Voice App Shortcut",
            triggerSummary = "Run manually or match custom command phrase",
            actionSummary = "Launch configured app via UniversalAppLauncher",
            permissionNote = "Respects Android 10+ background activity launch rules"
        )
    }

    data class AutomationRule(
        val id: String = UUID.randomUUID().toString(),
        val type: RuleType,
        val title: String = type.defaultTitle,
        val enabled: Boolean = true,
        val parameter: String = ""
    )

    data class ExecutionLog(
        val id: String = UUID.randomUUID().toString(),
        val timestampMs: Long = System.currentTimeMillis(),
        val ruleTitle: String,
        val outcome: String,
        val succeeded: Boolean
    )

    private const val FILE_RULES = "max_automation_rules.json"
    private const val FILE_LOGS = "max_automation_logs.json"
    private const val CHANNEL_REMINDERS = "max_automation_reminders"
    private const val MAX_LOGS = 60

    private val lock = Any()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var activeTimerJob: Job? = null
    private var powerReceiver: BroadcastReceiver? = null
    private var lastLowBatteryAlertMs: Long = 0L

    fun loadRules(ctx: Context): List<AutomationRule> = synchronized(lock) {
        val file = File(ctx.filesDir, FILE_RULES)
        if (!file.isFile) {
            return defaultRules().also { writeRulesLocked(ctx, it) }
        }
        return try {
            val arr = JSONArray(file.readText())
            val parsed = (0 until arr.length()).mapNotNull { idx ->
                val obj = arr.optJSONObject(idx) ?: return@mapNotNull null
                val type = RuleType.entries.firstOrNull { it.name == obj.optString("type") }
                    ?: return@mapNotNull null
                AutomationRule(
                    id = obj.optString("id").ifBlank { UUID.randomUUID().toString() },
                    type = type,
                    title = obj.optString("title").ifBlank { type.defaultTitle },
                    enabled = obj.optBoolean("enabled", true),
                    parameter = obj.optString("parameter", "")
                )
            }
            parsed.ifEmpty { defaultRules() }
        } catch (_: Exception) {
            defaultRules()
        }
    }

    fun toggleRule(ctx: Context, id: String, enabled: Boolean) {
        synchronized(lock) {
            val updated = loadRules(ctx).map { if (it.id == id) it.copy(enabled = enabled) else it }
            writeRulesLocked(ctx, updated)
        }
    }

    fun updateRuleParameter(ctx: Context, id: String, parameter: String) {
        synchronized(lock) {
            val updated = loadRules(ctx).map { if (it.id == id) it.copy(parameter = parameter.trim()) else it }
            writeRulesLocked(ctx, updated)
        }
    }

    fun addCustomRule(ctx: Context, type: RuleType, title: String, parameter: String) {
        synchronized(lock) {
            val list = loadRules(ctx).toMutableList()
            list.add(
                0,
                AutomationRule(
                    type = type,
                    title = title.trim().ifBlank { type.defaultTitle },
                    enabled = true,
                    parameter = parameter.trim()
                )
            )
            writeRulesLocked(ctx, list)
        }
    }

    fun deleteRule(ctx: Context, id: String) {
        synchronized(lock) {
            val updated = loadRules(ctx).filterNot { it.id == id }
            writeRulesLocked(ctx, updated)
        }
    }

    fun loadLogs(ctx: Context): List<ExecutionLog> = synchronized(lock) {
        val file = File(ctx.filesDir, FILE_LOGS)
        if (!file.isFile) return emptyList()
        return try {
            val arr = JSONArray(file.readText())
            (0 until arr.length()).mapNotNull { idx ->
                val obj = arr.optJSONObject(idx) ?: return@mapNotNull null
                ExecutionLog(
                    id = obj.optString("id").ifBlank { UUID.randomUUID().toString() },
                    timestampMs = obj.optLong("timestampMs", 0L),
                    ruleTitle = obj.optString("ruleTitle"),
                    outcome = obj.optString("outcome"),
                    succeeded = obj.optBoolean("succeeded", true)
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun recordLog(ctx: Context, ruleTitle: String, outcome: String, succeeded: Boolean) {
        synchronized(lock) {
            val list = loadLogs(ctx).toMutableList()
            list.add(
                0,
                ExecutionLog(
                    ruleTitle = ruleTitle,
                    outcome = outcome,
                    succeeded = succeeded
                )
            )
            writeLogsLocked(ctx, list.take(MAX_LOGS))
        }
    }

    fun startCountdownReminder(
        ctx: Context,
        seconds: Int,
        label: String,
        onComplete: (String) -> Unit = {}
    ) {
        val clampedSec = seconds.coerceIn(3, 3600)
        val cleanLabel = label.trim().ifBlank { "MAX Reminder" }
        activeTimerJob?.cancel()
        recordLog(ctx, cleanLabel, "Countdown started for ${clampedSec}s", true)
        activeTimerJob = scope.launch {
            delay(clampedSec * 1000L)
            val msg = "$cleanLabel completed (${clampedSec}s)."
            postReminderNotification(ctx, cleanLabel, msg)
            recordLog(ctx, cleanLabel, msg, true)
            onComplete(msg)
        }
    }

    fun cancelActiveTimer(ctx: Context) {
        activeTimerJob?.cancel()
        activeTimerJob = null
        recordLog(ctx, "Countdown Timer", "Cancelled active timer", true)
    }

    fun triggerRuleManually(ctx: Context, rule: AutomationRule): String {
        val outcome = when (rule.type) {
            RuleType.AVATAR_LISTENING_FOCUS -> {
                MaxController.wave()
                "Triggered avatar focus pulse."
            }
            RuleType.POWER_CONNECTED_ANNOUNCE -> {
                val bat = DeviceControlManager.getStatusSnapshot(ctx).battery
                val msg = if (bat.levelPercent >= 0) {
                    "Battery ${bat.levelPercent}% · Charging=${bat.isCharging} (${bat.chargeSourceLabelEn})"
                } else {
                    "Battery status checked."
                }
                postReminderNotification(ctx, rule.title, msg)
                msg
            }
            RuleType.LOW_BATTERY_ALERT -> {
                val threshold = rule.parameter.toIntOrNull()?.coerceIn(5, 50) ?: 18
                val bat = DeviceControlManager.getStatusSnapshot(ctx).battery
                val msg = "Low battery check: ${bat.levelPercent}% (threshold $threshold%)."
                postReminderNotification(ctx, rule.title, msg)
                msg
            }
            RuleType.SCHEDULED_TIMER -> {
                val secs = rule.parameter.toIntOrNull()?.coerceIn(3, 3600) ?: 10
                startCountdownReminder(ctx, secs, rule.title) { msg ->
                    MaxController.speakAutomationAnnouncement(msg)
                }
                "Started ${secs}s timer (${rule.title})."
            }
            RuleType.QUICK_APP_SHORTCUT -> {
                val appQuery = rule.parameter.ifBlank { "Settings" }
                when (val res = PhoneActions.openAppDetailed(ctx, appQuery, isHindi = false)) {
                    is UniversalAppLauncher.LaunchOutcome.Launched -> "Opened ${res.appLabel}"
                    is UniversalAppLauncher.LaunchOutcome.BlockedByBackgroundRestriction ->
                        "Android background launch restriction posted notification for ${res.appLabel}"
                    is UniversalAppLauncher.LaunchOutcome.Ambiguous ->
                        "Multiple matching apps found for '$appQuery'"
                    is UniversalAppLauncher.LaunchOutcome.Disabled ->
                        "Failed: ${res.appLabel} is disabled"
                    is UniversalAppLauncher.LaunchOutcome.NoLauncherActivity ->
                        "Failed: ${res.appLabel} has no launcher screen"
                    is UniversalAppLauncher.LaunchOutcome.NotInstalled,
                    is UniversalAppLauncher.LaunchOutcome.LaunchFailed ->
                        "Failed: Could not resolve launchable app '$appQuery'"
                }
            }
        }
        val ok = !outcome.startsWith("Failed:")
        recordLog(ctx, rule.title, outcome, ok)
        return outcome
    }

    fun registerBatteryPowerReceiver(
        ctx: Context,
        onEventMessage: (String) -> Unit
    ) {
        if (powerReceiver != null) return
        val appCtx = ctx.applicationContext
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                val c = context ?: return
                val rules = loadRules(c)
                when (intent?.action) {
                    Intent.ACTION_POWER_CONNECTED -> {
                        val rule = rules.firstOrNull {
                            it.type == RuleType.POWER_CONNECTED_ANNOUNCE && it.enabled
                        } ?: return
                        val bat = DeviceControlManager.getStatusSnapshot(c).battery
                        val msg = if (bat.levelPercent >= 0) {
                            "Charger connected (${bat.levelPercent}%)."
                        } else {
                            "Charger connected."
                        }
                        recordLog(c, rule.title, msg, true)
                        onEventMessage(msg)
                    }
                    Intent.ACTION_BATTERY_CHANGED -> {
                        val rule = rules.firstOrNull {
                            it.type == RuleType.LOW_BATTERY_ALERT && it.enabled
                        } ?: return
                        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
                        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
                        val pct = if (level >= 0) (level * 100) / scale else -1
                        val threshold = rule.parameter.toIntOrNull()?.coerceIn(5, 50)
                            ?: MaxPreferenceStore(c).loadPersonalization().lowBatteryAlertThreshold
                        val now = System.currentTimeMillis()
                        if (pct in 1..threshold && !plugged && (now - lastLowBatteryAlertMs) > 15 * 60 * 1000L) {
                            lastLowBatteryAlertMs = now
                            val msg = "Low battery alert: $pct% remaining."
                            postReminderNotification(c, rule.title, msg)
                            recordLog(c, rule.title, msg, true)
                            WatchmanSecurityManager.recordSecurityEvent(
                                c,
                                WatchmanSecurityManager.EventSeverity.WARNING,
                                "Low Battery Alert ($pct%)",
                                "Plug in your charger to prevent background assistant shutdown."
                            )
                            onEventMessage(msg)
                        }
                    }
                }
            }
        }
        try {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_POWER_CONNECTED)
                addAction(Intent.ACTION_BATTERY_CHANGED)
            }
            appCtx.registerReceiver(receiver, filter)
            powerReceiver = receiver
        } catch (_: Exception) {
        }
    }

    fun unregisterBatteryPowerReceiver(ctx: Context) {
        powerReceiver?.let {
            runCatching { ctx.applicationContext.unregisterReceiver(it) }
            powerReceiver = null
        }
    }

    fun postReminderNotification(ctx: Context, title: String, message: String) {
        runCatching {
            val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_REMINDERS,
                    "MAX Reminders & Automation",
                    NotificationManager.IMPORTANCE_DEFAULT
                )
            )
            val notification = Notification.Builder(ctx, CHANNEL_REMINDERS)
                .setContentTitle(title)
                .setContentText(message)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setAutoCancel(true)
                .build()
            nm.notify((System.currentTimeMillis() % 10000L).toInt() + 200, notification)
        }
    }

    fun exportRulesJson(ctx: Context): JSONArray {
        val arr = JSONArray()
        loadRules(ctx).forEach { r ->
            arr.put(
                JSONObject()
                    .put("id", r.id)
                    .put("type", r.type.name)
                    .put("title", r.title)
                    .put("enabled", r.enabled)
                    .put("parameter", r.parameter)
            )
        }
        return arr
    }

    fun importRulesJson(ctx: Context, arr: JSONArray) {
        synchronized(lock) {
            val parsed = (0 until arr.length()).mapNotNull { idx ->
                val obj = arr.optJSONObject(idx) ?: return@mapNotNull null
                val type = RuleType.entries.firstOrNull { it.name == obj.optString("type") }
                    ?: return@mapNotNull null
                AutomationRule(
                    id = obj.optString("id").ifBlank { UUID.randomUUID().toString() },
                    type = type,
                    title = obj.optString("title").ifBlank { type.defaultTitle },
                    enabled = obj.optBoolean("enabled", true),
                    parameter = obj.optString("parameter", "")
                )
            }
            if (parsed.isNotEmpty()) writeRulesLocked(ctx, parsed)
        }
    }

    private fun defaultRules(): List<AutomationRule> = listOf(
        AutomationRule(id = "rule_focus", type = RuleType.AVATAR_LISTENING_FOCUS, enabled = true),
        AutomationRule(id = "rule_power", type = RuleType.POWER_CONNECTED_ANNOUNCE, enabled = true),
        AutomationRule(id = "rule_battery", type = RuleType.LOW_BATTERY_ALERT, enabled = true, parameter = "18"),
        AutomationRule(id = "rule_timer", type = RuleType.SCHEDULED_TIMER, enabled = true, parameter = "15")
    )

    private fun writeRulesLocked(ctx: Context, list: List<AutomationRule>) {
        val arr = JSONArray()
        list.forEach { r ->
            arr.put(
                JSONObject()
                    .put("id", r.id)
                    .put("type", r.type.name)
                    .put("title", r.title)
                    .put("enabled", r.enabled)
                    .put("parameter", r.parameter)
            )
        }
        File(ctx.filesDir, FILE_RULES).writeText(arr.toString())
    }

    private fun writeLogsLocked(ctx: Context, logs: List<ExecutionLog>) {
        val arr = JSONArray()
        logs.forEach { l ->
            arr.put(
                JSONObject()
                    .put("id", l.id)
                    .put("timestampMs", l.timestampMs)
                    .put("ruleTitle", l.ruleTitle)
                    .put("outcome", l.outcome)
                    .put("succeeded", l.succeeded)
            )
        }
        File(ctx.filesDir, FILE_LOGS).writeText(arr.toString())
    }
}

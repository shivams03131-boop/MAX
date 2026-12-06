package com.max.assistant

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.max.assistant.ui.theme.MaxErrorSoft
import com.max.assistant.ui.theme.MaxGardenGreen
import com.max.assistant.ui.theme.MaxPrimary
import com.max.assistant.ui.theme.MaxSecondary
import com.max.assistant.ui.theme.MaxSurface
import com.max.assistant.ui.theme.MaxSurfaceVariant

enum class GuardianSubTab(val label: String) {
    VOICE_GUARDIAN("Voice Guardian"),
    WATCHMAN("Watchman Security"),
    AUTOMATION("Automation")
}

@Composable
fun GuardianHubScreen(
    uiState: MaxController.UiState,
    initialSubTab: GuardianSubTab = GuardianSubTab.VOICE_GUARDIAN,
    onEmergencyStopListening: () -> Unit,
    onUpdatePersonalization: (AssistantPersonalization) -> Unit,
    onRequestCallScreeningRole: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    var activeTab by remember(initialSubTab) { mutableStateOf(initialSubTab) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
            .testTag("guardian_hub_screen"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "Guardian · Security & Automation",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            GuardianSubTab.entries.forEach { tab ->
                FilterChip(
                    selected = activeTab == tab,
                    onClick = { activeTab = tab },
                    label = { Text(tab.label) },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("guardian_tab_${tab.name}")
                )
            }
        }

        when (activeTab) {
            GuardianSubTab.VOICE_GUARDIAN -> VoiceGuardianPane(
                uiState = uiState,
                onEmergencyStopListening = onEmergencyStopListening,
                onUpdatePersonalization = onUpdatePersonalization
            )
            GuardianSubTab.WATCHMAN -> WatchmanSecurityPane(
                personalization = uiState.personalization,
                callScreeningRoleHeld = uiState.callScreeningRoleHeld,
                readPhoneStateGranted = uiState.readPhoneStateGranted,
                onUpdatePersonalization = onUpdatePersonalization,
                onRequestCallScreeningRole = onRequestCallScreeningRole
            )
            GuardianSubTab.AUTOMATION -> AutomationStudioPane()
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VoiceGuardianPane(
    uiState: MaxController.UiState,
    onEmergencyStopListening: () -> Unit,
    onUpdatePersonalization: (AssistantPersonalization) -> Unit
) {
    val ctx = LocalContext.current
    var history by remember { mutableStateOf(VoiceGuardianStore.loadHistory(ctx)) }
    val diag = remember(uiState.conversationOn, uiState.wakeWordOn, uiState.personalization, history) {
        VoiceGuardianStore.inspectDiagnostics(ctx, uiState.wakeWordOn, uiState.batteryOptimizationIgnored)
    }
    var newPhrase by remember { mutableStateOf("") }

    Surface(color = MaxSurface, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Voice Health Diagnostics", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(
                "Mic Permission: ${if (diag.micGranted) "Granted" else "Missing"} · Speech Service: ${if (diag.speechRecognizerAvailable) "Ready" else "Unavailable"}",
                style = MaterialTheme.typography.bodySmall
            )
            Text(
                "Foreground Service: ${if (diag.listenServiceRunning) "Running" else "Stopped"} · Wake Gate: ${if (diag.wakeWordEnabled) "Active" else "Direct"}",
                style = MaterialTheme.typography.bodySmall
            )
            Text(
                "Commands Logged: ${diag.totalCommands} (Failures: ${diag.failedCommands})",
                style = MaterialTheme.typography.labelSmall,
                color = MaxSecondary
            )
        }
    }

    Button(
        onClick = {
            onEmergencyStopListening()
            VoiceGuardianStore.recordCommand(ctx, "Emergency Stop Button", "Stopped listening immediately", true)
            history = VoiceGuardianStore.loadHistory(ctx)
        },
        colors = ButtonDefaults.buttonColors(containerColor = MaxErrorSoft),
        modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp).testTag("voice_guardian_emergency_stop")
    ) {
        Icon(Icons.Filled.StopCircle, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text("Emergency Stop Listening")
    }

    Surface(color = MaxSurface, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Wake-Word Phrases", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                uiState.personalization.wakePhrases.forEach { phrase ->
                    FilterChip(
                        selected = true,
                        onClick = {
                            if (uiState.personalization.wakePhrases.size > 1) {
                                onUpdatePersonalization(
                                    uiState.personalization.copy(
                                        wakePhrases = uiState.personalization.wakePhrases - phrase
                                    )
                                )
                            }
                        },
                        label = { Text("$phrase ×") },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = newPhrase,
                    onValueChange = { newPhrase = it },
                    label = { Text("Add wake phrase (e.g. Namaste MAX)") },
                    modifier = Modifier.weight(1f),
                    singleLine = true
                )
                Button(
                    onClick = {
                        val clean = newPhrase.trim()
                        if (clean.isNotEmpty()) {
                            onUpdatePersonalization(
                                uiState.personalization.copy(
                                    wakePhrases = uiState.personalization.wakePhrases + clean
                                )
                            )
                            newPhrase = ""
                        }
                    },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text("Add") }
            }
        }
    }

    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text("Voice Command & Failure Log (${history.size})", style = MaterialTheme.typography.titleMedium, color = MaxSecondary)
        OutlinedButton(
            onClick = {
                VoiceGuardianStore.clearHistory(ctx)
                history = emptyList()
            },
            modifier = Modifier.heightIn(min = 48.dp)
        ) { Text("Clear") }
    }

    history.take(30).forEach { item ->
        Surface(color = MaxSurface, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    item.heardText,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (item.succeeded) MaxPrimary else MaxErrorSoft
                )
                Text("Route: ${item.outcomeLabel}", style = MaterialTheme.typography.labelSmall)
                if (item.errorDetail.isNotBlank()) {
                    Text(item.errorDetail, style = MaterialTheme.typography.labelSmall, color = MaxErrorSoft)
                }
            }
        }
    }
}

@Composable
private fun WatchmanSecurityPane(
    personalization: AssistantPersonalization,
    callScreeningRoleHeld: Boolean,
    readPhoneStateGranted: Boolean,
    onUpdatePersonalization: (AssistantPersonalization) -> Unit,
    onRequestCallScreeningRole: () -> Unit = {}
) {
    val ctx = LocalContext.current
    val activity = ctx as? Activity
    val audit = remember(callScreeningRoleHeld, readPhoneStateGranted) {
        WatchmanSecurityManager.auditPermissions(ctx)
    }
    var events by remember { mutableStateOf(WatchmanSecurityManager.loadSecurityEvents(ctx)) }
    val lockAvail = remember { BiometricLockHelper.inspectAvailability(ctx) }
    var lockFeedback by remember { mutableStateOf<String?>(null) }

    val credLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        lockFeedback = if (res.resultCode == Activity.RESULT_OK) {
            "Device PIN/Biometric verification passed."
        } else {
            "Device credential verification cancelled."
        }
    }

    fun openSystemPerm(action: String) {
        if (action == "CALL_SCREENING") {
            onRequestCallScreeningRole()
            return
        }
        val intent = when (action) {
            "ACCESSIBILITY" -> Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            "NOTIFICATION_LISTENER" -> Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            "WRITE_SETTINGS" -> Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${ctx.packageName}"))
            "DND_POLICY" -> Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
            "BATTERY" -> Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
            "APP_NOTIFICATIONS" -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
            else -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))
        }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { ctx.startActivity(intent) }
    }

    Surface(color = MaxSurfaceVariant, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Filled.Lock, contentDescription = null, tint = MaxPrimary, modifier = Modifier.size(18.dp))
                        Text("MAX App Lock", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    }
                    Text(lockAvail.statusSummary, style = MaterialTheme.typography.labelSmall)
                }
                Switch(
                    checked = personalization.appLockEnabled,
                    onCheckedChange = { enabled ->
                        onUpdatePersonalization(personalization.copy(appLockEnabled = enabled))
                        WatchmanSecurityManager.recordSecurityEvent(
                            ctx,
                            WatchmanSecurityManager.EventSeverity.INFO,
                            if (enabled) "App Lock Enabled" else "App Lock Disabled",
                            "User updated App Lock protection setting."
                        )
                        events = WatchmanSecurityManager.loadSecurityEvents(ctx)
                    },
                    modifier = Modifier.testTag("watchman_applock_switch")
                )
            }
            if (activity != null && lockAvail.hasStrongBiometricOrCredential) {
                OutlinedButton(
                    onClick = {
                        BiometricLockHelper.authenticate(
                            activity = activity,
                            title = "Verify MAX App Lock",
                            subtitle = "Confirm device biometric or screen PIN",
                            onSuccess = { lockFeedback = "Verified biometric/credential unlock successfully." },
                            onFailure = { err ->
                                lockFeedback = err
                                WatchmanSecurityManager.recordSecurityEvent(ctx, WatchmanSecurityManager.EventSeverity.WARNING, "Lock Test Cancelled", err)
                                events = WatchmanSecurityManager.loadSecurityEvents(ctx)
                            },
                            onLaunchCredentialIntent = { credLauncher.launch(it) }
                        )
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) { Text("Test Biometric / PIN Prompt") }
            }
            lockFeedback?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaxPrimary) }
        }
    }

    Text("Permission Audit (${audit.count { it.granted }}/${audit.size} Granted)", style = MaterialTheme.typography.titleMedium, color = MaxSecondary)
    audit.forEach { perm ->
        Surface(
            color = MaxSurface,
            shape = RoundedCornerShape(12.dp),
            onClick = { openSystemPerm(perm.settingsAction) },
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(
                    imageVector = if (perm.granted) Icons.Filled.CheckCircle else Icons.Filled.Warning,
                    contentDescription = null,
                    tint = if (perm.granted) MaxGardenGreen else MaxPrimary,
                    modifier = Modifier.size(20.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(perm.title, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                    Text(perm.purpose, style = MaterialTheme.typography.labelSmall, color = MaxSecondary)
                }
                Text(if (perm.granted) "Granted" else "Settings", style = MaterialTheme.typography.labelSmall, color = MaxPrimary)
            }
        }
    }

    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text("Security Event History (${events.size})", style = MaterialTheme.typography.titleMedium, color = MaxSecondary)
        OutlinedButton(onClick = {
            WatchmanSecurityManager.clearSecurityEvents(ctx)
            events = emptyList()
        }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Clear") }
    }
    events.take(25).forEach { ev ->
        Surface(color = MaxSurface, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
            Row(modifier = Modifier.padding(10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(
                    Icons.Filled.Security,
                    contentDescription = null,
                    tint = if (ev.severity == WatchmanSecurityManager.EventSeverity.WARNING) MaxPrimary else MaxGardenGreen,
                    modifier = Modifier.size(18.dp)
                )
                Column {
                    Text(ev.title, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                    Text(ev.detail, style = MaterialTheme.typography.labelSmall, color = MaxSecondary)
                }
            }
        }
    }
}

@Composable
private fun AutomationStudioPane() {
    val ctx = LocalContext.current
    var rules by remember { mutableStateOf(AutomationEngine.loadRules(ctx)) }
    var logs by remember { mutableStateOf(AutomationEngine.loadLogs(ctx)) }
    var statusMsg by remember { mutableStateOf<String?>(null) }
    var customShortcutApp by remember { mutableStateOf("") }
    var timerSec by remember { mutableStateOf("10") }

    Surface(color = MaxSurfaceVariant, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Quick Countdown Timer", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = timerSec,
                    onValueChange = { timerSec = it.filter(Char::isDigit) },
                    label = { Text("Seconds") },
                    modifier = Modifier.weight(1f),
                    singleLine = true
                )
                Button(
                    onClick = {
                        val s = timerSec.toIntOrNull()?.coerceIn(3, 3600) ?: 10
                        AutomationEngine.startCountdownReminder(ctx, s, "MAX Timer") { msg ->
                            statusMsg = msg
                            logs = AutomationEngine.loadLogs(ctx)
                        }
                        logs = AutomationEngine.loadLogs(ctx)
                        statusMsg = "Timer started for ${s}s."
                    },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("automation_start_timer_button")
                ) {
                    Icon(Icons.Filled.Timer, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Start")
                }
            }
        }
    }

    Surface(color = MaxSurface, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Add Quick App Launch Rule", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = customShortcutApp,
                    onValueChange = { customShortcutApp = it },
                    label = { Text("App name (e.g. YouTube, Camera)") },
                    modifier = Modifier.weight(1f),
                    singleLine = true
                )
                OutlinedButton(
                    onClick = {
                        val appName = customShortcutApp.trim()
                        if (appName.isNotEmpty()) {
                            AutomationEngine.addCustomRule(
                                ctx,
                                AutomationEngine.RuleType.QUICK_APP_SHORTCUT,
                                "Open $appName",
                                appName
                            )
                            customShortcutApp = ""
                            rules = AutomationEngine.loadRules(ctx)
                        }
                    },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text("Add")
                }
            }
        }
    }

    statusMsg?.let { msg ->
        Surface(color = MaxSurfaceVariant, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
            Text(msg, style = MaterialTheme.typography.bodySmall, color = MaxPrimary, modifier = Modifier.padding(10.dp))
        }
    }

    rules.forEach { rule ->
        Surface(color = MaxSurface, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Bolt, contentDescription = null, tint = MaxPrimary, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(rule.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text(rule.type.triggerSummary, style = MaterialTheme.typography.labelSmall)
                    }
                    Switch(
                        checked = rule.enabled,
                        onCheckedChange = { on ->
                            AutomationEngine.toggleRule(ctx, rule.id, on)
                            rules = AutomationEngine.loadRules(ctx)
                        }
                    )
                }
                Text("Action: ${rule.type.actionSummary}", style = MaterialTheme.typography.bodySmall, color = MaxSecondary)
                Text(rule.type.permissionNote, style = MaterialTheme.typography.labelSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            statusMsg = AutomationEngine.triggerRuleManually(ctx, rule)
                            logs = AutomationEngine.loadLogs(ctx)
                        },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    ) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Run Trigger")
                    }
                    IconButton(
                        onClick = {
                            AutomationEngine.deleteRule(ctx, rule.id)
                            rules = AutomationEngine.loadRules(ctx)
                        },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(Icons.Filled.Delete, contentDescription = "Delete rule")
                    }
                }
            }
        }
    }

    Text("Automation Execution Log (${logs.size})", style = MaterialTheme.typography.titleMedium, color = MaxSecondary)
    logs.take(20).forEach { log ->
        Surface(color = MaxSurface, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(10.dp)) {
                Text(log.ruleTitle, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, color = if (log.succeeded) MaxPrimary else MaxErrorSoft)
                Text(log.outcome, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

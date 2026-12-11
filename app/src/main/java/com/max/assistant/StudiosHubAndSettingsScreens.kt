package com.max.assistant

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
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.BusinessCenter
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.max.assistant.ui.theme.MaxPrimary
import com.max.assistant.ui.theme.MaxSecondary
import com.max.assistant.ui.theme.MaxSurface
import com.max.assistant.ui.theme.MaxSurfaceVariant
import kotlin.math.roundToInt

enum class StudioDestination {
    MIND,
    MEMORY_DASHBOARD,
    BACKUP,
    IMAGE_GEN,
    SCANNER_OCR,
    SOCIAL_STUDIO,
    MARKETING_STUDIO,
    CODING_STUDIO,
    AUTOMATION
}

@Composable
fun StudiosHubScreen(
    onOpenStudio: (StudioDestination) -> Unit,
    onOpenDeviceControls: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
            .testTag("studios_hub_screen"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = "MAX Studios & Intelligence",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "All creative, productivity, memory, OCR & automation tools powered cleanly on Android & Gemini.",
            style = MaterialTheme.typography.bodySmall,
            color = MaxSecondary
        )

        StudioCardItem(
            title = "AI Image Studio",
            subtitle = "Generate & edit PNGs via Gemini Image model + SAF export",
            icon = Icons.Filled.AutoAwesome,
            tag = "hub_card_image_gen",
            onClick = { onOpenStudio(StudioDestination.IMAGE_GEN) }
        )
        StudioCardItem(
            title = "Camera & OCR Scanner",
            subtitle = "Extract Hindi + English text via ML Kit + Gemini summary",
            icon = Icons.Filled.DocumentScanner,
            tag = "hub_card_scanner",
            onClick = { onOpenStudio(StudioDestination.SCANNER_OCR) }
        )
        StudioCardItem(
            title = "MAX AI Mind · Memory & Chat",
            subtitle = "Searchable chat history, AI summary & secret-protected memories",
            icon = Icons.Filled.Psychology,
            tag = "hub_card_mind",
            onClick = { onOpenStudio(StudioDestination.MIND) }
        )
        StudioCardItem(
            title = "Identity & Memory Dashboard",
            subtitle = "My Name, Preferred Name, People I Know & JSON export/import",
            icon = Icons.Filled.Psychology,
            tag = "hub_card_memory_dashboard",
            onClick = { onOpenStudio(StudioDestination.MEMORY_DASHBOARD) }
        )
        StudioCardItem(
            title = "Website & Coding Studio",
            subtitle = "HTML/CSS/JS live WebView preview, Kotlin helper & .html export",
            icon = Icons.Filled.Code,
            tag = "hub_card_coding",
            onClick = { onOpenStudio(StudioDestination.CODING_STUDIO) }
        )
        StudioCardItem(
            title = "Social Media Studio",
            subtitle = "Instagram/Facebook/YouTube drafts, hashtags, calendar & Share",
            icon = Icons.Filled.Campaign,
            tag = "hub_card_social",
            onClick = { onOpenStudio(StudioDestination.SOCIAL_STUDIO) }
        )
        StudioCardItem(
            title = "Marketing & Business Studio",
            subtitle = "Business profile, Gemini campaign ideas & manual metrics log",
            icon = Icons.Filled.BusinessCenter,
            tag = "hub_card_marketing",
            onClick = { onOpenStudio(StudioDestination.MARKETING_STUDIO) }
        )
        StudioCardItem(
            title = "Backup & Restore",
            subtitle = "SHA-256 verified backups, storage audit & SAF JSON export/import",
            icon = Icons.Filled.Backup,
            tag = "hub_card_backup",
            onClick = { onOpenStudio(StudioDestination.BACKUP) }
        )
        StudioCardItem(
            title = "Event Triggers & Automation",
            subtitle = "Countdown timers, charging alerts, battery warnings & shortcuts",
            icon = Icons.Filled.Bolt,
            tag = "hub_card_automation",
            onClick = { onOpenStudio(StudioDestination.AUTOMATION) }
        )
        StudioCardItem(
            title = "Device Controls & Apps",
            subtitle = "Flashlight, Wi-Fi, Bluetooth, Volume, Brightness & App Launcher",
            icon = Icons.Filled.Tune,
            tag = "hub_card_device_controls",
            onClick = onOpenDeviceControls
        )
    }
}

@Composable
private fun StudioCardItem(
    title: String,
    subtitle: String,
    icon: ImageVector,
    tag: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        color = MaxSurface,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .testTag(tag)
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                color = MaxSurfaceVariant,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.size(44.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaxPrimary,
                    modifier = Modifier.padding(10.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaxSecondary)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    uiState: MaxController.UiState,
    onUpdatePersonalization: (AssistantPersonalization) -> Unit,
    onUpdateUserIdentity: (UserIdentityStore.UserIdentityProfile) -> UserIdentityStore.SaveOutcome<UserIdentityStore.UserIdentityProfile> = {
        UserIdentityStore.SaveOutcome.Saved(it)
    },
    onResetUserIdentity: () -> UserIdentityStore.UserIdentityProfile = {
        UserIdentityStore.UserIdentityProfile()
    },
    onToggleLanguage: () -> Unit,
    onOpenPersonalityRgb: () -> Unit,
    onOpenVoiceSettings: () -> Unit,
    onOpenAvatarPack: () -> Unit,
    onOpenMind: () -> Unit,
    onOpenMemoryDashboard: () -> Unit = onOpenMind,
    onOpenBackup: () -> Unit,
    onOpenWatchman: () -> Unit,
    onRequestCallScreeningRole: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val p = uiState.personalization
    val savedIdentity = uiState.userIdentity
    var fullNameInput by remember(savedIdentity) { mutableStateOf(savedIdentity.fullName) }
    var preferredNameInput by remember(savedIdentity) { mutableStateOf(savedIdentity.preferredName) }
    var nicknameInput by remember(savedIdentity) { mutableStateOf(savedIdentity.nickname) }
    var pronunciationInput by remember(savedIdentity) { mutableStateOf(savedIdentity.pronunciation) }
    var assistantNameInput by remember(savedIdentity) { mutableStateOf(savedIdentity.resolvedAssistantName()) }
    var langPrefInput by remember(savedIdentity) { mutableStateOf(savedIdentity.languagePreference) }
    var addressModeInput by remember(savedIdentity) { mutableStateOf(savedIdentity.addressMode) }
    var isEditingProfile by remember(savedIdentity) {
        mutableStateOf(
            !savedIdentity.hasAnyName() &&
                savedIdentity.resolvedAssistantName() == UserIdentityStore.DEFAULT_ASSISTANT_NAME
        )
    }
    var identityFeedback by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
            .testTag("settings_screen"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Settings & Personalization", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)

        Surface(
            color = MaxSurface,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth().testTag("settings_identity_card")
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val activeDisplay = savedIdentity.activeDisplayName()
                val activeAiName = savedIdentity.resolvedAssistantName()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "Personal Profile Settings",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = if (activeDisplay.isNotBlank()) {
                                "AI: $activeAiName · Addressing you as: $activeDisplay"
                            } else {
                                "AI Name: $activeAiName · Set your name & customize your assistant"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaxSecondary
                        )
                    }
                    if (!isEditingProfile) {
                        OutlinedButton(
                            onClick = { isEditingProfile = true },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("identity_edit_button")
                        ) {
                            Text("Edit")
                        }
                    }
                }

                if (!isEditingProfile) {
                    Surface(
                        color = MaxSurfaceVariant,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth().testTag("identity_saved_summary")
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                "My Name: ${savedIdentity.fullName.ifBlank { "Not set" }}",
                                style = MaterialTheme.typography.bodySmall
                            )
                            Text(
                                "Assistant Name: $activeAiName",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaxPrimary
                            )
                            Text(
                                "Nickname: ${savedIdentity.nickname.ifBlank { "Not set" }}",
                                style = MaterialTheme.typography.bodySmall
                            )
                            Text(
                                "Language: ${savedIdentity.languagePreference.labelEn}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaxSecondary
                            )
                        }
                    }
                } else {
                    OutlinedTextField(
                        value = fullNameInput,
                        onValueChange = { fullNameInput = it },
                        label = { Text("My Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("identity_full_name_input")
                    )
                    OutlinedTextField(
                        value = assistantNameInput,
                        onValueChange = { assistantNameInput = it },
                        label = { Text("Assistant Name (e.g. MAX, SONA, JARVIS)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("assistant_name_input")
                    )
                    Text(
                        "Quick Assistant Names",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        UserIdentityStore.ASSISTANT_NAME_PRESETS.forEach { preset ->
                            FilterChip(
                                selected = assistantNameInput.trim().equals(preset, ignoreCase = true),
                                onClick = { assistantNameInput = preset },
                                label = { Text(preset) },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("assistant_preset_$preset")
                            )
                        }
                    }
                    OutlinedTextField(
                        value = preferredNameInput,
                        onValueChange = { preferredNameInput = it },
                        label = { Text("Preferred Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("identity_preferred_name_input")
                    )
                    OutlinedTextField(
                        value = nicknameInput,
                        onValueChange = { nicknameInput = it },
                        label = { Text("Nickname") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("identity_nickname_input")
                    )
                    OutlinedTextField(
                        value = pronunciationInput,
                        onValueChange = { pronunciationInput = it },
                        label = { Text("Name Pronunciation (e.g. शिवम / Shi-vam)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("identity_pronunciation_input")
                    )
                    Text("Language Preference", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        UserIdentityStore.LanguagePreference.entries.forEach { lang ->
                            FilterChip(
                                selected = langPrefInput == lang,
                                onClick = { langPrefInput = lang },
                                label = { Text(lang.labelEn) },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("identity_lang_${lang.name}")
                            )
                        }
                    }
                    Text("How $activeAiName should address me", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        UserIdentityStore.AddressMode.entries.forEach { mode ->
                            FilterChip(
                                selected = addressModeInput == mode,
                                onClick = { addressModeInput = mode },
                                label = { Text(mode.labelEn) },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("identity_addr_${mode.name}")
                            )
                        }
                    }
                }

                identityFeedback?.let { msg ->
                    Surface(color = MaxSurfaceVariant, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Text(msg, style = MaterialTheme.typography.bodySmall, color = MaxPrimary, modifier = Modifier.padding(8.dp))
                    }
                }
                if (isEditingProfile) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                val nextProfile = savedIdentity.copy(
                                    fullName = fullNameInput,
                                    preferredName = preferredNameInput,
                                    nickname = nicknameInput,
                                    pronunciation = pronunciationInput,
                                    assistantName = assistantNameInput.trim().ifBlank {
                                        UserIdentityStore.DEFAULT_ASSISTANT_NAME
                                    },
                                    languagePreference = langPrefInput,
                                    addressMode = addressModeInput,
                                    confirmedName = preferredNameInput.isNotBlank() ||
                                        fullNameInput.isNotBlank() ||
                                        nicknameInput.isNotBlank()
                                )
                                when (val outcome = onUpdateUserIdentity(nextProfile)) {
                                    is UserIdentityStore.SaveOutcome.Saved -> {
                                        isEditingProfile = false
                                        identityFeedback = "Profile saved (${outcome.data.resolvedAssistantName()} · ${outcome.data.activeDisplayName().ifBlank { "Ready" }})."
                                    }
                                    is UserIdentityStore.SaveOutcome.BlockedSensitive ->
                                        identityFeedback = outcome.reason
                                    is UserIdentityStore.SaveOutcome.Invalid ->
                                        identityFeedback = outcome.reason
                                }
                            },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("identity_save_button")
                        ) {
                            Text("Save Profile")
                        }
                        OutlinedButton(
                            onClick = {
                                val defaults = onResetUserIdentity()
                                fullNameInput = defaults.fullName
                                preferredNameInput = defaults.preferredName
                                nicknameInput = defaults.nickname
                                pronunciationInput = defaults.pronunciation
                                assistantNameInput = defaults.resolvedAssistantName()
                                langPrefInput = defaults.languagePreference
                                addressModeInput = defaults.addressMode
                                isEditingProfile = true
                                identityFeedback = "Profile reset to default (${defaults.resolvedAssistantName()})."
                            },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("identity_reset_button")
                        ) {
                            Text("Reset")
                        }
                    }
                } else {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                val defaults = onResetUserIdentity()
                                fullNameInput = defaults.fullName
                                preferredNameInput = defaults.preferredName
                                nicknameInput = defaults.nickname
                                pronunciationInput = defaults.pronunciation
                                assistantNameInput = defaults.resolvedAssistantName()
                                langPrefInput = defaults.languagePreference
                                addressModeInput = defaults.addressMode
                                isEditingProfile = true
                                identityFeedback = "Profile reset to default (${defaults.resolvedAssistantName()})."
                            },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("identity_reset_button")
                        ) {
                            Text("Reset Profile")
                        }
                    }
                }
                OutlinedButton(
                    onClick = onOpenMemoryDashboard,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("settings_open_memory_dashboard")
                ) {
                    Text("Memory & Web Sync Dashboard")
                }
            }
        }

        Surface(color = MaxSurface, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Character Mode", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                CharacterStyle.entries.forEach { style ->
                    FilterChip(
                        selected = p.characterStyle == style,
                        onClick = {
                            onUpdatePersonalization(p.copy(characterStyle = style))
                        },
                        label = {
                            Column(modifier = Modifier.padding(vertical = 4.dp)) {
                                Text(style.titleEn, fontWeight = FontWeight.SemiBold)
                                Text(style.subtitleEn, style = MaterialTheme.typography.labelSmall)
                            }
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("settings_char_${style.name}")
                    )
                }
                OutlinedButton(onClick = onOpenAvatarPack, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text("Inspect Live2D Cubism (.moc3) & Concept Sheet")
                }
            }
        }

        Surface(color = MaxSurface, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Animated Background Environment", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BackgroundTheme.entries.forEach { bg ->
                        FilterChip(
                            selected = p.backgroundTheme == bg,
                            onClick = { onUpdatePersonalization(p.copy(backgroundTheme = bg)) },
                            label = { Text(bg.titleEn) },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("settings_bg_${bg.name}")
                        )
                    }
                }
            }
        }

        Surface(color = MaxSurface, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Personality, Voice & RGB Edge Light", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text("Active Personality: ${uiState.personalityMode.titleEn} · Edge Light: ${if (uiState.rgbSettings.enabled) uiState.rgbSettings.theme.displayName else "Off"}", style = MaterialTheme.typography.bodySmall, color = MaxSecondary)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onOpenPersonalityRgb, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                        Text("Personality & RGB")
                    }
                    OutlinedButton(onClick = onOpenVoiceSettings, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                        Text("Voice & Pitch")
                    }
                }
                OutlinedButton(onClick = onToggleLanguage, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text("Switch Speech Language (Current: ${uiState.langLabel})")
                }
            }
        }

        Surface(color = MaxSurface, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Privacy, Security & Automation", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Biometric / Device PIN App Lock", style = MaterialTheme.typography.bodyMedium)
                        Text("Require screen lock on app resume", style = MaterialTheme.typography.labelSmall, color = MaxSecondary)
                    }
                    Switch(
                        checked = p.appLockEnabled,
                        onCheckedChange = { onUpdatePersonalization(p.copy(appLockEnabled = it)) },
                        modifier = Modifier.testTag("settings_applock_switch")
                    )
                }
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Daily Local Auto-Backup", style = MaterialTheme.typography.bodyMedium)
                        Text("Keep SHA-256 verified daily snapshot", style = MaterialTheme.typography.labelSmall, color = MaxSecondary)
                    }
                    Switch(
                        checked = p.scheduledBackupEnabled,
                        onCheckedChange = { onUpdatePersonalization(p.copy(scheduledBackupEnabled = it)) }
                    )
                }
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Watchman Security & Battery Alerts", style = MaterialTheme.typography.bodyMedium)
                        Text("Alert threshold: ${p.lowBatteryAlertThreshold}%", style = MaterialTheme.typography.labelSmall, color = MaxSecondary)
                    }
                    Switch(
                        checked = p.watchmanAlertsEnabled,
                        onCheckedChange = { onUpdatePersonalization(p.copy(watchmanAlertsEnabled = it)) }
                    )
                }
                Slider(
                    value = p.lowBatteryAlertThreshold.toFloat(),
                    onValueChange = { onUpdatePersonalization(p.copy(lowBatteryAlertThreshold = it.roundToInt())) },
                    valueRange = 5f..40f
                )
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Incoming Call Voice Announcements", style = MaterialTheme.typography.bodyMedium)
                        Text("Speak caller name or number when phone rings", style = MaterialTheme.typography.labelSmall, color = MaxSecondary)
                    }
                    Switch(
                        checked = p.incomingCallAnnouncementsEnabled,
                        onCheckedChange = { onUpdatePersonalization(p.copy(incomingCallAnnouncementsEnabled = it)) },
                        modifier = Modifier.testTag("settings_call_announcements_switch")
                    )
                }
                if (CallRoleHelper.isCallScreeningSupported()) {
                    OutlinedButton(
                        onClick = onRequestCallScreeningRole,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("settings_call_screening_button")
                    ) {
                        Text(
                            if (uiState.callScreeningRoleHeld) "Caller ID Screening Role: Active"
                            else "Enable Caller ID / Call Screening"
                        )
                    }
                }
            }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onOpenMind, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                Text("Memory & Mind")
            }
            OutlinedButton(onClick = onOpenBackup, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                Text("Backups")
            }
            OutlinedButton(onClick = onOpenWatchman, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                Text("Permissions")
            }
        }
    }
}

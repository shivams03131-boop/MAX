package com.max.assistant

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.Hearing
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.AccessibilityNew
import androidx.compose.material.icons.outlined.BatteryChargingFull
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.max.assistant.ui.theme.MaxPrimary
import com.max.assistant.ui.theme.MaxSecondary
import com.max.assistant.ui.theme.MaxStatusPink
import com.max.assistant.ui.theme.MaxSurface
import com.max.assistant.ui.theme.MaxSurfaceVariant

@Composable
internal fun HomeDashboardScreen(
    state: MaxController.UiState,
    statusText: String,
    useLive2D: Boolean,
    onSpeakClick: () -> Unit,
    onAlwaysListenClick: () -> Unit,
    onRequestBluetoothConnectPermission: () -> Unit,
    onOpenVoiceSettings: () -> Unit,
    onOpenStudio: (StudioDestination) -> Unit,
    onRequestCallScreeningRole: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val ctx = LocalContext.current
    val effectiveCharStyle = when {
        state.previewNewCharacter -> CharacterStyle.CLASSIC_SILVER
        !useLive2D && state.personalization.characterStyle == CharacterStyle.LIVE2D_HARU ->
            CharacterStyle.GOLDEN_AMBER
        else -> state.personalization.characterStyle
    }
    val renderLive2D = useLive2D &&
        !state.previewNewCharacter &&
        state.personalization.characterStyle == CharacterStyle.LIVE2D_HARU

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag("home_dashboard_screen")
    ) {
        val isWide = maxWidth >= 600.dp
        if (isWide) {
            Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AvatarStage(
                    haruState = state.haruState,
                    waving = state.waving,
                    useLive2D = renderLive2D,
                    characterStyle = effectiveCharStyle,
                    personalityMode = state.personalityMode,
                    onOpenPersonalityRgbSheet = { MaxController.openPersonalityRgbSheet() },
                    onOpenAvatarPackSheet = { MaxController.openAvatarPackSheet() },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                )
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .widthIn(max = 520.dp)
                        .verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    TranscriptAndControls(
                        statusText = statusText,
                        state = state,
                        onSpeakClick = onSpeakClick,
                        onRetryClick = { MaxController.retryListening() },
                        onToggleLanguage = { MaxController.toggleLanguage() },
                        onAlwaysListenClick = onAlwaysListenClick,
                        onAccessibilityClick = {
                            ctx.startActivity(
                                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        },
                        onToggleWakeWord = { MaxController.toggleWakeWord() },
                        onOpenVoiceSettings = onOpenVoiceSettings,
                        onOpenBatterySettings = { MaxController.openBatteryOptimizationSettings(ctx) },
                        onConfirmDial = { MaxController.confirmPendingCall(useDirectCall = false) },
                        onConfirmDirectCall = { MaxController.confirmPendingCall(useDirectCall = true) },
                        onCancelCall = { MaxController.cancelPendingCall() },
                        onSelectContact = { MaxController.selectPendingContact(it) },
                        onCancelContacts = { MaxController.cancelPendingContacts() },
                        onUpdateCommentDraft = { MaxController.updatePendingCommentDraft(it) },
                        onConfirmPostComment = { MaxController.confirmPostPendingComment() },
                        onRegenerateComment = { MaxController.regeneratePendingComment() },
                        onCancelComment = { MaxController.cancelPendingComment() },
                        onSelectAppChoice = { MaxController.launchAppChoice(it) },
                        onCancelAppChoices = { MaxController.cancelPendingAppChoices() },
                        onGrantNotificationAccess = { MaxController.openNotificationListenerSettings(ctx) },
                        onDismissNotificationPrompt = { MaxController.dismissNotificationAccessPrompt() },
                        onOpenDeviceControls = { MaxController.openDeviceControlScreen() },
                        onConfirmDeviceAction = { MaxController.confirmPendingDeviceAction() },
                        onCancelDeviceAction = { MaxController.cancelPendingDeviceAction() },
                        onGrantDevicePermission = { perm ->
                            if (perm == DeviceControlManager.PermissionKind.BLUETOOTH_CONNECT) {
                                onRequestBluetoothConnectPermission()
                                MaxController.dismissPendingDevicePermission()
                            } else {
                                MaxController.openPermissionSettings(perm)
                            }
                        },
                        onDismissDevicePermission = { MaxController.dismissPendingDevicePermission() },
                        onOpenStudio = onOpenStudio,
                        onRequestCallScreeningRole = onRequestCallScreeningRole,
                        scrollableCards = false
                    )
                }
            }
        } else if (maxHeight < 620.dp) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 600.dp)
                    .align(Alignment.Center)
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                AvatarStage(
                    haruState = state.haruState,
                    waving = state.waving,
                    useLive2D = renderLive2D,
                    characterStyle = effectiveCharStyle,
                    personalityMode = state.personalityMode,
                    onOpenPersonalityRgbSheet = { MaxController.openPersonalityRgbSheet() },
                    onOpenAvatarPackSheet = { MaxController.openAvatarPackSheet() },
                    modifier = Modifier
                        .height(155.dp)
                        .fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(6.dp))
                TranscriptAndControls(
                    statusText = statusText,
                    state = state,
                    onSpeakClick = onSpeakClick,
                    onRetryClick = { MaxController.retryListening() },
                    onToggleLanguage = { MaxController.toggleLanguage() },
                    onAlwaysListenClick = onAlwaysListenClick,
                    onAccessibilityClick = {
                        ctx.startActivity(
                            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    },
                    onToggleWakeWord = { MaxController.toggleWakeWord() },
                    onOpenVoiceSettings = onOpenVoiceSettings,
                    onOpenBatterySettings = { MaxController.openBatteryOptimizationSettings(ctx) },
                    onConfirmDial = { MaxController.confirmPendingCall(useDirectCall = false) },
                    onConfirmDirectCall = { MaxController.confirmPendingCall(useDirectCall = true) },
                    onCancelCall = { MaxController.cancelPendingCall() },
                    onSelectContact = { MaxController.selectPendingContact(it) },
                    onCancelContacts = { MaxController.cancelPendingContacts() },
                    onUpdateCommentDraft = { MaxController.updatePendingCommentDraft(it) },
                    onConfirmPostComment = { MaxController.confirmPostPendingComment() },
                    onRegenerateComment = { MaxController.regeneratePendingComment() },
                    onCancelComment = { MaxController.cancelPendingComment() },
                    onSelectAppChoice = { MaxController.launchAppChoice(it) },
                    onCancelAppChoices = { MaxController.cancelPendingAppChoices() },
                    onGrantNotificationAccess = { MaxController.openNotificationListenerSettings(ctx) },
                    onDismissNotificationPrompt = { MaxController.dismissNotificationAccessPrompt() },
                    onOpenDeviceControls = { MaxController.openDeviceControlScreen() },
                    onConfirmDeviceAction = { MaxController.confirmPendingDeviceAction() },
                    onCancelDeviceAction = { MaxController.cancelPendingDeviceAction() },
                    onGrantDevicePermission = { perm ->
                        if (perm == DeviceControlManager.PermissionKind.BLUETOOTH_CONNECT) {
                            onRequestBluetoothConnectPermission()
                            MaxController.dismissPendingDevicePermission()
                        } else {
                            MaxController.openPermissionSettings(perm)
                        }
                    },
                    onDismissDevicePermission = { MaxController.dismissPendingDevicePermission() },
                    onOpenStudio = onOpenStudio,
                    onRequestCallScreeningRole = onRequestCallScreeningRole,
                    scrollableCards = false
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 600.dp)
                    .align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                AvatarStage(
                    haruState = state.haruState,
                    waving = state.waving,
                    useLive2D = renderLive2D,
                    characterStyle = effectiveCharStyle,
                    personalityMode = state.personalityMode,
                    onOpenPersonalityRgbSheet = { MaxController.openPersonalityRgbSheet() },
                    onOpenAvatarPackSheet = { MaxController.openAvatarPackSheet() },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 135.dp)
                        .fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(6.dp))
                TranscriptAndControls(
                    statusText = statusText,
                    state = state,
                    onSpeakClick = onSpeakClick,
                    onRetryClick = { MaxController.retryListening() },
                    onToggleLanguage = { MaxController.toggleLanguage() },
                    onAlwaysListenClick = onAlwaysListenClick,
                    onAccessibilityClick = {
                        ctx.startActivity(
                            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    },
                    onToggleWakeWord = { MaxController.toggleWakeWord() },
                    onOpenVoiceSettings = onOpenVoiceSettings,
                    onOpenBatterySettings = { MaxController.openBatteryOptimizationSettings(ctx) },
                    onConfirmDial = { MaxController.confirmPendingCall(useDirectCall = false) },
                    onConfirmDirectCall = { MaxController.confirmPendingCall(useDirectCall = true) },
                    onCancelCall = { MaxController.cancelPendingCall() },
                    onSelectContact = { MaxController.selectPendingContact(it) },
                    onCancelContacts = { MaxController.cancelPendingContacts() },
                    onUpdateCommentDraft = { MaxController.updatePendingCommentDraft(it) },
                    onConfirmPostComment = { MaxController.confirmPostPendingComment() },
                    onRegenerateComment = { MaxController.regeneratePendingComment() },
                    onCancelComment = { MaxController.cancelPendingComment() },
                    onSelectAppChoice = { MaxController.launchAppChoice(it) },
                    onCancelAppChoices = { MaxController.cancelPendingAppChoices() },
                    onGrantNotificationAccess = { MaxController.openNotificationListenerSettings(ctx) },
                    onDismissNotificationPrompt = { MaxController.dismissNotificationAccessPrompt() },
                    onOpenDeviceControls = { MaxController.openDeviceControlScreen() },
                    onConfirmDeviceAction = { MaxController.confirmPendingDeviceAction() },
                    onCancelDeviceAction = { MaxController.cancelPendingDeviceAction() },
                    onGrantDevicePermission = { perm ->
                        if (perm == DeviceControlManager.PermissionKind.BLUETOOTH_CONNECT) {
                            onRequestBluetoothConnectPermission()
                            MaxController.dismissPendingDevicePermission()
                        } else {
                            MaxController.openPermissionSettings(perm)
                        }
                    },
                    onDismissDevicePermission = { MaxController.dismissPendingDevicePermission() },
                    onOpenStudio = onOpenStudio,
                    onRequestCallScreeningRole = onRequestCallScreeningRole
                )
            }
        }
    }
}

@Composable
private fun AvatarStage(
    haruState: HaruState,
    waving: Boolean,
    useLive2D: Boolean,
    characterStyle: CharacterStyle,
    personalityMode: PersonalityMode,
    onOpenPersonalityRgbSheet: () -> Unit,
    onOpenAvatarPackSheet: () -> Unit,
    modifier: Modifier = Modifier
) {
    val cdAvatar = stringResource(R.string.cd_avatar)
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(22.dp))
            .testTag("avatar_stage")
    ) {
        if (useLive2D) {
            Live2DAvatar(
                haruState = haruState,
                waving = waving,
                contentDescriptionText = cdAvatar,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            MaxAvatar(
                haruState = haruState,
                waving = waving,
                characterStyle = characterStyle,
                modifier = Modifier.fillMaxSize()
            )
        }

        Surface(
            onClick = onOpenPersonalityRgbSheet,
            shape = RoundedCornerShape(14.dp),
            color = MaxSurface.copy(alpha = 0.78f),
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(8.dp)
                .heightIn(min = 48.dp)
                .testTag("personality_rgb_button")
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Psychology,
                    contentDescription = stringResource(R.string.cd_personality_rgb),
                    tint = personalityMode.accentColor,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = "${personalityMode.shortBadge} · RGB",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaxSecondary
                )
            }
        }

        Surface(
            onClick = onOpenAvatarPackSheet,
            shape = RoundedCornerShape(14.dp),
            color = MaxSurface.copy(alpha = 0.78f),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(8.dp)
                .heightIn(min = 48.dp)
                .testTag("avatar_pack_info_button")
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.AutoAwesome,
                    contentDescription = stringResource(R.string.cd_avatar_pack_info),
                    tint = MaxStatusPink,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = stringResource(R.string.btn_avatar_pack_info),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaxSecondary
                )
            }
        }
    }
}

@Composable
private fun TranscriptAndControls(
    statusText: String,
    state: MaxController.UiState,
    onSpeakClick: () -> Unit,
    onRetryClick: () -> Unit,
    onToggleLanguage: () -> Unit,
    onAlwaysListenClick: () -> Unit,
    onAccessibilityClick: () -> Unit,
    onToggleWakeWord: () -> Unit,
    onOpenVoiceSettings: () -> Unit,
    onOpenBatterySettings: () -> Unit,
    onConfirmDial: () -> Unit,
    onConfirmDirectCall: () -> Unit,
    onCancelCall: () -> Unit,
    onSelectContact: (PhoneActions.ContactCandidate) -> Unit,
    onCancelContacts: () -> Unit,
    onUpdateCommentDraft: (String) -> Unit,
    onConfirmPostComment: () -> Unit,
    onRegenerateComment: () -> Unit,
    onCancelComment: () -> Unit,
    onSelectAppChoice: (UniversalAppLauncher.AppChoice) -> Unit,
    onCancelAppChoices: () -> Unit,
    onGrantNotificationAccess: () -> Unit,
    onDismissNotificationPrompt: () -> Unit,
    onOpenDeviceControls: () -> Unit,
    onConfirmDeviceAction: () -> Unit,
    onCancelDeviceAction: () -> Unit,
    onGrantDevicePermission: (DeviceControlManager.PermissionKind) -> Unit,
    onDismissDevicePermission: () -> Unit,
    onOpenStudio: (StudioDestination) -> Unit,
    onRequestCallScreeningRole: () -> Unit = {},
    scrollableCards: Boolean = true
) {
    val ctx = LocalContext.current
    val memoryCount = remember(state.reply) { MaxMindStore.loadMemories(ctx).size }

    Surface(
        color = MaxSurface.copy(alpha = 0.90f),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("status_badge")
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (state.isLoadingAi) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp).testTag("gemini_loading"),
                            strokeWidth = 2.dp,
                            color = MaxStatusPink
                        )
                    }
                    Text(
                        text = statusText,
                        color = MaxStatusPink,
                        style = MaterialTheme.typography.titleMedium
                    )
                    AnimatedAudioVisualizer(
                        haruState = state.haruState,
                        amplitudeProvider = { MaxController.speechAmplitude.value }
                    )
                }
                IconButton(
                    onClick = onOpenVoiceSettings,
                    modifier = Modifier.size(48.dp).testTag("voice_settings_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.GraphicEq,
                        contentDescription = stringResource(R.string.cd_voice_settings_icon),
                        tint = MaxSecondary
                    )
                }
            }

            if (state.conversationOn) {
                Surface(
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 6.dp)
                        .testTag("bg_listening_badge")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Hearing,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = stringResource(
                                if (state.wakeWordOn) R.string.bg_listening_active_wake
                                else R.string.bg_listening_active_direct
                            ),
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp, max = 96.dp)
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "${stringResource(R.string.label_heard_prefix)} ${state.heard}",
                    color = MaterialTheme.colorScheme.onBackground,
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 2.dp).testTag("heard_text")
                )
                Text(
                    text = "${stringResource(R.string.label_reply_prefix)} ${state.reply}",
                    color = MaxSecondary,
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 4.dp).testTag("reply_text")
                )
            }
        }
    }

    // Dynamic Action Cards (bounded height + scrollable)
    Column(
        modifier = if (scrollableCards) {
            Modifier.fillMaxWidth().heightIn(max = 240.dp).verticalScroll(rememberScrollState())
        } else {
            Modifier.fillMaxWidth()
        }
    ) {
        state.activeIncomingCall?.let { incoming ->
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("incoming_call_banner")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Call,
                        contentDescription = stringResource(R.string.call_screening_role_title),
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(20.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        val callerTitle = when {
                            incoming.isUnknownOrPrivate -> "Unknown Number"
                            !incoming.contactName.isNullOrBlank() -> "${incoming.contactName} (${incoming.displayNumber})"
                            else -> incoming.displayNumber
                        }
                        Text(
                            text = callerTitle,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Text(
                            text = incoming.announcementText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
            }
        }

        if (state.conversationOn && !state.batteryOptimizationIgnored) {
            Surface(
                color = MaxSurfaceVariant,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("battery_guidance_card")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Outlined.BatteryChargingFull, contentDescription = null, modifier = Modifier.size(18.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.battery_opt_title), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                        Text(stringResource(R.string.battery_opt_desc), style = MaterialTheme.typography.bodySmall)
                    }
                    OutlinedButton(
                        onClick = onOpenBatterySettings,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("battery_settings_button")
                    ) { Text(stringResource(R.string.btn_battery_settings), maxLines = 1) }
                }
            }
        }

        if (state.pendingContacts.isNotEmpty()) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("pending_contacts_card")
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(stringResource(R.string.contact_disambiguation_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        IconButton(onClick = onCancelContacts, modifier = Modifier.size(48.dp).testTag("cancel_contacts_button")) {
                            Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.btn_cancel))
                        }
                    }
                    state.pendingContacts.forEachIndexed { index, candidate ->
                        OutlinedButton(
                            onClick = { onSelectContact(candidate) },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("contact_choice_button_$index")
                        ) {
                            val labelSuffix = if (candidate.phoneTypeLabel.isNotBlank()) " (${candidate.phoneTypeLabel})" else ""
                            Text("${index + 1}. ${candidate.displayName}$labelSuffix — ${candidate.number}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }

        state.pendingCall?.let { pending ->
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("call_confirm_card")
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(pending.displayName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            val numberText = if (pending.phoneTypeLabel.isNotBlank()) "${pending.phoneTypeLabel} · ${pending.number}" else pending.number
                            Text(numberText, style = MaterialTheme.typography.bodySmall)
                        }
                        IconButton(onClick = onCancelCall, modifier = Modifier.size(48.dp).testTag("cancel_call_button")) {
                            Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.btn_cancel))
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onConfirmDial, modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("confirm_dial_button")) {
                            Icon(Icons.Filled.Call, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.btn_confirm_dial), maxLines = 1)
                        }
                        if (pending.canDirectCall) {
                            OutlinedButton(onClick = onConfirmDirectCall, modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("confirm_direct_call_button")) {
                                Icon(Icons.Filled.Call, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(stringResource(R.string.btn_confirm_direct_call), maxLines = 1)
                            }
                        }
                    }
                }
            }
        }

        state.pendingComment?.let { commentDraft ->
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("pending_comment_card")
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(stringResource(R.string.comment_draft_title_format, commentDraft.platform), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        IconButton(onClick = onCancelComment, modifier = Modifier.size(48.dp).testTag("cancel_comment_button")) {
                            Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.btn_cancel))
                        }
                    }
                    OutlinedTextField(
                        value = commentDraft.draftText,
                        onValueChange = onUpdateCommentDraft,
                        label = { Text(stringResource(R.string.comment_draft_label)) },
                        modifier = Modifier.fillMaxWidth().testTag("comment_draft_input"),
                        maxLines = 3
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onRegenerateComment, modifier = Modifier.heightIn(min = 48.dp).testTag("regenerate_comment_button")) {
                            Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.btn_regenerate_comment), maxLines = 1)
                        }
                        Button(onClick = onConfirmPostComment, modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("confirm_post_comment_button")) {
                            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.btn_post_comment), maxLines = 1)
                        }
                    }
                }
            }
        }

        if (state.pendingAppChoices.isNotEmpty()) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("pending_app_choices_card")
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(stringResource(R.string.app_disambiguation_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        IconButton(onClick = onCancelAppChoices, modifier = Modifier.size(48.dp).testTag("cancel_app_choices_button")) {
                            Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.btn_cancel))
                        }
                    }
                    state.pendingAppChoices.forEachIndexed { index, choice ->
                        OutlinedButton(onClick = { onSelectAppChoice(choice) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("app_choice_button_$index")) {
                            Text("${index + 1}. ${choice.label}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }

        state.pendingPlayStoreFallbackQuery?.let { storeQuery ->
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("play_store_fallback_card")
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(
                            text = stringResource(R.string.play_store_fallback_desc, storeQuery),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = { MaxController.dismissPendingPlayStoreFallback() },
                            modifier = Modifier.size(48.dp).testTag("dismiss_play_store_fallback_button")
                        ) {
                            Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.btn_cancel))
                        }
                    }
                    Button(
                        onClick = { MaxController.openPendingPlayStoreFallback() },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("open_play_store_fallback_button")
                    ) {
                        Text(stringResource(R.string.btn_open_play_store), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }

        state.pendingDisabledAppPackage?.let {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("disabled_app_info_card")
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(
                            text = stringResource(R.string.disabled_app_info_desc),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = { MaxController.dismissPendingDisabledAppSettings() },
                            modifier = Modifier.size(48.dp).testTag("dismiss_disabled_app_info_button")
                        ) {
                            Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.btn_cancel))
                        }
                    }
                    Button(
                        onClick = { MaxController.openPendingDisabledAppSettings() },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("open_disabled_app_info_button")
                    ) {
                        Text(stringResource(R.string.btn_open_app_info), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }

        state.pendingDeviceAction?.let { pendingDevice ->
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("pending_device_action_card")
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(pendingDevice.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(pendingDevice.prompt, style = MaterialTheme.typography.bodySmall)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onCancelDeviceAction, modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("cancel_device_action_button")) {
                            Text(stringResource(R.string.btn_cancel), maxLines = 1)
                        }
                        Button(onClick = onConfirmDeviceAction, modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("confirm_device_action_button")) {
                            Text(stringResource(R.string.btn_confirm), maxLines = 1)
                        }
                    }
                }
            }
        }

        state.pendingIdentityConfirmation?.let { pendingIdentity ->
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("pending_identity_confirm_card")
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val relSuffix = if (pendingIdentity.relationship.isNotBlank()) " (${pendingIdentity.relationship})" else ""
                    Text("Confirm Memory · ${pendingIdentity.targetName}$relSuffix", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(pendingIdentity.prompt, style = MaterialTheme.typography.bodySmall)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { MaxController.cancelPendingIdentity() },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("cancel_identity_confirm_button")
                        ) {
                            Text(stringResource(R.string.btn_cancel), maxLines = 1)
                        }
                        Button(
                            onClick = { MaxController.confirmPendingIdentity() },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("confirm_identity_save_button")
                        ) {
                            Text(stringResource(R.string.btn_confirm), maxLines = 1)
                        }
                    }
                }
            }
        }

        state.pendingDevicePermission?.let { permKind ->
            val permDesc = when (permKind) {
                DeviceControlManager.PermissionKind.WRITE_SETTINGS -> "ब्राइटनेस बदलने के लिए 'Modify system settings' अनुमति आवश्यक है।"
                DeviceControlManager.PermissionKind.NOTIFICATION_POLICY -> "Do Not Disturb या साइलेंट मोड के लिए Notification Policy Access आवश्यक है।"
                DeviceControlManager.PermissionKind.BLUETOOTH_CONNECT -> "Android 12+ में Bluetooth कंट्रोल के लिए Nearby Devices अनुमति आवश्यक है।"
                DeviceControlManager.PermissionKind.NOTIFICATION_LISTENER -> "नोटिफिकेशन पढ़ने के लिए Notification Access आवश्यक है।"
            }
            Surface(
                color = MaxSurfaceVariant,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("device_permission_card")
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Filled.Security, contentDescription = null, modifier = Modifier.size(18.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.device_perm_card_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text(permDesc, style = MaterialTheme.typography.bodySmall)
                        }
                        IconButton(onClick = onDismissDevicePermission, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.btn_cancel))
                        }
                    }
                    Button(onClick = { onGrantDevicePermission(permKind) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("grant_device_permission_button")) {
                        Text(stringResource(R.string.btn_grant_permission), maxLines = 1)
                    }
                }
            }
        }

        if (state.needsNotificationAccess) {
            Surface(
                color = MaxSurfaceVariant,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("notification_access_card")
            ) {
                Row(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Button(onClick = onGrantNotificationAccess, modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("notification_access_button")) {
                        Icon(Icons.Filled.NotificationsActive, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.btn_grant_notifications), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = onDismissNotificationPrompt, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.btn_cancel))
                    }
                }
            }
        }

        if (!state.errorMessage.isNullOrBlank() || state.canRetrySpeech) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("error_banner")
            ) {
                Row(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        text = state.errorMessage.orEmpty(),
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                    )
                    Button(onClick = onRetryClick, modifier = Modifier.heightIn(min = 48.dp).testTag("retry_button")) {
                        Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.cd_retry_icon), modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.btn_retry), maxLines = 1)
                    }
                }
            }
        }

        if (CallRoleHelper.isCallScreeningSupported() &&
            !state.callScreeningRoleHeld &&
            state.personalization.incomingCallAnnouncementsEnabled
        ) {
            Surface(
                color = MaxSurfaceVariant,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("enable_call_screening_card")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Filled.Call, contentDescription = null, tint = MaxPrimary, modifier = Modifier.size(18.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.call_screening_role_title),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = stringResource(R.string.call_screening_role_needed),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    OutlinedButton(
                        onClick = onRequestCallScreeningRole,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("enable_call_screening_button")
                    ) {
                        Text(stringResource(R.string.btn_enable_call_screening), maxLines = 1)
                    }
                }
            }
        }
    }

    Spacer(modifier = Modifier.height(6.dp))

    // Primary Voice & Dashboard Controls
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = onSpeakClick, modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("listen_button")) {
            Icon(Icons.Filled.Mic, contentDescription = stringResource(R.string.cd_mic_icon), modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.btn_speak), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        OutlinedButton(onClick = onToggleLanguage, modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("language_button")) {
            Icon(Icons.Outlined.Translate, contentDescription = stringResource(R.string.cd_language_icon), tint = MaterialTheme.colorScheme.onBackground, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(state.langLabel, color = MaterialTheme.colorScheme.onBackground, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }

    Row(modifier = Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
            onClick = onAlwaysListenClick,
            colors = if (state.conversationOn) ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.tertiary) else ButtonDefaults.buttonColors(),
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("always_listen_button")
        ) {
            Icon(Icons.Filled.Hearing, contentDescription = stringResource(R.string.cd_always_listen_icon), modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                stringResource(if (state.conversationOn) R.string.btn_always_listen_stop else R.string.btn_always_listen_start),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        OutlinedButton(onClick = onAccessibilityClick, modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("accessibility_button")) {
            Icon(Icons.Outlined.AccessibilityNew, contentDescription = stringResource(R.string.cd_accessibility_icon), tint = MaterialTheme.colorScheme.onBackground, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.btn_accessibility), color = MaterialTheme.colorScheme.onBackground, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }

    Row(modifier = Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = onToggleWakeWord, modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("wake_word_button")) {
            Icon(Icons.Outlined.RecordVoiceOver, contentDescription = stringResource(R.string.cd_wake_word_icon), tint = MaterialTheme.colorScheme.onBackground, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                stringResource(if (state.wakeWordOn) R.string.btn_wake_word_on else R.string.btn_wake_word_off),
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        OutlinedButton(onClick = onOpenDeviceControls, modifier = Modifier.heightIn(min = 48.dp).testTag("device_controls_button")) {
            Icon(Icons.Filled.Tune, contentDescription = stringResource(R.string.cd_device_controls_icon), tint = MaxStatusPink, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.btn_device_controls), color = MaxStatusPink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }

    // Quick AI Dashboard Shortcuts (Apps, Memory, OCR, Image Gen)
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        AssistChip(
            onClick = { MaxController.openInstalledAppsSheet() },
            label = { Text("Apps", maxLines = 1) },
            leadingIcon = { Icon(Icons.Filled.Apps, contentDescription = null, tint = MaxPrimary, modifier = Modifier.size(16.dp)) },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("quick_apps_chip")
        )
        AssistChip(
            onClick = { onOpenStudio(StudioDestination.MIND) },
            label = { Text("Mind ($memoryCount)", maxLines = 1) },
            leadingIcon = { Icon(Icons.Filled.Psychology, contentDescription = null, tint = MaxPrimary, modifier = Modifier.size(16.dp)) },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("quick_mind_chip")
        )
        AssistChip(
            onClick = { onOpenStudio(StudioDestination.SCANNER_OCR) },
            label = { Text("Scan", maxLines = 1) },
            leadingIcon = { Icon(Icons.Filled.DocumentScanner, contentDescription = null, tint = MaxPrimary, modifier = Modifier.size(16.dp)) },
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("quick_scan_chip")
        )
    }
}

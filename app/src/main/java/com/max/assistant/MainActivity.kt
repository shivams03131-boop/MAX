package com.max.assistant

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Close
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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.live2d.demo.minimum.LAppMinimumDelegate
import com.max.assistant.ui.theme.MaxBackground
import com.max.assistant.ui.theme.MaxSecondary
import com.max.assistant.ui.theme.MaxStatusPink
import com.max.assistant.ui.theme.MaxSurface
import com.max.assistant.ui.theme.MaxTheme
import java.util.Locale
import kotlinx.coroutines.delay

/** true = Live2D girl (Haru). false = built-in Canvas girl (fallback). */
private const val USE_LIVE2D = true

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Must configure App Check before Compose UI or any Firebase AI Logic calls
        configureAppCheck(this, intent)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        )
        setContent {
            MaxTheme {
                MaxScreen()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        configureAppCheck(this, intent)
    }

    override fun onStart() {
        super.onStart()
        if (USE_LIVE2D) {
            LAppMinimumDelegate.getInstance().onStart(this)
        }
        MaxController.init(this)
        MaxController.onAppVisibilityChanged(inForeground = true, ctx = this)
    }

    override fun onResume() {
        super.onResume()
        Live2DHost.view?.onResume()
        MaxController.init(this)
        MaxController.onAppVisibilityChanged(inForeground = true, ctx = this)
    }

    override fun onPause() {
        Live2DHost.view?.onPause()
        super.onPause()
    }

    override fun onStop() {
        MaxController.onAppVisibilityChanged(inForeground = false, ctx = this)
        super.onStop()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (USE_LIVE2D) {
            Live2DHost.releaseIfOwner(this)
            LAppMinimumDelegate.getInstance().onDestroy()
        }
    }
}

@Composable
internal fun MaxScreen(useLive2D: Boolean = USE_LIVE2D) {
    val ctx = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val state by MaxController.uiState.collectAsStateWithLifecycle()
    var showVoiceSettings by remember { mutableStateOf(false) }
    var isUiActive by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> isUiActive = true
                Lifecycle.Event.ON_PAUSE,
                Lifecycle.Event.ON_STOP -> isUiActive = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun startForegroundVoiceSafely() {
        when (val outcome = ListenService.start(ctx)) {
            ListenService.StartOutcome.MissingMicPermission -> MaxController.notifyMicPermissionMissing()
            is ListenService.StartOutcome.Restricted -> MaxController.notifyServiceRestricted(outcome.detail)
            ListenService.StartOutcome.Started,
            ListenService.StartOutcome.AlreadyRunning -> Unit
        }
    }

    val permsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {}

    val micPermForListenOnce = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            MaxController.listenOnce()
        } else {
            MaxController.notifyMicPermissionMissing()
        }
    }

    val micPermForAlwaysListen = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val micGranted = results[Manifest.permission.RECORD_AUDIO] == true ||
            ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (micGranted) {
            startForegroundVoiceSafely()
        } else {
            MaxController.notifyMicPermissionMissing()
        }
    }

    val bluetoothConnectLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        MaxController.refreshDeviceStates(ctx)
    }

    val contactsPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        MaxController.dismissContactsPermissionPrompt()
    }

    LaunchedEffect(state.pendingContactsPermission) {
        if (state.pendingContactsPermission) {
            if (ctx.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
                contactsPermissionLauncher.launch(Manifest.permission.READ_CONTACTS)
            } else {
                MaxController.dismissContactsPermissionPrompt()
            }
        }
    }

    fun requestBluetoothConnectPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) {
            bluetoothConnectLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            MaxController.toggleBluetoothFromUi()
        }
    }

    LaunchedEffect(Unit) {
        val perms = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            add(Manifest.permission.CALL_PHONE)
            add(Manifest.permission.ANSWER_PHONE_CALLS)
            add(Manifest.permission.READ_CONTACTS)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.filter {
            ctx.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }.toTypedArray()
        if (perms.isNotEmpty()) {
            delay(500)
            permsLauncher.launch(perms)
        }
        MaxController.greetIfNeeded()
    }

    val statusText = when (state.haruState) {
        HaruState.IDLE -> stringResource(R.string.status_idle)
        HaruState.LISTENING -> stringResource(R.string.status_listening)
        HaruState.THINKING -> stringResource(R.string.status_thinking)
        HaruState.SPEAKING -> stringResource(R.string.status_speaking)
        HaruState.HAPPY -> stringResource(R.string.status_happy)
        HaruState.SAD -> stringResource(R.string.status_sad)
        HaruState.GREETING -> stringResource(R.string.status_greeting)
        HaruState.ERROR -> stringResource(R.string.status_error)
    }

    fun onSpeakClick() {
        val hasMic = ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (hasMic) {
            MaxController.listenOnce()
        } else {
            micPermForListenOnce.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    fun onAlwaysListenClick() {
        if (state.conversationOn) {
            ListenService.stop(ctx)
        } else {
            val missing = buildList {
                if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    add(Manifest.permission.RECORD_AUDIO)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                ) {
                    add(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
            if (missing.isEmpty()) {
                startForegroundVoiceSafely()
            } else if (missing.size == 1 && missing.first() == Manifest.permission.POST_NOTIFICATIONS &&
                ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            ) {
                // Start the foreground listening service while MAX is foregrounded, and ask for POST_NOTIFICATIONS
                // alongside it so status controls and BAL notifications can be shown cleanly.
                micPermForAlwaysListen.launch(missing.toTypedArray())
                startForegroundVoiceSafely()
            } else {
                micPermForAlwaysListen.launch(missing.toTypedArray())
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(MaxBackground)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(16.dp)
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
                    useLive2D = useLive2D && !state.previewNewCharacter,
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
                        onSpeakClick = ::onSpeakClick,
                        onRetryClick = { MaxController.retryListening() },
                        onToggleLanguage = { MaxController.toggleLanguage() },
                        onAlwaysListenClick = ::onAlwaysListenClick,
                        onAccessibilityClick = {
                            ctx.startActivity(
                                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        },
                        onToggleWakeWord = { MaxController.toggleWakeWord() },
                        onOpenVoiceSettings = { showVoiceSettings = true },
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
                                requestBluetoothConnectPermission()
                                MaxController.dismissPendingDevicePermission()
                            } else {
                                MaxController.openPermissionSettings(perm)
                            }
                        },
                        onDismissDevicePermission = { MaxController.dismissPendingDevicePermission() },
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
                    useLive2D = useLive2D && !state.previewNewCharacter,
                    personalityMode = state.personalityMode,
                    onOpenPersonalityRgbSheet = { MaxController.openPersonalityRgbSheet() },
                    onOpenAvatarPackSheet = { MaxController.openAvatarPackSheet() },
                    modifier = Modifier
                        .height(160.dp)
                        .fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                TranscriptAndControls(
                    statusText = statusText,
                    state = state,
                    onSpeakClick = ::onSpeakClick,
                    onRetryClick = { MaxController.retryListening() },
                    onToggleLanguage = { MaxController.toggleLanguage() },
                    onAlwaysListenClick = ::onAlwaysListenClick,
                    onAccessibilityClick = {
                        ctx.startActivity(
                            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    },
                    onToggleWakeWord = { MaxController.toggleWakeWord() },
                    onOpenVoiceSettings = { showVoiceSettings = true },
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
                            requestBluetoothConnectPermission()
                            MaxController.dismissPendingDevicePermission()
                        } else {
                            MaxController.openPermissionSettings(perm)
                        }
                    },
                    onDismissDevicePermission = { MaxController.dismissPendingDevicePermission() },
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
                    useLive2D = useLive2D && !state.previewNewCharacter,
                    personalityMode = state.personalityMode,
                    onOpenPersonalityRgbSheet = { MaxController.openPersonalityRgbSheet() },
                    onOpenAvatarPackSheet = { MaxController.openAvatarPackSheet() },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 140.dp)
                        .fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                TranscriptAndControls(
                    statusText = statusText,
                    state = state,
                    onSpeakClick = ::onSpeakClick,
                    onRetryClick = { MaxController.retryListening() },
                    onToggleLanguage = { MaxController.toggleLanguage() },
                    onAlwaysListenClick = ::onAlwaysListenClick,
                    onAccessibilityClick = {
                        ctx.startActivity(
                            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    },
                    onToggleWakeWord = { MaxController.toggleWakeWord() },
                    onOpenVoiceSettings = { showVoiceSettings = true },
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
                            requestBluetoothConnectPermission()
                            MaxController.dismissPendingDevicePermission()
                        } else {
                            MaxController.openPermissionSettings(perm)
                        }
                    },
                    onDismissDevicePermission = { MaxController.dismissPendingDevicePermission() }
                )
            }
        }
    }

        RgbEdgeLightingOverlay(
            settings = state.rgbSettings,
            haruState = state.haruState,
            isUiActive = isUiActive,
            speechAmplitudeProvider = { MaxController.speechAmplitude.value },
            modifier = Modifier.fillMaxSize()
        )

        if (state.showDeviceControls) {
            DeviceControlScreen(
                status = state.deviceStatus,
                onBack = { MaxController.closeDeviceControlScreen() },
                onRefresh = { MaxController.refreshDeviceStates(ctx) },
                onToggleTorch = { MaxController.toggleTorchFromUi() },
                onToggleWifi = { MaxController.toggleWifiFromUi() },
                onToggleBluetooth = { MaxController.toggleBluetoothFromUi() },
                onOpenHotspot = { MaxController.openHotspotFromUi() },
                onToggleDnd = { MaxController.toggleDndFromUi() },
                onMediaVolumeChange = { MaxController.setMediaVolumePercentFromUi(it) },
                onRingVolumeChange = { MaxController.setRingVolumePercentFromUi(it) },
                onToggleMute = { MaxController.toggleMediaMuteFromUi() },
                onBrightnessChange = { MaxController.setBrightnessPercentFromUi(it) },
                onRequestWriteSettings = {
                    MaxController.openPermissionSettings(DeviceControlManager.PermissionKind.WRITE_SETTINGS)
                },
                onRequestDndAccess = {
                    MaxController.openPermissionSettings(DeviceControlManager.PermissionKind.NOTIFICATION_POLICY)
                },
                onRequestBluetoothPermission = { requestBluetoothConnectPermission() },
                onRequestNotificationListener = {
                    MaxController.openPermissionSettings(DeviceControlManager.PermissionKind.NOTIFICATION_LISTENER)
                },
                onOpenSettings = { MaxController.openSettingsTargetFromUi(it) },
                onLaunchBuiltInApp = { MaxController.launchBuiltInAppFromUi(it) },
                onOpenInstalledApps = { MaxController.openInstalledAppsSheet() }
            )
        }
    }

    if (state.showInstalledApps) {
        InstalledAppsSheet(
            apps = state.installedApps,
            initialQuery = state.installedAppsQuery,
            onSelectApp = { MaxController.launchInstalledAppFromSheet(it) },
            onDismiss = { MaxController.closeInstalledAppsSheet() }
        )
    }

    if (state.showAvatarPackSheet) {
        val (replacementReport, fallbackReport) = remember {
            Live2DModelCatalog.inspectStatus(ctx)
        }
        AvatarPackSheet(
            replacementReport = replacementReport,
            fallbackReport = fallbackReport,
            previewNewCharacter = state.previewNewCharacter,
            onTogglePreviewNewCharacter = { MaxController.setPreviewNewCharacter(it) },
            onDismiss = { MaxController.closeAvatarPackSheet() }
        )
    }

    if (state.showPersonalityRgbSheet) {
        PersonalityAndEdgeSheet(
            personalityMode = state.personalityMode,
            rgbSettings = state.rgbSettings,
            onSelectPersonality = { MaxController.setPersonalityMode(it) },
            onPreviewPersonalityVoice = { MaxController.previewPersonalityVoice(it) },
            onRgbEnabledChange = { MaxController.setRgbEnabled(it) },
            onRgbThemeChange = { MaxController.setRgbTheme(it) },
            onRgbSpeedChange = { MaxController.setRgbSpeed(it) },
            onRgbBrightnessChange = { MaxController.setRgbBrightness(it) },
            onRgbThicknessChange = { MaxController.setRgbThicknessDp(it) },
            onDismiss = { MaxController.closePersonalityRgbSheet() }
        )
    }

    if (showVoiceSettings) {
        VoiceSettingsSheet(
            settings = state.voiceSettings,
            report = state.voiceReport,
            onSettingsChange = { MaxController.updateVoiceSettings(it) },
            onTestHindi = { MaxController.testHindiVoice() },
            onTestEnglish = { MaxController.testEnglishVoice() },
            onOpenPersonalityRgb = {
                showVoiceSettings = false
                MaxController.openPersonalityRgbSheet()
            },
            onDismiss = { showVoiceSettings = false }
        )
    }
}

@Composable
private fun AvatarStage(
    haruState: HaruState,
    waving: Boolean,
    useLive2D: Boolean,
    personalityMode: PersonalityMode = PersonalityMode.SWEET_AND_CARING,
    onOpenPersonalityRgbSheet: () -> Unit = {},
    onOpenAvatarPackSheet: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val cdAvatar = stringResource(R.string.cd_avatar)
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(20.dp))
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
    scrollableCards: Boolean = true
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("status_badge")
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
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
                            modifier = Modifier
                                .size(16.dp)
                                .testTag("gemini_loading"),
                            strokeWidth = 2.dp,
                            color = MaxStatusPink
                        )
                    }
                    Text(
                        text = statusText,
                        color = MaxStatusPink,
                        style = MaterialTheme.typography.titleMedium
                    )
                }
                IconButton(
                    onClick = onOpenVoiceSettings,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("voice_settings_button")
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
                    .heightIn(min = 72.dp, max = 120.dp)
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "${stringResource(R.string.label_heard_prefix)} ${state.heard}",
                    color = MaterialTheme.colorScheme.onBackground,
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .padding(top = 4.dp)
                        .testTag("heard_text")
                )
                Text(
                    text = "${stringResource(R.string.label_reply_prefix)} ${state.reply}",
                    color = MaxSecondary,
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .padding(top = 6.dp)
                        .testTag("reply_text")
                )
            }
        }
    }

    // Dynamic Action Cards (bounded height + scrollable only when parent is non-scrolling)
    Column(
        modifier = if (scrollableCards) {
            Modifier
                .fillMaxWidth()
                .heightIn(max = 260.dp)
                .verticalScroll(rememberScrollState())
        } else {
            Modifier.fillMaxWidth()
        }
    ) {
        // Battery optimization guidance when background listening is active & restricted
        if (state.conversationOn && !state.batteryOptimizationIgnored) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
                    .testTag("battery_guidance_card")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.BatteryChargingFull,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.battery_opt_title),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = stringResource(R.string.battery_opt_desc),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    OutlinedButton(
                        onClick = onOpenBatterySettings,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("battery_settings_button")
                    ) {
                        Text(stringResource(R.string.btn_battery_settings), maxLines = 1)
                    }
                }
            }
        }

        // Duplicate / Multiple Matching Contacts Disambiguation Card
        if (state.pendingContacts.isNotEmpty()) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
                    .testTag("pending_contacts_card")
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = stringResource(R.string.contact_disambiguation_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        IconButton(
                            onClick = onCancelContacts,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("cancel_contacts_button")
                        ) {
                            Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.btn_cancel))
                        }
                    }
                    state.pendingContacts.forEachIndexed { index, candidate ->
                        OutlinedButton(
                            onClick = { onSelectContact(candidate) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("contact_choice_button_$index")
                        ) {
                            val labelSuffix = if (candidate.phoneTypeLabel.isNotBlank()) {
                                " (${candidate.phoneTypeLabel})"
                            } else {
                                ""
                            }
                            Text(
                                text = "${index + 1}. ${candidate.displayName}$labelSuffix — ${candidate.number}",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        // Call Confirmation Card (ACTION_DIAL by default; ACTION_CALL optional when CALL_PHONE granted)
        state.pendingCall?.let { pending ->
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
                    .testTag("call_confirm_card")
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = pending.displayName,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            val numberText = if (pending.phoneTypeLabel.isNotBlank()) {
                                "${pending.phoneTypeLabel} · ${pending.number}"
                            } else {
                                pending.number
                            }
                            Text(
                                text = numberText,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        IconButton(
                            onClick = onCancelCall,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("cancel_call_button")
                        ) {
                            Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.btn_cancel))
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = onConfirmDial,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("confirm_dial_button")
                        ) {
                            Icon(Icons.Filled.Call, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(stringResource(R.string.btn_confirm_dial), maxLines = 1)
                        }
                        if (pending.canDirectCall) {
                            OutlinedButton(
                                onClick = onConfirmDirectCall,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("confirm_direct_call_button")
                            ) {
                                Icon(Icons.Filled.Call, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(stringResource(R.string.btn_confirm_direct_call), maxLines = 1)
                            }
                        }
                    }
                }
            }
        }

        // Social Media Gemini Comment Draft Preview & Confirmation Card (NEVER posts automatically)
        state.pendingComment?.let { commentDraft ->
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
                    .testTag("pending_comment_card")
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = stringResource(R.string.comment_draft_title_format, commentDraft.platform),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = onCancelComment,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("cancel_comment_button")
                        ) {
                            Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.btn_cancel))
                        }
                    }
                    OutlinedTextField(
                        value = commentDraft.draftText,
                        onValueChange = onUpdateCommentDraft,
                        label = { Text(stringResource(R.string.comment_draft_label)) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("comment_draft_input"),
                        maxLines = 3
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onRegenerateComment,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("regenerate_comment_button")
                        ) {
                            Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(stringResource(R.string.btn_regenerate_comment), maxLines = 1)
                        }
                        Button(
                            onClick = onConfirmPostComment,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("confirm_post_comment_button")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(stringResource(R.string.btn_post_comment), maxLines = 1)
                        }
                    }
                }
            }
        }

        // Multiple Matching Apps Disambiguation Card
        if (state.pendingAppChoices.isNotEmpty()) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
                    .testTag("pending_app_choices_card")
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = stringResource(R.string.app_disambiguation_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        IconButton(
                            onClick = onCancelAppChoices,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("cancel_app_choices_button")
                        ) {
                            Icon(
                                Icons.Filled.Close,
                                contentDescription = stringResource(R.string.btn_cancel)
                            )
                        }
                    }
                    state.pendingAppChoices.forEachIndexed { index, choice ->
                        OutlinedButton(
                            onClick = { onSelectAppChoice(choice) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("app_choice_button_$index")
                        ) {
                            Text(
                                text = "${index + 1}. ${choice.label}",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        // High-impact Device Action Confirmation Card (DND / legacy Wi-Fi or BT disable)
        state.pendingDeviceAction?.let { pendingDevice ->
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
                    .testTag("pending_device_action_card")
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = pendingDevice.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = pendingDevice.prompt,
                        style = MaterialTheme.typography.bodySmall
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onCancelDeviceAction,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("cancel_device_action_button")
                        ) {
                            Text(stringResource(R.string.btn_cancel), maxLines = 1)
                        }
                        Button(
                            onClick = onConfirmDeviceAction,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("confirm_device_action_button")
                        ) {
                            Text(stringResource(R.string.btn_confirm), maxLines = 1)
                        }
                    }
                }
            }
        }

        // Device Permission Prompt Card (WRITE_SETTINGS, DND Policy Access, BLUETOOTH_CONNECT)
        state.pendingDevicePermission?.let { permKind ->
            val permDesc = when (permKind) {
                DeviceControlManager.PermissionKind.WRITE_SETTINGS ->
                    "ब्राइटनेस बदलने के लिए 'Modify system settings' अनुमति आवश्यक है।"
                DeviceControlManager.PermissionKind.NOTIFICATION_POLICY ->
                    "Do Not Disturb या साइलेंट मोड के लिए Notification Policy Access आवश्यक है।"
                DeviceControlManager.PermissionKind.BLUETOOTH_CONNECT ->
                    "Android 12+ में Bluetooth कंट्रोल के लिए Nearby Devices अनुमति आवश्यक है।"
                DeviceControlManager.PermissionKind.NOTIFICATION_LISTENER ->
                    "नोटिफिकेशन पढ़ने के लिए Notification Access आवश्यक है।"
            }
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
                    .testTag("device_permission_card")
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Filled.Security, contentDescription = null, modifier = Modifier.size(18.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.device_perm_card_title),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(text = permDesc, style = MaterialTheme.typography.bodySmall)
                        }
                        IconButton(
                            onClick = onDismissDevicePermission,
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.btn_cancel))
                        }
                    }
                    Button(
                        onClick = { onGrantDevicePermission(permKind) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("grant_device_permission_button")
                    ) {
                        Text(stringResource(R.string.btn_grant_permission), maxLines = 1)
                    }
                }
            }
        }

        // Explicit Notification Access prompt when requested by user
        if (state.needsNotificationAccess) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
                    .testTag("notification_access_card")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Button(
                        onClick = onGrantNotificationAccess,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("notification_access_button")
                    ) {
                        Icon(Icons.Filled.NotificationsActive, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.btn_grant_notifications), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(
                        onClick = onDismissNotificationPrompt,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.btn_cancel))
                    }
                }
            }
        }

        // Error / Retry Banner
        if (!state.errorMessage.isNullOrBlank() || state.canRetrySpeech) {
            val ctx = LocalContext.current
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
                    .testTag("error_banner")
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = state.errorMessage.orEmpty(),
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 8.dp)
                        )
                        Button(
                            onClick = onRetryClick,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("retry_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Refresh,
                                contentDescription = stringResource(R.string.cd_retry_icon),
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(stringResource(R.string.btn_retry), maxLines = 1)
                        }
                    }
                    if (BuildConfig.DEBUG && state.needsAppCheckSetup) {
                        Spacer(modifier = Modifier.height(6.dp))
                        VariantAppCheckDebugButton(tag = "copy_debug_token_button")
                    }
                }
            }
        }
    }

    Spacer(modifier = Modifier.height(10.dp))

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Button(
            onClick = onSpeakClick,
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .testTag("listen_button")
        ) {
            Icon(
                imageVector = Icons.Filled.Mic,
                contentDescription = stringResource(R.string.cd_mic_icon),
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = stringResource(R.string.btn_speak),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        OutlinedButton(
            onClick = onToggleLanguage,
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .testTag("language_button")
        ) {
            Icon(
                imageVector = Icons.Outlined.Translate,
                contentDescription = stringResource(R.string.cd_language_icon),
                tint = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = state.langLabel,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Button(
            onClick = onAlwaysListenClick,
            colors = if (state.conversationOn) {
                ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.tertiary)
            } else {
                ButtonDefaults.buttonColors()
            },
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .testTag("always_listen_button")
        ) {
            Icon(
                imageVector = Icons.Filled.Hearing,
                contentDescription = stringResource(R.string.cd_always_listen_icon),
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = stringResource(
                    if (state.conversationOn) R.string.btn_always_listen_stop
                    else R.string.btn_always_listen_start
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        OutlinedButton(
            onClick = onAccessibilityClick,
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .testTag("accessibility_button")
        ) {
            Icon(
                imageVector = Icons.Outlined.AccessibilityNew,
                contentDescription = stringResource(R.string.cd_accessibility_icon),
                tint = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = stringResource(R.string.btn_accessibility),
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        OutlinedButton(
            onClick = onToggleWakeWord,
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .testTag("wake_word_button")
        ) {
            Icon(
                imageVector = Icons.Outlined.RecordVoiceOver,
                contentDescription = stringResource(R.string.cd_wake_word_icon),
                tint = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = stringResource(
                    if (state.wakeWordOn) R.string.btn_wake_word_on
                    else R.string.btn_wake_word_off
                ),
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        OutlinedButton(
            onClick = onOpenDeviceControls,
            modifier = Modifier
                .heightIn(min = 48.dp)
                .testTag("device_controls_button")
        ) {
            Icon(
                imageVector = Icons.Filled.Tune,
                contentDescription = stringResource(R.string.cd_device_controls_icon),
                tint = MaxStatusPink,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = stringResource(R.string.btn_device_controls),
                color = MaxStatusPink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VoiceSettingsSheet(
    settings: MaxVoice.VoiceSettings,
    report: MaxVoice.VoiceAvailabilityReport,
    onSettingsChange: (MaxVoice.VoiceSettings) -> Unit,
    onTestHindi: () -> Unit,
    onTestEnglish: () -> Unit,
    onOpenPersonalityRgb: () -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("voice_settings_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(R.string.voice_settings_title),
                style = MaterialTheme.typography.titleLarge
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MaxVoice.VoiceLanguagePref.entries.forEach { pref ->
                    FilterChip(
                        selected = settings.languagePref == pref,
                        onClick = { onSettingsChange(settings.copy(languagePref = pref)) },
                        label = { Text(pref.name) },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                }
            }

            Column {
                Text(
                    text = "${stringResource(R.string.voice_speed_label)}: ${
                        String.format(Locale.ENGLISH, "%.2fx", settings.speechRate)
                    }",
                    style = MaterialTheme.typography.bodyMedium
                )
                Slider(
                    value = settings.speechRate,
                    onValueChange = { onSettingsChange(settings.copy(speechRate = it)) },
                    valueRange = 0.6f..1.5f
                )
            }

            Column {
                Text(
                    text = "${stringResource(R.string.voice_pitch_label)}: ${
                        String.format(Locale.ENGLISH, "%.2f", settings.pitch)
                    }",
                    style = MaterialTheme.typography.bodyMedium
                )
                Slider(
                    value = settings.pitch,
                    onValueChange = { onSettingsChange(settings.copy(pitch = it)) },
                    valueRange = 0.8f..1.5f
                )
            }

            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "${stringResource(R.string.voice_hindi_status)} ${report.hindi.statusLabel}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        text = "${stringResource(R.string.voice_english_status)} ${report.english.statusLabel}",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onTestHindi,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                ) {
                    Text(stringResource(R.string.voice_test_hi))
                }
                OutlinedButton(
                    onClick = onTestEnglish,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                ) {
                    Text(stringResource(R.string.voice_test_en))
                }
            }

            OutlinedButton(
                onClick = onOpenPersonalityRgb,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("open_personality_rgb_from_voice")
            ) {
                Icon(
                    imageVector = Icons.Filled.Psychology,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(stringResource(R.string.btn_open_personality_rgb))
            }

            if (BuildConfig.DEBUG) {
                VariantAppCheckDebugButton(tag = "settings_copy_debug_token_button")
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text(stringResource(R.string.voice_close))
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

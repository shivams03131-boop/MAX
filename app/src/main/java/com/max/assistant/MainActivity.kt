package com.max.assistant

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.live2d.demo.minimum.LAppMinimumDelegate
import com.max.assistant.ui.theme.MaxPrimary
import com.max.assistant.ui.theme.MaxSurface
import com.max.assistant.ui.theme.MaxTheme
import java.util.Locale
import kotlinx.coroutines.delay

/** true = Live2D girl (Haru). false = Compose animated MAX stage. */
private const val USE_LIVE2D = true

enum class MainNavTab(val label: String) {
    HOME("Home"),
    STUDIOS("Studios"),
    GUARDIAN("Guardian"),
    SETTINGS("Settings")
}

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
    val activity = ctx as? Activity
    val lifecycleOwner = LocalLifecycleOwner.current
    val state by MaxController.uiState.collectAsStateWithLifecycle()

    var currentTab by remember { mutableStateOf(MainNavTab.HOME) }
    var activeStudio by remember { mutableStateOf<StudioDestination?>(null) }
    var guardianSubTab by remember { mutableStateOf(GuardianSubTab.VOICE_GUARDIAN) }
    var showVoiceSettings by remember { mutableStateOf(false) }
    var isAppLocked by remember { mutableStateOf(MaxPreferenceStore(ctx).loadPersonalization().appLockEnabled) }
    var lockError by remember { mutableStateOf<String?>(null) }

    var isUiActive by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> isUiActive = true
                Lifecycle.Event.ON_PAUSE,
                Lifecycle.Event.ON_STOP -> {
                    isUiActive = false
                    if (state.personalization.appLockEnabled) {
                        isAppLocked = true
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    BackHandler(enabled = activeStudio != null || currentTab != MainNavTab.HOME) {
        if (activeStudio != null) {
            activeStudio = null
        } else {
            currentTab = MainNavTab.HOME
        }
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
        if (granted) MaxController.listenOnce() else MaxController.notifyMicPermissionMissing()
    }

    val micPermForAlwaysListen = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val micGranted = results[Manifest.permission.RECORD_AUDIO] == true ||
            ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (micGranted) startForegroundVoiceSafely() else MaxController.notifyMicPermissionMissing()
    }

    val bluetoothConnectLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> MaxController.refreshDeviceStates(ctx) }

    val contactsPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> MaxController.dismissContactsPermissionPrompt() }

    val roleRequestLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { _ ->
        MaxController.refreshDeviceStates(ctx)
    }

    fun requestCallScreeningRole() {
        val roleIntent = CallRoleHelper.createRequestCallScreeningRoleIntent(ctx)
        if (roleIntent != null) {
            runCatching { roleRequestLauncher.launch(roleIntent) }
        } else {
            runCatching {
                ctx.startActivity(
                    Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
    }

    val credentialUnlockLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            isAppLocked = false
            lockError = null
        } else {
            lockError = "Device verification cancelled."
        }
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
            add(Manifest.permission.READ_PHONE_STATE)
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
        MaxController.refreshDeviceStates(ctx)
        if (MaxPreferenceStore(ctx).isBackgroundListeningEnabled() &&
            !ListenService.isServiceRunning() &&
            ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        ) {
            startForegroundVoiceSafely()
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
        val hasMic = ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (hasMic) MaxController.listenOnce() else micPermForListenOnce.launch(Manifest.permission.RECORD_AUDIO)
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
                micPermForAlwaysListen.launch(missing.toTypedArray())
                startForegroundVoiceSafely()
            } else {
                micPermForAlwaysListen.launch(missing.toTypedArray())
            }
        }
    }

    fun navigateToStudio(dest: StudioDestination) {
        if (dest == StudioDestination.AUTOMATION) {
            activeStudio = null
            guardianSubTab = GuardianSubTab.AUTOMATION
            currentTab = MainNavTab.GUARDIAN
        } else {
            currentTab = MainNavTab.STUDIOS
            activeStudio = dest
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AnimeHouseBackdrop(
            theme = state.personalization.backgroundTheme,
            haruState = state.haruState,
            modifier = Modifier.fillMaxSize()
        )

        Scaffold(
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets.safeDrawing,
            bottomBar = {
                if (activeStudio == null && !state.showDeviceControls) {
                    NavigationBar(
                        containerColor = MaxSurface.copy(alpha = 0.94f),
                        windowInsets = WindowInsets.navigationBars,
                        modifier = Modifier.testTag("main_bottom_nav")
                    ) {
                        val icons = mapOf(
                            MainNavTab.HOME to Icons.Filled.Home,
                            MainNavTab.STUDIOS to Icons.Filled.AutoAwesome,
                            MainNavTab.GUARDIAN to Icons.Filled.Security,
                            MainNavTab.SETTINGS to Icons.Filled.Settings
                        )
                        MainNavTab.entries.forEach { tab ->
                            NavigationBarItem(
                                selected = currentTab == tab,
                                onClick = {
                                    activeStudio = null
                                    currentTab = tab
                                },
                                icon = {
                                    Icon(
                                        imageVector = icons[tab] ?: Icons.Filled.Home,
                                        contentDescription = tab.label
                                    )
                                },
                                label = { Text(tab.label, maxLines = 1) },
                                modifier = Modifier.testTag("nav_tab_${tab.name}")
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                val activeDest = activeStudio
                if (activeDest != null) {
                    when (activeDest) {
                        StudioDestination.MIND -> MindScreen(onBack = { activeStudio = null })
                        StudioDestination.MEMORY_DASHBOARD -> MemoryDashboardScreen(
                            onBack = { activeStudio = null },
                            onOpenSettingsIdentity = {
                                activeStudio = null
                                currentTab = MainNavTab.SETTINGS
                            }
                        )
                        StudioDestination.BACKUP -> BackupScreen(onBack = { activeStudio = null })
                        StudioDestination.IMAGE_GEN -> ImageGenScreen(onBack = { activeStudio = null })
                        StudioDestination.SCANNER_OCR -> ScannerScreen(onBack = { activeStudio = null })
                        StudioDestination.SOCIAL_STUDIO -> SocialStudioScreen(onBack = { activeStudio = null })
                        StudioDestination.MARKETING_STUDIO -> MarketingStudioScreen(onBack = { activeStudio = null })
                        StudioDestination.CODING_STUDIO -> CodingStudioScreen(onBack = { activeStudio = null })
                        StudioDestination.AUTOMATION -> GuardianHubScreen(
                            uiState = state,
                            initialSubTab = GuardianSubTab.AUTOMATION,
                            onEmergencyStopListening = { MaxController.emergencyStopListening() },
                            onUpdatePersonalization = { MaxController.updatePersonalization(it) },
                            onRequestCallScreeningRole = ::requestCallScreeningRole
                        )
                    }
                } else {
                    when (currentTab) {
                        MainNavTab.HOME -> HomeDashboardScreen(
                            state = state,
                            statusText = statusText,
                            useLive2D = useLive2D,
                            onSpeakClick = ::onSpeakClick,
                            onAlwaysListenClick = ::onAlwaysListenClick,
                            onRequestBluetoothConnectPermission = ::requestBluetoothConnectPermission,
                            onOpenVoiceSettings = { showVoiceSettings = true },
                            onOpenStudio = ::navigateToStudio,
                            onRequestCallScreeningRole = ::requestCallScreeningRole
                        )
                        MainNavTab.STUDIOS -> StudiosHubScreen(
                            onOpenStudio = ::navigateToStudio,
                            onOpenDeviceControls = { MaxController.openDeviceControlScreen() }
                        )
                        MainNavTab.GUARDIAN -> GuardianHubScreen(
                            uiState = state,
                            initialSubTab = guardianSubTab,
                            onEmergencyStopListening = { MaxController.emergencyStopListening() },
                            onUpdatePersonalization = { MaxController.updatePersonalization(it) },
                            onRequestCallScreeningRole = ::requestCallScreeningRole
                        )
                        MainNavTab.SETTINGS -> SettingsScreen(
                            uiState = state,
                            onUpdatePersonalization = { MaxController.updatePersonalization(it) },
                            onUpdateUserIdentity = { MaxController.updateUserIdentity(it) },
                            onResetUserIdentity = { MaxController.resetUserIdentityProfile() },
                            onToggleLanguage = { MaxController.toggleLanguage() },
                            onOpenPersonalityRgb = { MaxController.openPersonalityRgbSheet() },
                            onOpenVoiceSettings = { showVoiceSettings = true },
                            onOpenAvatarPack = { MaxController.openAvatarPackSheet() },
                            onOpenMind = { navigateToStudio(StudioDestination.MIND) },
                            onOpenMemoryDashboard = { navigateToStudio(StudioDestination.MEMORY_DASHBOARD) },
                            onOpenBackup = { navigateToStudio(StudioDestination.BACKUP) },
                            onOpenWatchman = {
                                guardianSubTab = GuardianSubTab.WATCHMAN
                                currentTab = MainNavTab.GUARDIAN
                            },
                            onRequestCallScreeningRole = ::requestCallScreeningRole
                        )
                    }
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
            BackHandler { MaxController.closeDeviceControlScreen() }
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

        if (isAppLocked && state.personalization.appLockEnabled) {
            Surface(
                color = MaxSurface.copy(alpha = 0.98f),
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .testTag("app_lock_overlay")
            ) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(28.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(Icons.Filled.Lock, contentDescription = null, tint = MaxPrimary, modifier = Modifier.size(56.dp))
                    Spacer(Modifier.height(14.dp))
                    Text("MAX AI Locked", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    Text("Unlock with your device biometric or screen PIN to continue.", style = MaterialTheme.typography.bodyMedium)
                    lockError?.let { err ->
                        Spacer(Modifier.height(8.dp))
                        Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                    Spacer(Modifier.height(20.dp))
                    Button(
                        onClick = {
                            if (activity != null) {
                                BiometricLockHelper.authenticate(
                                    activity = activity,
                                    title = "Unlock MAX AI",
                                    subtitle = "Verify your fingerprint, face, or screen lock",
                                    onSuccess = {
                                        isAppLocked = false
                                        lockError = null
                                    },
                                    onFailure = { err -> lockError = err },
                                    onLaunchCredentialIntent = { credentialUnlockLauncher.launch(it) }
                                )
                            } else {
                                isAppLocked = false
                            }
                        },
                        modifier = Modifier.heightIn(min = 50.dp).testTag("app_lock_unlock_button")
                    ) { Text("Unlock MAX AI") }
                }
            }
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
        val (replacementReport, fallbackReport) = remember { Live2DModelCatalog.inspectStatus(ctx) }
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
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(stringResource(R.string.voice_settings_title), style = MaterialTheme.typography.titleLarge)

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                Text("${stringResource(R.string.voice_speed_label)}: ${String.format(Locale.ENGLISH, "%.2fx", settings.speechRate)}", style = MaterialTheme.typography.bodyMedium)
                Slider(value = settings.speechRate, onValueChange = { onSettingsChange(settings.copy(speechRate = it)) }, valueRange = 0.6f..1.5f)
            }

            Column {
                Text("${stringResource(R.string.voice_pitch_label)}: ${String.format(Locale.ENGLISH, "%.2f", settings.pitch)}", style = MaterialTheme.typography.bodyMedium)
                Slider(value = settings.pitch, onValueChange = { onSettingsChange(settings.copy(pitch = it)) }, valueRange = 0.8f..1.5f)
            }

            Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("${stringResource(R.string.voice_hindi_status)} ${report.hindi.statusLabel}", style = MaterialTheme.typography.bodySmall)
                    Text("${stringResource(R.string.voice_english_status)} ${report.english.statusLabel}", style = MaterialTheme.typography.bodySmall)
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onTestHindi, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.voice_test_hi))
                }
                OutlinedButton(onClick = onTestEnglish, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.voice_test_en))
                }
            }

            OutlinedButton(
                onClick = onOpenPersonalityRgb,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("open_personality_rgb_from_voice")
            ) {
                Text(stringResource(R.string.btn_open_personality_rgb))
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.voice_close))
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

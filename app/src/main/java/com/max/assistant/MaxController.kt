package com.max.assistant

import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.provider.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Coordinates speech recognition, local wake-word gating (Hey MAX / Hello MAX / Stop MAX),
 * Android command routing, Gemini AI responses, female Hindi/English TTS, and Haru's animation state machine.
 */
object MaxController {

    data class PendingCall(
        val displayName: String,
        val number: String,
        val canDirectCall: Boolean = false,
        val phoneTypeLabel: String = ""
    )

    data class PendingSocialComment(
        val platform: String,
        val draftText: String,
        val topicHint: String,
        val isHindi: Boolean,
        val postedOnce: Boolean = false
    )

    data class PendingDeviceAction(
        val actionType: DeviceCommandParser.ConfirmedActionType,
        val title: String,
        val prompt: String
    )

    enum class WakeAction {
        NONE,
        WAKE_AND_LISTEN,
        WAKE_WITH_COMMAND,
        STOP_LISTENING
    }

    data class WakeMatch(
        val action: WakeAction,
        val commandText: String = ""
    )

    data class UiState(
        val haruState: HaruState = HaruState.IDLE,
        val waving: Boolean = false,
        val heard: String = "",
        val reply: String = "",
        val isLoadingAi: Boolean = false,
        val errorMessage: String? = null,
        val canRetrySpeech: Boolean = false,
        val conversationOn: Boolean = false,
        val wakeWordOn: Boolean = true,
        val langLabel: String = "हिंदी",
        val showDeviceControls: Boolean = false,
        val showInstalledApps: Boolean = false,
        val showAvatarPackSheet: Boolean = false,
        val previewNewCharacter: Boolean = false,
        val installedApps: List<UniversalAppLauncher.InstalledAppInfo> = emptyList(),
        val installedAppsQuery: String = "",
        val pendingCall: PendingCall? = null,
        val pendingContacts: List<PhoneActions.ContactCandidate> = emptyList(),
        val pendingAppChoices: List<UniversalAppLauncher.AppChoice> = emptyList(),
        val pendingComment: PendingSocialComment? = null,
        val pendingDeviceAction: PendingDeviceAction? = null,
        val pendingDevicePermission: DeviceControlManager.PermissionKind? = null,
        val deviceStatus: DeviceControlManager.DeviceStatusSnapshot = DeviceControlManager.DeviceStatusSnapshot(),
        val needsNotificationAccess: Boolean = false,
        val batteryOptimizationIgnored: Boolean = true,
        val voiceSettings: MaxVoice.VoiceSettings = MaxVoice.VoiceSettings(),
        val voiceReport: MaxVoice.VoiceAvailabilityReport = MaxVoice.VoiceAvailabilityReport(),
        val personalityMode: PersonalityMode = PersonalityMode.SWEET_AND_CARING,
        val rgbSettings: RgbEdgeSettings = RgbEdgeSettings(),
        val personalization: AssistantPersonalization = AssistantPersonalization(),
        val showPersonalityRgbSheet: Boolean = false,
        val pendingContactsPermission: Boolean = false,
        val userIdentity: UserIdentityStore.UserIdentityProfile = UserIdentityStore.UserIdentityProfile(),
        val pendingIdentityConfirmation: IdentityVoiceCommandParser.PendingIdentityConfirmation? = null,
        val activeIncomingCall: CallSessionManager.IncomingCallState? = null,
        val callScreeningRoleHeld: Boolean = false,
        val readPhoneStateGranted: Boolean = false,
        val pendingPlayStoreFallbackQuery: String? = null,
        val pendingDisabledAppPackage: String? = null
    )

    private val _uiState = MutableStateFlow(UiState())
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    private val _speechAmplitude = MutableStateFlow(0f)
    val speechAmplitude: StateFlow<Float> = _speechAmplitude.asStateFlow()

    private var prefStore: MaxPreferenceStore? = null

    private lateinit var app: Context
    private lateinit var speech: SpeechListener
    private lateinit var voice: MaxVoice
    private lateinit var brain: GeminiBrain
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private var ready = false
    private var greeted = false
    private var speaking = false
    private var manual = false
    private var awaitingCommand = false
    private var awaitingCommandSinceMs = 0L
    private var attachedListenService: ListenService? = null
    private var postSpeechEmotion: HaruState = HaruState.IDLE
    private var emotionResetJob: Job? = null
    private var waveJob: Job? = null
    private var aiJob: Job? = null
    private var relistenJob: Job? = null
    private var resumeListeningAfterCall = false

    // Duplicate command suppression & bounded non-silence retry backoff
    private var lastCommandNormalized: String = ""
    private var lastCommandTimestampMs: Long = 0L
    private var lastCommandFailed: Boolean = false
    private var inFlightAiNormalized: String? = null
    internal var consecutiveSpeechErrors: Int = 0
        private set

    private val WAKE_GREET_WORD_REGEX = Regex(
        "(?:^|\\s)(?:hey|hello|hi|ok|okay|हे|हाय|हेलो|हैलो|ओके|सुनो|अरे)\\s+(?:max|मैक्स|मेक्स|मैक्क्स|macs|mex|macks)(?:\\s|[,.?!।]|$)",
        RegexOption.IGNORE_CASE
    )
    private val STANDALONE_MAX_PREFIX_REGEX = Regex(
        "^(?:max|मैक्स|मेक्स|मैक्क्स|macs|mex|macks)(?:\\s|[,.?!।]|$)",
        RegexOption.IGNORE_CASE
    )
    private val STANDALONE_MAX_ANYWHERE_REGEX = Regex(
        "(?:^|\\s)(?:max|मैक्स|मेक्स|मैक्क्स|macs|mex|macks)(?:\\s|[,.?!।]|$)",
        RegexOption.IGNORE_CASE
    )

    internal fun isInitialized(): Boolean = ready

    fun init(ctx: Context) {
        if (ready) {
            val newApp = ctx.applicationContext
            if (app !== newApp) {
                app = newApp
                val refreshedStore = MaxPreferenceStore(newApp)
                prefStore = refreshedStore
                _uiState.update {
                    it.copy(
                        personalityMode = refreshedStore.loadPersonalityMode(),
                        rgbSettings = refreshedStore.loadRgbSettings(),
                        personalization = refreshedStore.loadPersonalization(),
                        userIdentity = UserIdentityStore.loadProfile(newApp)
                    )
                }
            }
            AppLaunchManager.ensureInitialized(ctx)
            refreshDeviceStates(ctx)
            return
        }
        ready = true
        app = ctx.applicationContext
        val store = MaxPreferenceStore(app)
        prefStore = store
        val savedPersonality = store.loadPersonalityMode()
        val savedRgb = store.loadRgbSettings()
        val savedPersonalization = store.loadPersonalization()
        val savedIdentity = UserIdentityStore.loadProfile(app)
        brain = GeminiBrain(context = app)
        AppLaunchManager.ensureInitialized(app)
        AutomationEngine.registerBatteryPowerReceiver(app) { autoMsg ->
            if (_uiState.value.personalization.watchmanAlertsEnabled && ready) {
                speakAutomationAnnouncement(autoMsg)
            }
        }
        scope.launch(Dispatchers.IO) {
            runCatching { BackupRestoreManager.runScheduledBackupIfDue(app) }
        }
        AppLaunchManager.addRegistryChangeListener { latestApps ->
            _uiState.update { state ->
                if (state.showInstalledApps || state.installedApps.isNotEmpty()) {
                    state.copy(installedApps = latestApps)
                } else {
                    state
                }
            }
        }
        DeviceControlManager.setOnTorchChangedListener { enabled ->
            _uiState.update {
                it.copy(deviceStatus = it.deviceStatus.copy(torchEnabled = enabled))
            }
        }
        DeviceControlManager.registerTorchCallback(app)

        voice = MaxVoice(
            app,
            onStart = {
                speaking = true
                relistenJob?.cancel()
                emotionResetJob?.cancel()
                _uiState.update {
                    it.copy(
                        haruState = HaruState.SPEAKING,
                        isLoadingAi = false
                    )
                }
            },
            onDone = {
                speaking = false
                _speechAmplitude.value = 0f
                val targetState = postSpeechEmotion
                postSpeechEmotion = HaruState.IDLE
                _uiState.update { it.copy(haruState = targetState) }
                if (targetState != HaruState.IDLE) {
                    scheduleReturnToIdle()
                }
                relisten(350)
            },
            onReportUpdated = { report ->
                _uiState.update { it.copy(voiceReport = report) }
            },
            onSpeechAmplitude = { amp ->
                _speechAmplitude.value = amp
            }
        )
        _uiState.update {
            it.copy(
                voiceSettings = voice.getSettings(),
                personalityMode = savedPersonality,
                rgbSettings = savedRgb,
                personalization = savedPersonalization,
                userIdentity = savedIdentity
            )
        }
        CallStateMonitor.ensureRegistered(app)
        refreshDeviceStates(app)

        speech = SpeechListener(
            app,
            onPartial = { partial ->
                if (!gated()) {
                    _uiState.update { it.copy(heard = partial) }
                }
            },
            onFinal = { finalText ->
                consecutiveSpeechErrors = 0
                _uiState.update {
                    it.copy(
                        errorMessage = null,
                        canRetrySpeech = false
                    )
                }
                handle(finalText)
            },
            onStatus = { status ->
                when (status) {
                    "listening", "hearing" -> {
                        if (!gated() && !speaking) {
                            emotionResetJob?.cancel()
                            _uiState.update {
                                it.copy(
                                    haruState = HaruState.LISTENING,
                                    errorMessage = null,
                                    canRetrySpeech = false
                                )
                            }
                        }
                    }
                }
            },
            onErrorInfo = { info ->
                handleSpeechErrorInfo(info)
            }
        )
    }

    fun attachListenService(service: ListenService) {
        attachedListenService = service
        if (ready) {
            speech.updateContext(service, restartIfActive = speech.isCurrentlyListening())
        }
    }

    fun detachListenService(service: ListenService) {
        if (attachedListenService === service) {
            attachedListenService = null
            if (ready) {
                speech.updateContext(app, restartIfActive = false)
            }
        }
    }

    fun onAppVisibilityChanged(
        inForeground: Boolean,
        ctx: Context = if (ready) app else throw IllegalStateException()
    ) {
        if (!ready) return
        if (inForeground) {
            refreshDeviceStates(ctx)
        }
        ensureBackgroundListeningAlive()
    }

    fun ensureBackgroundListeningAlive() {
        if (!ready) return
        val state = _uiState.value
        if (!state.conversationOn) return
        if (awaitingCommand && (System.currentTimeMillis() - awaitingCommandSinceMs) > AWAITING_COMMAND_TIMEOUT_MS) {
            awaitingCommand = false
        }
        if (!speaking && !state.isLoadingAi && !speech.isCurrentlyListening() && relistenJob?.isActive != true) {
            relisten(150L)
        }
    }

    internal fun handleSpeechErrorInfo(info: SpeechListener.SpeechErrorInfo) {
        val state = _uiState.value
        if (!info.isSilenceTimeout && ready) {
            VoiceGuardianStore.recordCommand(
                ctx = app,
                heardText = "Speech Recognition",
                outcomeLabel = "Error",
                succeeded = false,
                errorDetail = info.message
            )
        }
        if (info.isPermissionError || info.isServiceUnavailable) {
            consecutiveSpeechErrors = 0
            if (state.conversationOn && ready) {
                ListenService.stop(app)
            }
            _uiState.update {
                it.copy(
                    conversationOn = false,
                    haruState = HaruState.ERROR,
                    errorMessage = info.message,
                    canRetrySpeech = false
                )
            }
            return
        }

        if (state.conversationOn) {
            if (info.isSilenceTimeout) {
                // Quiet intervals while waiting for "Hey MAX" are normal: keep Always-Listen alive indefinitely.
                consecutiveSpeechErrors = 0
                if (!speaking && !state.isLoadingAi) {
                    _uiState.update { it.copy(haruState = HaruState.IDLE, errorMessage = null, canRetrySpeech = false) }
                }
                if (ready) {
                    ListenService.updateNotification(app, ListenService.currentSubtitle(app))
                }
                relisten(SILENCE_RELISTEN_DELAY_MS)
                return
            }

            if (info.isRetryable) {
                consecutiveSpeechErrors++
                val exponential = (1000L shl (consecutiveSpeechErrors - 1).coerceAtMost(3)).coerceAtMost(8000L)
                if (consecutiveSpeechErrors <= MAX_REAL_ERROR_RETRIES) {
                    val backoff = maxOf(info.suggestedBackoffMs, exponential)
                    if (!speaking) {
                        _uiState.update {
                            it.copy(
                                haruState = HaruState.IDLE,
                                errorMessage = null,
                                canRetrySpeech = false
                            )
                        }
                    }
                    relisten(backoff)
                    return
                }
                // After repeated transient contention (e.g., YouTube/Chrome holding audio focus or offline),
                // surface status in notification/UI AND keep periodic recovery probes alive while Always-Listen is on.
                _uiState.update {
                    it.copy(
                        haruState = HaruState.ERROR,
                        errorMessage = info.message,
                        canRetrySpeech = true
                    )
                }
                if (ready) {
                    ListenService.updateNotification(app, ListenService.currentSubtitle(app))
                }
                relisten(RECOVERY_RELISTEN_DELAY_MS)
                return
            }

            _uiState.update {
                it.copy(
                    haruState = HaruState.ERROR,
                    errorMessage = info.message,
                    canRetrySpeech = info.isRetryable
                )
            }
            if (ready) {
                ListenService.updateNotification(app, ListenService.currentSubtitle(app))
            }
        } else if (!speaking) {
            _uiState.update {
                it.copy(
                    haruState = HaruState.ERROR,
                    errorMessage = info.message,
                    canRetrySpeech = info.isRetryable
                )
            }
        }
    }

    fun refreshDeviceStates(ctx: Context = if (ready) app else throw IllegalStateException()) {
        val ignored = isIgnoringBatteryOptimizations(ctx)
        val snapshot = DeviceControlManager.getStatusSnapshot(ctx)
        val screeningHeld = CallRoleHelper.isCallScreeningRoleHeld(ctx)
        val phoneStateGranted = CallStateMonitor.hasReadPhoneStatePermission(ctx)
        if (phoneStateGranted) {
            CallStateMonitor.ensureRegistered(ctx)
        }
        _uiState.update {
            it.copy(
                batteryOptimizationIgnored = ignored,
                deviceStatus = snapshot,
                callScreeningRoleHeld = screeningHeld,
                readPhoneStateGranted = phoneStateGranted
            )
        }
    }

    internal fun isIgnoringBatteryOptimizations(ctx: Context): Boolean {
        return try {
            val pm = ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
            pm.isIgnoringBatteryOptimizations(ctx.packageName)
        } catch (_: Exception) {
            true
        }
    }

    fun openBatteryOptimizationSettings(ctx: Context) {
        try {
            ctx.startActivity(
                Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Exception) {
            PhoneActions.openSettings(ctx)
        }
    }

    private fun scheduleReturnToIdle(delayMs: Long = 1800L) {
        emotionResetJob?.cancel()
        emotionResetJob = scope.launch {
            delay(delayMs)
            val cur = _uiState.value.haruState
            if (!speaking && cur != HaruState.LISTENING && cur != HaruState.THINKING) {
                _uiState.update { it.copy(haruState = HaruState.IDLE) }
            }
        }
    }

    /** True while MAX waits locally for "Hey MAX" / "Hello MAX" / "Stop MAX" in Always-Listen mode. */
    private fun gated(): Boolean {
        val state = _uiState.value
        return state.conversationOn && state.wakeWordOn && !manual && !awaitingCommand
    }

    private fun relisten(delayMs: Long = 350L) {
        relistenJob?.cancel()
        val stateSnapshot = _uiState.value
        if (!stateSnapshot.conversationOn) return
        if (stateSnapshot.activeIncomingCall != null && ready && CallStateMonitor.hasReadPhoneStatePermission(app)) {
            resumeListeningAfterCall = true
            return
        }
        relistenJob = scope.launch {
            delay(delayMs)
            val state = _uiState.value
            if (state.conversationOn && !speaking && !state.isLoadingAi && !speech.isCurrentlyListening()) {
                speech.start()
            }
        }
    }

    fun greetIfNeeded() {
        if (greeted) return
        greeted = true
        greet()
    }

    fun greet() {
        wave()
        postSpeechEmotion = HaruState.HAPPY
        val identity = _uiState.value.userIdentity
        val isHindi = when (identity.languagePreference) {
            UserIdentityStore.LanguagePreference.ENGLISH -> false
            UserIdentityStore.LanguagePreference.HINDI,
            UserIdentityStore.LanguagePreference.HINGLISH -> true
            UserIdentityStore.LanguagePreference.AUTO -> !ready || speech.isHindiSelected()
        }
        say(buildPersonalizedGreeting(_uiState.value.personalityMode, identity, isHindi))
    }

    internal fun buildPersonalizedGreeting(
        personalityMode: PersonalityMode,
        identity: UserIdentityStore.UserIdentityProfile,
        isHindi: Boolean
    ): String {
        val aiName = identity.resolvedAssistantName()
        val hiAiName = if (aiName.equals(UserIdentityStore.DEFAULT_ASSISTANT_NAME, ignoreCase = true)) {
            "मैक्स"
        } else {
            aiName
        }
        val name = identity.activeDisplayName()
        if (name.isBlank()) {
            return personalityMode.greetingLine(isHindi = isHindi, assistantName = aiName)
        }
        return when (identity.languagePreference) {
            UserIdentityStore.LanguagePreference.ENGLISH -> when (personalityMode) {
                PersonalityMode.SWEET_AND_CARING -> "Hello $name! I'm $aiName, how can I help you today?"
                PersonalityMode.CALM_AND_SUPPORTIVE -> "Hello $name, I'm $aiName. I'm right here whenever you're ready."
                PersonalityMode.BEST_FRIEND -> "Hey $name! I'm $aiName—what's up? Tell me what we're doing today!"
            }
            UserIdentityStore.LanguagePreference.HINGLISH,
            UserIdentityStore.LanguagePreference.HINDI,
            UserIdentityStore.LanguagePreference.AUTO -> if (isHindi) {
                when (personalityMode) {
                    PersonalityMode.SWEET_AND_CARING -> "Hello $name! मैं $hiAiName हूँ, आज मैं आपकी क्या मदद कर सकती हूँ?"
                    PersonalityMode.CALM_AND_SUPPORTIVE -> "नमस्ते $name, मैं $hiAiName हूँ। बताइए, आज किस काम में सहायता करूँ?"
                    PersonalityMode.BEST_FRIEND -> "अरे $name! मैं $hiAiName हूँ—क्या हाल है? बताओ आज क्या काम है!"
                }
            } else {
                when (personalityMode) {
                    PersonalityMode.SWEET_AND_CARING -> "Hello $name! I'm $aiName, how can I help you today?"
                    PersonalityMode.CALM_AND_SUPPORTIVE -> "Hello $name, I'm $aiName. I'm right here whenever you're ready."
                    PersonalityMode.BEST_FRIEND -> "Hey $name! I'm $aiName—what's up? How can I help today?"
                }
            }
        }
    }

    fun wave() {
        waveJob?.cancel()
        _uiState.update { it.copy(waving = true, haruState = HaruState.GREETING) }
        waveJob = scope.launch {
            delay(2800)
            _uiState.update { it.copy(waving = false) }
        }
    }

    fun listenOnce() {
        if (!ready) return
        relistenJob?.cancel()
        emotionResetJob?.cancel()
        aiJob?.cancel()
        consecutiveSpeechErrors = 0
        voice.stop()
        manual = true
        _uiState.update {
            it.copy(
                isLoadingAi = false,
                errorMessage = null,
                canRetrySpeech = false,
                haruState = HaruState.LISTENING
            )
        }
        speech.start()
    }

    fun retryListening() {
        if (_uiState.value.conversationOn) {
            consecutiveSpeechErrors = 0
            relisten(150L)
        } else {
            listenOnce()
        }
    }

    fun setConversation(on: Boolean) {
        if (!ready) return
        relistenJob?.cancel()
        _uiState.update {
            it.copy(
                conversationOn = on,
                errorMessage = null,
                canRetrySpeech = false
            )
        }
        awaitingCommand = false
        awaitingCommandSinceMs = 0L
        manual = false
        consecutiveSpeechErrors = 0
        if (on) {
            ListenService.updateNotification(app, ListenService.currentSubtitle(app))
            if (!speaking && !speech.isCurrentlyListening()) {
                speech.start()
            }
        } else {
            aiJob?.cancel()
            inFlightAiNormalized = null
            speech.stop()
            if (!speaking) {
                _uiState.update { it.copy(isLoadingAi = false, haruState = HaruState.IDLE) }
            }
        }
    }

    fun toggleWakeWord() {
        awaitingCommand = false
        _uiState.update { it.copy(wakeWordOn = !it.wakeWordOn) }
        if (ready && _uiState.value.conversationOn) {
            ListenService.updateNotification(app, ListenService.currentSubtitle(app))
        }
    }

    fun toggleLanguage() {
        if (!ready) return
        speech.toggleLanguage()
        val label = if (speech.isHindiSelected()) "हिंदी" else "English"
        _uiState.update { it.copy(langLabel = label) }
    }

    fun updateVoiceSettings(settings: MaxVoice.VoiceSettings) {
        if (!ready) return
        voice.updateSettings(settings)
        _uiState.update { it.copy(voiceSettings = voice.getSettings()) }
    }

    fun testHindiVoice() {
        if (!ready) return
        postSpeechEmotion = HaruState.HAPPY
        say("नमस्ते! मेरी हिंदी आवाज़ कैसी लग रही है?")
    }

    fun testEnglishVoice() {
        if (!ready) return
        postSpeechEmotion = HaruState.HAPPY
        say("Hello! Here is a quick test of my English voice.")
    }

    fun selectPendingContact(candidate: PhoneActions.ContactCandidate) {
        val canDirectCall = ready && PhoneActions.hasCallPhonePermission(app)
        val isHindi = !ready || speech.isHindiSelected()
        _uiState.update {
            it.copy(
                pendingContacts = emptyList(),
                pendingCall = PendingCall(
                    displayName = candidate.displayName,
                    number = candidate.number,
                    canDirectCall = canDirectCall,
                    phoneTypeLabel = candidate.phoneTypeLabel
                )
            )
        }
        val numLabel = if (candidate.phoneTypeLabel.isNotBlank()) {
            "${candidate.phoneTypeLabel}, ${candidate.number}"
        } else {
            candidate.number
        }
        postSpeechEmotion = HaruState.LISTENING
        if (ready) {
            say(
                if (isHindi) "${candidate.displayName} ($numLabel) को डायल करूँ? हाँ बोलिए या बटन दबाइए।"
                else "Should I dial ${candidate.displayName} ($numLabel)? Say yes or tap to confirm."
            )
        }
    }

    fun dismissContactsPermissionPrompt() {
        _uiState.update { it.copy(pendingContactsPermission = false) }
    }

    fun cancelPendingContacts() {
        if (_uiState.value.pendingContacts.isEmpty()) return
        lastCommandNormalized = ""
        _uiState.update { it.copy(pendingContacts = emptyList()) }
        postSpeechEmotion = HaruState.IDLE
        if (ready) {
            say(
                if (speech.isHindiSelected()) "ठीक है, कॉन्टैक्ट चुनना रद्द कर दिया।"
                else "Okay, contact selection cancelled."
            )
        }
    }

    fun confirmPendingCall(useDirectCall: Boolean = false) {
        val pending = _uiState.value.pendingCall ?: return
        lastCommandNormalized = ""
        _uiState.update { it.copy(pendingCall = null) }
        if (!ready) return
        val isHindi = speech.isHindiSelected()
        when (
            val callRes = PhoneActions.executeConfirmedCallDetailed(
                ctx = app,
                number = pending.number,
                preferDirectCall = useDirectCall,
                isHindi = isHindi
            )
        ) {
            PhoneActions.LaunchAttemptResult.Launched -> {
                postSpeechEmotion = HaruState.HAPPY
                say(
                    if (useDirectCall && PhoneActions.hasCallPhonePermission(app)) {
                        if (isHindi) "${pending.displayName} को कॉल लगा रही हूँ।"
                        else "Calling ${pending.displayName}."
                    } else {
                        if (isHindi) "${pending.displayName} के लिए डायलर खोल रही हूँ।"
                        else "Opening dialer for ${pending.displayName}."
                    }
                )
            }
            is PhoneActions.LaunchAttemptResult.BlockedInBackground -> {
                postSpeechEmotion = HaruState.SAD
                say(
                    BackgroundLaunchPolicy.formatBlockedLaunchMessage(
                        appLabel = callRes.label,
                        notificationPosted = callRes.notificationPosted,
                        isLockScreen = callRes.isLockScreen,
                        isHindi = isHindi
                    )
                )
            }
            PhoneActions.LaunchAttemptResult.Failed -> {
                postSpeechEmotion = HaruState.SAD
                say(
                    if (isHindi) "डायलर या कॉल शुरू नहीं हो सका। कृपया अनुमति जांचें।"
                    else "I couldn't open the dialer or place the call. Please check permissions."
                )
            }
        }
    }

    fun cancelPendingCall() {
        if (_uiState.value.pendingCall == null) return
        lastCommandNormalized = ""
        _uiState.update { it.copy(pendingCall = null) }
        postSpeechEmotion = HaruState.IDLE
        if (ready) {
            say(
                if (speech.isHindiSelected()) "ठीक है, कॉल रद्द कर दिया।"
                else "Okay, call cancelled."
            )
        }
    }

    fun updatePendingCommentDraft(newDraft: String) {
        _uiState.update { state ->
            val current = state.pendingComment ?: return@update state
            state.copy(pendingComment = current.copy(draftText = newDraft))
        }
    }

    fun confirmPostPendingComment() {
        val pending = _uiState.value.pendingComment ?: return
        if (pending.postedOnce) return
        val textToPost = pending.draftText.trim()
        if (textToPost.isEmpty()) return

        val isHindi = pending.isHindi
        val acc = MaxAccessibilityService.instance
        if (acc == null) {
            postSpeechEmotion = HaruState.SAD
            if (ready) {
                say(
                    if (isHindi) "कमेंट पोस्ट करने के लिए पहले Accessibility में MAX चालू कीजिए। आपका ड्राफ्ट सुरक्षित है।"
                    else "Please enable MAX in Accessibility settings first to insert the comment. Your draft is saved."
                )
            }
            return
        }

        // Single-post lock BEFORE invoking accessibility so rapid taps/voice can never double-post
        _uiState.update { it.copy(pendingComment = pending.copy(postedOnce = true)) }

        when (val result = acc.postConfirmedComment(textToPost)) {
            MaxAccessibilityService.SocialActionResult.Success -> {
                _uiState.update { it.copy(pendingComment = null) }
                postSpeechEmotion = HaruState.HAPPY
                if (ready) {
                    say(
                        if (isHindi) "${pending.platform} पर आपका कमेंट पोस्ट कर दिया।"
                        else "Posted your confirmed comment on ${pending.platform}."
                    )
                }
            }
            is MaxAccessibilityService.SocialActionResult.SecurityOrLoginBlocked -> {
                _uiState.update { it.copy(pendingComment = null) }
                postSpeechEmotion = HaruState.SAD
                if (ready) {
                    say(
                        if (isHindi) "यहाँ लॉगिन या सुरक्षा जांच (${result.reason}) है। कृपया इसे खुद पूरा करें।"
                        else "A login or security verification (${result.reason}) was detected. Please complete it yourself."
                    )
                }
            }
            MaxAccessibilityService.SocialActionResult.TargetNotFound -> {
                // Keep draft open so user can open the comment box and confirm once
                _uiState.update { it.copy(pendingComment = pending.copy(postedOnce = false)) }
                postSpeechEmotion = HaruState.SAD
                if (ready) {
                    say(
                        if (isHindi) "कमेंट बॉक्स नहीं मिला। पहले वीडियो के कमेंट बॉक्स को खोलकर दोबारा कन्फर्म करें।"
                        else "I couldn't find the comment input box. Open the comments box on screen and confirm again."
                    )
                }
            }
        }
    }

    fun regeneratePendingComment() {
        val pending = _uiState.value.pendingComment ?: return
        draftCommentWithGemini(pending.platform, pending.topicHint, pending.isHindi)
    }

    fun cancelPendingComment() {
        val pending = _uiState.value.pendingComment ?: return
        _uiState.update { it.copy(pendingComment = null) }
        postSpeechEmotion = HaruState.IDLE
        if (ready) {
            say(
                if (pending.isHindi) "ठीक है, कमेंट पोस्ट नहीं किया।"
                else "Okay, comment cancelled and not posted."
            )
        }
    }

    fun launchAppChoice(choice: UniversalAppLauncher.AppChoice) {
        lastCommandNormalized = ""
        _uiState.update { it.copy(pendingAppChoices = emptyList()) }
        if (!ready) return
        if (UniversalAppLauncher.shouldBlockDuplicateLaunch(choice.packageName)) return
        val isHindi = speech.isHindiSelected()
        when (val outcome = UniversalAppLauncher.launchChoice(app, choice, isHindi)) {
            is UniversalAppLauncher.LaunchOutcome.Launched -> {
                UniversalAppLauncher.recordAppLaunch(outcome.packageName)
                postSpeechEmotion = HaruState.HAPPY
                say(if (isHindi) "${outcome.appLabel} खोल रही हूँ।" else "Opening ${outcome.appLabel}.")
            }
            is UniversalAppLauncher.LaunchOutcome.BlockedByBackgroundRestriction -> {
                postSpeechEmotion = HaruState.SAD
                say(
                    BackgroundLaunchPolicy.formatBlockedLaunchMessage(
                        appLabel = outcome.appLabel,
                        notificationPosted = outcome.notificationPosted,
                        isLockScreen = outcome.isLockScreen,
                        isHindi = isHindi
                    )
                )
            }
            is UniversalAppLauncher.LaunchOutcome.Disabled -> {
                postSpeechEmotion = HaruState.SAD
                say(
                    if (isHindi) "यह ऐप (${outcome.appLabel}) आपके फोन में बंद (disabled) है।"
                    else "${outcome.appLabel} is disabled on your phone."
                )
            }
            is UniversalAppLauncher.LaunchOutcome.NoLauncherActivity -> {
                postSpeechEmotion = HaruState.SAD
                say(
                    if (isHindi) "${outcome.appLabel} ऐप को सीधे खोलने के लिए कोई launcher स्क्रीन नहीं मिली।"
                    else "${outcome.appLabel} doesn't have a launchable screen."
                )
            }
            else -> {
                postSpeechEmotion = HaruState.SAD
                say(
                    if (isHindi) "${choice.label} ऐप खोलने में दिक्कत आई।"
                    else "Couldn't open ${choice.label}."
                )
            }
        }
    }

    fun cancelPendingAppChoices() {
        if (_uiState.value.pendingAppChoices.isEmpty()) return
        lastCommandNormalized = ""
        _uiState.update { it.copy(pendingAppChoices = emptyList()) }
        postSpeechEmotion = HaruState.IDLE
        say(
            if (speech.isHindiSelected()) "ठीक है, रद्द कर दिया।"
            else "Okay, cancelled."
        )
    }

    fun openPendingPlayStoreFallback() {
        val query = _uiState.value.pendingPlayStoreFallbackQuery ?: return
        _uiState.update { it.copy(pendingPlayStoreFallbackQuery = null) }
        if (!ready) return
        val isHindi = speech.isHindiSelected()
        when (val res = PhoneActions.openPlayStoreForAppDetailed(app, query, isHindi)) {
            PhoneActions.LaunchAttemptResult.Launched -> {
                postSpeechEmotion = HaruState.HAPPY
                say(
                    if (isHindi) "Play Store पर $query खोल रही हूँ।"
                    else "Opening $query on Play Store."
                )
            }
            is PhoneActions.LaunchAttemptResult.BlockedInBackground -> {
                postSpeechEmotion = HaruState.SAD
                say(
                    BackgroundLaunchPolicy.formatBlockedLaunchMessage(
                        appLabel = res.label,
                        notificationPosted = res.notificationPosted,
                        isLockScreen = res.isLockScreen,
                        isHindi = isHindi
                    )
                )
            }
            PhoneActions.LaunchAttemptResult.Failed -> {
                postSpeechEmotion = HaruState.SAD
                say(
                    if (isHindi) "Play Store नहीं खुल पाया।"
                    else "I couldn't open Google Play Store."
                )
            }
        }
    }

    fun dismissPendingPlayStoreFallback() {
        _uiState.update { it.copy(pendingPlayStoreFallbackQuery = null) }
    }

    fun openPendingDisabledAppSettings() {
        val pkg = _uiState.value.pendingDisabledAppPackage ?: return
        _uiState.update { it.copy(pendingDisabledAppPackage = null) }
        if (!ready) return
        val settingsIntent = UniversalAppLauncher.buildAppDetailsSettingsIntent(app, pkg) ?: return
        AppLaunchManager.launchExternalIntent(app, "App Info", pkg, settingsIntent, speech.isHindiSelected())
    }

    fun dismissPendingDisabledAppSettings() {
        _uiState.update { it.copy(pendingDisabledAppPackage = null) }
    }

    fun openNotificationListenerSettings(ctx: Context) {
        _uiState.update { it.copy(needsNotificationAccess = false) }
        ctx.startActivity(
            Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    fun dismissNotificationAccessPrompt() {
        _uiState.update { it.copy(needsNotificationAccess = false) }
    }

    fun openDeviceControlScreen() {
        if (ready) refreshDeviceStates(app)
        _uiState.update { it.copy(showDeviceControls = true) }
    }

    fun closeDeviceControlScreen() {
        _uiState.update { it.copy(showDeviceControls = false) }
    }

    fun confirmPendingDeviceAction() {
        val pending = _uiState.value.pendingDeviceAction ?: return
        _uiState.update { it.copy(pendingDeviceAction = null) }
        if (!ready) return
        val isHindi = speech.isHindiSelected()
        val outcome = when (pending.actionType) {
            DeviceCommandParser.ConfirmedActionType.DISABLE_WIFI_LEGACY ->
                DeviceControlManager.setWifiEnabled(app, enable = false, isHindi = isHindi)
            DeviceCommandParser.ConfirmedActionType.DISABLE_BLUETOOTH_LEGACY ->
                DeviceControlManager.setBluetoothEnabled(app, enable = false, isHindi = isHindi)
            DeviceCommandParser.ConfirmedActionType.ENABLE_DND ->
                DeviceControlManager.setDoNotDisturb(app, enable = true, isHindi = isHindi)
        }
        applyDeviceOutcome(outcome)
    }

    fun cancelPendingDeviceAction() {
        if (_uiState.value.pendingDeviceAction == null) return
        _uiState.update { it.copy(pendingDeviceAction = null) }
        postSpeechEmotion = HaruState.IDLE
        if (ready) {
            say(
                if (speech.isHindiSelected()) "ठीक है, बदलाव रद्द कर दिया।"
                else "Okay, cancelled that change."
            )
        }
    }

    fun dismissPendingDevicePermission() {
        _uiState.update { it.copy(pendingDevicePermission = null) }
    }

    fun confirmPendingIdentity() {
        val pending = _uiState.value.pendingIdentityConfirmation ?: return
        _uiState.update { it.copy(pendingIdentityConfirmation = null) }
        if (!ready) return
        val reply = when (pending.kind) {
            IdentityVoiceCommandParser.PendingIdentityKind.SET_PREFERRED_NAME,
            IdentityVoiceCommandParser.PendingIdentityKind.CHANGE_PREFERRED_NAME -> {
                when (val outcome = UserIdentityStore.setConfirmedPreferredName(app, pending.targetName)) {
                    is UserIdentityStore.SaveOutcome.Saved -> {
                        if (ready) brain.clearModelCache()
                        _uiState.update { it.copy(userIdentity = outcome.data) }
                        if (pending.isHindi) {
                            "ठीक है! अब से मैं तुम्हें ${outcome.data.activeDisplayName()} कहकर बुलाऊँगी।"
                        } else {
                            "Got it! From now on I will address you as ${outcome.data.activeDisplayName()}."
                        }
                    }
                    is UserIdentityStore.SaveOutcome.BlockedSensitive -> outcome.reason
                    is UserIdentityStore.SaveOutcome.Invalid -> outcome.reason
                }
            }
            IdentityVoiceCommandParser.PendingIdentityKind.SET_NICKNAME -> {
                when (val outcome = UserIdentityStore.setConfirmedNickname(app, pending.targetName)) {
                    is UserIdentityStore.SaveOutcome.Saved -> {
                        if (ready) brain.clearModelCache()
                        _uiState.update { it.copy(userIdentity = outcome.data) }
                        if (pending.isHindi) {
                            "सेव कर लिया! तुम्हारा निकनेम ${outcome.data.nickname} याद रखूँगी।"
                        } else {
                            "Saved! I will remember your nickname ${outcome.data.nickname}."
                        }
                    }
                    is UserIdentityStore.SaveOutcome.BlockedSensitive -> outcome.reason
                    is UserIdentityStore.SaveOutcome.Invalid -> outcome.reason
                }
            }
            IdentityVoiceCommandParser.PendingIdentityKind.SET_ASSISTANT_NAME -> {
                when (val outcome = UserIdentityStore.setConfirmedAssistantName(app, pending.targetName)) {
                    is UserIdentityStore.SaveOutcome.Saved -> {
                        if (ready) brain.clearModelCache()
                        _uiState.update { it.copy(userIdentity = outcome.data) }
                        val savedAi = outcome.data.resolvedAssistantName()
                        if (pending.isHindi) {
                            "ठीक है! अब से मेरा नाम $savedAi है। बताइए, मैं आपकी क्या मदद कर सकती हूँ?"
                        } else {
                            "Got it! My name is now $savedAi. How can I help you today?"
                        }
                    }
                    is UserIdentityStore.SaveOutcome.BlockedSensitive -> outcome.reason
                    is UserIdentityStore.SaveOutcome.Invalid -> outcome.reason
                }
            }
            IdentityVoiceCommandParser.PendingIdentityKind.SAVE_PERSON_MEMORY -> {
                when (
                    val outcome = UserIdentityStore.addOrUpdatePerson(
                        ctx = app,
                        name = pending.targetName,
                        relationship = pending.relationship,
                        notes = pending.notes
                    )
                ) {
                    is UserIdentityStore.SaveOutcome.Saved -> {
                        val relPart = if (outcome.data.relationship.isNotBlank()) " (${outcome.data.relationship})" else ""
                        if (pending.isHindi) {
                            "याद रख लिया! ${outcome.data.name}$relPart को तुम्हारी People Memory में सेव कर दिया।"
                        } else {
                            "Remembered! Saved ${outcome.data.name}$relPart to your People Memory."
                        }
                    }
                    is UserIdentityStore.SaveOutcome.BlockedSensitive -> outcome.reason
                    is UserIdentityStore.SaveOutcome.Invalid -> outcome.reason
                }
            }
        }
        postSpeechEmotion = HaruState.HAPPY
        say(reply)
    }

    fun cancelPendingIdentity() {
        val pending = _uiState.value.pendingIdentityConfirmation ?: return
        _uiState.update { it.copy(pendingIdentityConfirmation = null) }
        postSpeechEmotion = HaruState.IDLE
        if (ready) {
            say(
                if (pending.isHindi) "ठीक है, मैंने इसे सेव नहीं किया।"
                else "Okay, I didn't save that change."
            )
        }
    }

    fun openPermissionSettings(kind: DeviceControlManager.PermissionKind) {
        _uiState.update { it.copy(pendingDevicePermission = null) }
        if (!ready) return
        when (kind) {
            DeviceControlManager.PermissionKind.WRITE_SETTINGS ->
                DeviceControlManager.openWriteSettingsPermission(app)
            DeviceControlManager.PermissionKind.NOTIFICATION_POLICY ->
                DeviceControlManager.openDndPolicyAccessSettings(app)
            DeviceControlManager.PermissionKind.NOTIFICATION_LISTENER ->
                openNotificationListenerSettings(app)
            DeviceControlManager.PermissionKind.BLUETOOTH_CONNECT ->
                DeviceControlManager.openSettingsTarget(app, DeviceControlManager.SettingsTarget.BLUETOOTH)
        }
    }

    fun toggleTorchFromUi() {
        if (!ready) return
        val next = !_uiState.value.deviceStatus.torchEnabled
        applyDeviceOutcome(DeviceControlManager.setTorch(app, next, speech.isHindiSelected()), speakReply = false)
    }

    fun toggleWifiFromUi() {
        if (!ready) return
        val current = _uiState.value.deviceStatus.wifiEnabled ?: false
        applyDeviceOutcome(DeviceControlManager.setWifiEnabled(app, !current, speech.isHindiSelected()), speakReply = false)
    }

    fun toggleBluetoothFromUi() {
        if (!ready) return
        val current = _uiState.value.deviceStatus.bluetoothEnabled ?: false
        applyDeviceOutcome(DeviceControlManager.setBluetoothEnabled(app, !current, speech.isHindiSelected()), speakReply = false)
    }

    fun openHotspotFromUi() {
        if (!ready) return
        applyDeviceOutcome(DeviceControlManager.handleHotspotCommand(app, speech.isHindiSelected()), speakReply = false)
    }

    fun toggleDndFromUi() {
        if (!ready) return
        val next = !_uiState.value.deviceStatus.dndEnabled
        applyDeviceOutcome(DeviceControlManager.setDoNotDisturb(app, next, speech.isHindiSelected()), speakReply = false)
    }

    fun setMediaVolumePercentFromUi(percent: Int) {
        if (!ready) return
        applyDeviceOutcome(
            DeviceControlManager.setVolumePercent(app, DeviceControlManager.VolumeStream.MEDIA, percent, speech.isHindiSelected()),
            speakReply = false
        )
    }

    fun setRingVolumePercentFromUi(percent: Int) {
        if (!ready) return
        applyDeviceOutcome(
            DeviceControlManager.setVolumePercent(app, DeviceControlManager.VolumeStream.RING, percent, speech.isHindiSelected()),
            speakReply = false
        )
    }

    fun toggleMediaMuteFromUi() {
        if (!ready) return
        val dir = if (_uiState.value.deviceStatus.isMediaMuted) {
            DeviceControlManager.VolumeDirection.UNMUTE
        } else {
            DeviceControlManager.VolumeDirection.MUTE
        }
        applyDeviceOutcome(
            DeviceControlManager.adjustVolume(app, DeviceControlManager.VolumeStream.MEDIA, dir, speech.isHindiSelected()),
            speakReply = false
        )
    }

    fun setBrightnessPercentFromUi(percent: Int) {
        if (!ready) return
        applyDeviceOutcome(
            DeviceControlManager.setBrightnessPercent(app, percent, speech.isHindiSelected()),
            speakReply = false
        )
    }

    fun openSettingsTargetFromUi(target: DeviceControlManager.SettingsTarget) {
        if (!ready) return
        DeviceControlManager.openSettingsTarget(app, target)
    }

    fun openInstalledAppsSheet(initialQuery: String = "") {
        val discovered = if (ready) {
            UniversalAppLauncher.listLaunchableAppsSorted(app, includeDisabled = false)
        } else {
            emptyList()
        }
        _uiState.update {
            it.copy(
                installedApps = discovered,
                installedAppsQuery = initialQuery,
                showInstalledApps = true
            )
        }
    }

    fun closeInstalledAppsSheet() {
        _uiState.update { it.copy(showInstalledApps = false, installedAppsQuery = "") }
    }

    fun launchInstalledAppFromSheet(appInfo: UniversalAppLauncher.InstalledAppInfo) {
        if (!ready) return
        if (UniversalAppLauncher.shouldBlockDuplicateLaunch(appInfo.packageName)) return
        _uiState.update { it.copy(showInstalledApps = false, installedAppsQuery = "") }
        val isHindi = speech.isHindiSelected()
        when (val outcome = UniversalAppLauncher.launchInstalledApp(app, appInfo, isHindi)) {
            is UniversalAppLauncher.LaunchOutcome.Launched -> {
                UniversalAppLauncher.recordAppLaunch(outcome.packageName)
                postSpeechEmotion = HaruState.HAPPY
                say(if (isHindi) "${outcome.appLabel} खोल रही हूँ।" else "Opening ${outcome.appLabel}.")
            }
            is UniversalAppLauncher.LaunchOutcome.BlockedByBackgroundRestriction -> {
                postSpeechEmotion = HaruState.SAD
                say(
                    BackgroundLaunchPolicy.formatBlockedLaunchMessage(
                        appLabel = outcome.appLabel,
                        notificationPosted = outcome.notificationPosted,
                        isLockScreen = outcome.isLockScreen,
                        isHindi = isHindi
                    )
                )
            }
            is UniversalAppLauncher.LaunchOutcome.Disabled -> {
                postSpeechEmotion = HaruState.SAD
                say(
                    if (isHindi) "यह ऐप (${outcome.appLabel}) आपके फोन में बंद (disabled) है।"
                    else "${outcome.appLabel} is disabled on your phone."
                )
            }
            is UniversalAppLauncher.LaunchOutcome.NoLauncherActivity -> {
                postSpeechEmotion = HaruState.SAD
                say(
                    if (isHindi) "${outcome.appLabel} ऐप को सीधे खोलने के लिए कोई launcher स्क्रीन नहीं मिली।"
                    else "${outcome.appLabel} doesn't have a launchable screen."
                )
            }
            else -> {
                postSpeechEmotion = HaruState.SAD
                say(
                    if (isHindi) "${appInfo.displayLabel} ऐप खोलने में दिक्कत आई।"
                    else "Couldn't open ${appInfo.displayLabel}."
                )
            }
        }
    }

    fun launchBuiltInAppFromUi(spokenName: String) {
        if (!ready) return
        when (spokenName.lowercase()) {
            "camera" -> PhoneActions.openCamera(app)
            "contacts" -> PhoneActions.openContacts(app)
            else -> PhoneActions.openApp(app, spokenName)
        }
    }

    private fun applyDeviceOutcome(
        outcome: DeviceControlManager.ActionOutcome,
        speakReply: Boolean = true
    ) {
        if (ready) refreshDeviceStates(app)
        when (outcome) {
            is DeviceControlManager.ActionOutcome.Succeeded -> {
                _uiState.update { it.copy(pendingDevicePermission = null, reply = outcome.message, haruState = outcome.emotion) }
                if (speakReply) {
                    postSpeechEmotion = outcome.emotion
                    say(outcome.message)
                }
            }
            is DeviceControlManager.ActionOutcome.OpenedSettingsPanel -> {
                _uiState.update { it.copy(pendingDevicePermission = null, reply = outcome.message, haruState = HaruState.IDLE) }
                if (speakReply) {
                    postSpeechEmotion = HaruState.IDLE
                    say(outcome.message)
                }
            }
            is DeviceControlManager.ActionOutcome.NeedsPermission -> {
                _uiState.update {
                    it.copy(
                        pendingDevicePermission = outcome.permission,
                        reply = outcome.message,
                        haruState = HaruState.SAD
                    )
                }
                if (speakReply) {
                    postSpeechEmotion = HaruState.SAD
                    say(outcome.message)
                }
            }
            is DeviceControlManager.ActionOutcome.FailedOrRestricted -> {
                _uiState.update { it.copy(reply = outcome.message, haruState = HaruState.SAD) }
                if (speakReply) {
                    postSpeechEmotion = HaruState.SAD
                    say(outcome.message)
                }
            }
        }
    }

    fun notifyMicPermissionMissing() {
        if (!ready) return
        val msg = if (speech.isHindiSelected()) {
            app.getString(R.string.mic_permission_needed_hi)
        } else {
            app.getString(R.string.mic_permission_needed_en)
        }
        postSpeechEmotion = HaruState.SAD
        _uiState.update { it.copy(errorMessage = msg, canRetrySpeech = true) }
        say(msg)
    }

    fun notifyServiceRestricted(detail: String) {
        if (!ready) return
        val msg = if (speech.isHindiSelected()) {
            "बैकग्राउंड लिसनिंग शुरू करने की अनुमति Android द्वारा रोकी गई: $detail"
        } else {
            "Android prevented background listening service start: $detail"
        }
        postSpeechEmotion = HaruState.SAD
        _uiState.update { it.copy(errorMessage = msg, conversationOn = false) }
        say(msg)
    }

    private fun handle(text: String) {
        var command = text.trim()
        val currentAssistantName = _uiState.value.userIdentity.resolvedAssistantName()

        // Priority 0: "Stop MAX" / "Stop <AssistantName>" always halts background listening immediately
        if (CommandRouter.isStopVoiceCommand(command, currentAssistantName)) {
            _uiState.update { it.copy(heard = text) }
            val outcome = CommandRouter.handle(app, command)
            if (outcome is CommandRouter.CommandOutcome.StopBackgroundListening) {
                ListenService.stop(app)
                postSpeechEmotion = HaruState.IDLE
                say(outcome.reply)
                return
            }
        }

        // Priority 1: Awaiting confirmation for a drafted social comment (NEVER auto-post without explicit yes)
        if (_uiState.value.pendingComment != null) {
            val lower = command.lowercase()
            when {
                isAffirmative(lower) || lower.contains("post") || lower.contains("पोस्ट") -> {
                    _uiState.update { it.copy(heard = text) }
                    confirmPostPendingComment()
                    return
                }
                isNegative(lower) -> {
                    _uiState.update { it.copy(heard = text) }
                    cancelPendingComment()
                    return
                }
            }
        }

        // Priority 2: Awaiting yes/no confirmation for an outgoing phone dial/call.
        // Never hijack a new call/app command (e.g., "Mummy ko call karo" after "Papa ko call karo").
        val activePendingCall = _uiState.value.pendingCall
        if (activePendingCall != null) {
            val lower = command.lowercase()
            val strippedLower = CommandRouter.stripLeadingWakePhrase(lower, currentAssistantName)
            val isConfirmation = isCallConfirmationResponse(lower)
            val isNewCallOrApp = !isConfirmation && (
                CommandRouter.extractCallTarget(strippedLower) != null ||
                    CommandRouter.extractAppToOpen(strippedLower) != null
                )
            when {
                isNewCallOrApp -> {
                    _uiState.update { it.copy(pendingCall = null) }
                }
                isNegative(lower) -> {
                    _uiState.update { it.copy(heard = text) }
                    cancelPendingCall()
                    return
                }
                isConfirmation -> {
                    _uiState.update { it.copy(heard = text) }
                    confirmPendingCall(useDirectCall = wantsDirectCall(lower))
                    return
                }
            }
        }

        // Priority 2.5: Awaiting yes/no confirmation for high-impact device action (e.g., DND, legacy Wi-Fi/BT off)
        if (_uiState.value.pendingDeviceAction != null) {
            val lower = command.lowercase()
            when {
                isAffirmative(lower) -> {
                    _uiState.update { it.copy(heard = text) }
                    confirmPendingDeviceAction()
                    return
                }
                isNegative(lower) -> {
                    _uiState.update { it.copy(heard = text) }
                    cancelPendingDeviceAction()
                    return
                }
            }
        }

        // Priority 2.6: Awaiting yes/no confirmation for personal name / nickname / people memory
        if (_uiState.value.pendingIdentityConfirmation != null) {
            val lower = command.lowercase()
            when {
                isAffirmative(lower) || lower.contains("save") || lower.contains("सेव") -> {
                    _uiState.update { it.copy(heard = text) }
                    confirmPendingIdentity()
                    return
                }
                isNegative(lower) -> {
                    _uiState.update { it.copy(heard = text) }
                    cancelPendingIdentity()
                    return
                }
            }
        }

        // Priority 3: Awaiting disambiguation among duplicate/multiple matching contacts
        val pendingContacts = _uiState.value.pendingContacts
        if (pendingContacts.isNotEmpty()) {
            val lower = command.lowercase()
            val strippedLower = CommandRouter.stripLeadingWakePhrase(lower, currentAssistantName)
            val newCallTarget = CommandRouter.extractCallTarget(strippedLower)
            if (!newCallTarget.isNullOrBlank()) {
                _uiState.update { it.copy(pendingContacts = emptyList()) }
            } else if (isNegative(lower)) {
                _uiState.update { it.copy(heard = text) }
                cancelPendingContacts()
                return
            } else {
                val selectedContact = resolvePendingContactChoice(lower, pendingContacts)
                if (selectedContact != null) {
                    _uiState.update { it.copy(heard = text) }
                    selectPendingContact(selectedContact)
                    return
                }
            }
        }

        // Priority 4: Awaiting selection among multiple matching apps
        val appChoices = _uiState.value.pendingAppChoices
        if (appChoices.isNotEmpty()) {
            val lower = command.lowercase()
            if (isNegative(lower)) {
                _uiState.update { it.copy(heard = text) }
                cancelPendingAppChoices()
                return
            }
            val selected = resolvePendingAppChoice(lower, appChoices)
            if (selected != null) {
                _uiState.update { it.copy(heard = text) }
                launchAppChoice(selected)
                return
            }
        }

        // Priority 4.5: Awaiting selection from the open Installed Apps List
        if (_uiState.value.showInstalledApps && _uiState.value.installedApps.isNotEmpty()) {
            val lower = command.lowercase()
            if (isNegative(lower) || lower in setOf("close", "बंद करो")) {
                _uiState.update { it.copy(heard = text) }
                closeInstalledAppsSheet()
                return
            }
            when (val matched = UniversalAppLauncher.matchApps(command, _uiState.value.installedApps)) {
                is UniversalAppLauncher.MatchDecision.ExactOrBest -> {
                    _uiState.update { it.copy(heard = text) }
                    launchInstalledAppFromSheet(matched.app)
                    return
                }
                is UniversalAppLauncher.MatchDecision.Ambiguous -> {
                    _uiState.update {
                        it.copy(
                            heard = text,
                            showInstalledApps = false,
                            pendingAppChoices = matched.candidates.map { c ->
                                UniversalAppLauncher.AppChoice(c.displayLabel, c.packageName, c.activityName, c.userHandle)
                            }
                        )
                    }
                    postSpeechEmotion = HaruState.LISTENING
                    val names = matched.candidates.joinToString(", ") { it.displayLabel }
                    say(
                        if (speech.isHindiSelected()) "एक से ज़्यादा ऐप मिले: $names। कौन सा खोलूँ?"
                        else "Found multiple matching apps: $names. Which one should I open?"
                    )
                    return
                }
                UniversalAppLauncher.MatchDecision.NoMatch -> Unit
            }
        }

        // Priority 5: Local Wake Word Detection ("Hey MAX", "Hello MAX", "Stop MAX")
        if (gated()) {
            val wake = detectWakeUtterance(command)
            when (wake.action) {
                WakeAction.NONE -> {
                    relisten()
                    return
                }
                WakeAction.STOP_LISTENING -> {
                    _uiState.update { it.copy(heard = text) }
                    ListenService.stop(app)
                    postSpeechEmotion = HaruState.IDLE
                    say(
                        if (speech.isHindiSelected()) "ठीक है, बैकग्राउंड लिसनिंग बंद कर रही हूँ।"
                        else "Okay, stopping background listening."
                    )
                    return
                }
                WakeAction.WAKE_AND_LISTEN -> {
                    awaitingCommand = true
                    awaitingCommandSinceMs = System.currentTimeMillis()
                    _uiState.update { it.copy(heard = text) }
                    wave()
                    postSpeechEmotion = HaruState.LISTENING
                    say(if (speech.isHindiSelected()) "हाँ, बोलिए?" else "Yes, I'm listening?")
                    return
                }
                WakeAction.WAKE_WITH_COMMAND -> {
                    command = wake.commandText
                }
            }
        }

        manual = false
        awaitingCommand = false

        val canonicalCommand = CommandRouter.stripLeadingWakePhrase(command, currentAssistantName)
        val normalized = normalizeForDedup(canonicalCommand, currentAssistantName)
        val nowMs = System.currentTimeMillis()
        if (shouldSuppressDuplicate(normalized, nowMs)) {
            relisten()
            return
        }
        lastCommandNormalized = normalized
        lastCommandTimestampMs = nowMs
        lastCommandFailed = false

        _uiState.update {
            it.copy(
                heard = text,
                errorMessage = null,
                canRetrySpeech = false,
                pendingCall = null,
                pendingAppChoices = emptyList(),
                pendingContacts = emptyList(),
                pendingContactsPermission = false,
                pendingIdentityConfirmation = null,
                pendingPlayStoreFallbackQuery = null,
                pendingDisabledAppPackage = null
            )
        }

        extractQuickTimerSeconds(canonicalCommand)?.let { timerSeconds ->
            val label = if (speech.isHindiSelected()) "MAX टाइमर" else "MAX Timer"
            AutomationEngine.startCountdownReminder(app, timerSeconds, label) { doneMsg ->
                speakAutomationAnnouncement(doneMsg)
            }
            VoiceGuardianStore.recordCommand(app, text, "Countdown Timer (${timerSeconds}s)", true)
            postSpeechEmotion = HaruState.HAPPY
            say(
                if (speech.isHindiSelected()) "${timerSeconds} सेकंड का टाइमर चालू कर दिया है।"
                else "Started a countdown timer for $timerSeconds seconds."
            )
            return
        }

        when (val outcome = CommandRouter.handle(app, command)) {
            is CommandRouter.CommandOutcome.StopBackgroundListening -> {
                VoiceGuardianStore.recordCommand(app, text, "Stop Background Listening", true)
                ListenService.stop(app)
                postSpeechEmotion = HaruState.IDLE
                say(outcome.reply)
            }
            is CommandRouter.CommandOutcome.Handled -> {
                VoiceGuardianStore.recordCommand(app, text, "Local Command", outcome.emotion != HaruState.SAD)
                if (ready) refreshDeviceStates(app)
                val storeQuery = outcome.playStoreFallbackQuery?.takeIf {
                    ready && UniversalAppLauncher.buildPlayStoreFallbackIntent(app, it) != null
                }
                val disabledPkg = outcome.disabledPackageName?.takeIf {
                    ready && UniversalAppLauncher.buildAppDetailsSettingsIntent(app, it) != null
                }
                _uiState.update {
                    it.copy(
                        pendingContactsPermission = outcome.requestsContactsPermission || it.pendingContactsPermission,
                        pendingPlayStoreFallbackQuery = storeQuery,
                        pendingDisabledAppPackage = disabledPkg
                    )
                }
                postSpeechEmotion = outcome.emotion
                say(outcome.reply)
            }
            is CommandRouter.CommandOutcome.NeedsDeviceConfirmation -> {
                _uiState.update {
                    it.copy(
                        pendingDeviceAction = PendingDeviceAction(
                            actionType = outcome.actionType,
                            title = outcome.title,
                            prompt = outcome.prompt
                        )
                    )
                }
                postSpeechEmotion = HaruState.LISTENING
                say(outcome.prompt)
            }
            is CommandRouter.CommandOutcome.NeedsDevicePermission -> {
                _uiState.update {
                    it.copy(pendingDevicePermission = outcome.permission)
                }
                postSpeechEmotion = HaruState.SAD
                say(outcome.prompt)
            }
            is CommandRouter.CommandOutcome.OpenDeviceControlScreen -> {
                openDeviceControlScreen()
                postSpeechEmotion = HaruState.HAPPY
                say(outcome.reply)
            }
            is CommandRouter.CommandOutcome.ShowInstalledApps -> {
                _uiState.update {
                    it.copy(
                        installedApps = outcome.apps,
                        installedAppsQuery = outcome.initialQuery,
                        showInstalledApps = true
                    )
                }
                postSpeechEmotion = HaruState.HAPPY
                say(outcome.reply)
            }
            is CommandRouter.CommandOutcome.BackgroundLaunchBlocked -> {
                VoiceGuardianStore.recordCommand(
                    ctx = app,
                    heardText = text,
                    outcomeLabel = "Background Prompt (${outcome.appLabel})",
                    succeeded = outcome.notificationPosted,
                    errorDetail = outcome.reasonDetail
                )
                postSpeechEmotion = HaruState.SAD
                say(outcome.reply)
            }
            is CommandRouter.CommandOutcome.NeedsCallConfirmation -> {
                val canDirectCall = PhoneActions.hasCallPhonePermission(app)
                if (_uiState.value.conversationOn && _uiState.value.wakeWordOn) {
                    awaitingCommand = true
                    awaitingCommandSinceMs = System.currentTimeMillis()
                }
                _uiState.update {
                    it.copy(
                        pendingCall = PendingCall(
                            displayName = outcome.displayName,
                            number = outcome.number,
                            canDirectCall = canDirectCall,
                            phoneTypeLabel = outcome.phoneTypeLabel
                        ),
                        pendingContacts = emptyList(),
                        needsNotificationAccess = false,
                        pendingContactsPermission = false
                    )
                }
                postSpeechEmotion = HaruState.LISTENING
                say(outcome.prompt)
            }
            is CommandRouter.CommandOutcome.NeedsContactDisambiguation -> {
                if (_uiState.value.conversationOn && _uiState.value.wakeWordOn) {
                    awaitingCommand = true
                    awaitingCommandSinceMs = System.currentTimeMillis()
                }
                _uiState.update {
                    it.copy(
                        pendingContacts = outcome.candidates,
                        pendingCall = null,
                        needsNotificationAccess = false
                    )
                }
                postSpeechEmotion = HaruState.LISTENING
                say(outcome.prompt)
            }
            is CommandRouter.CommandOutcome.NeedsSocialCommentDraft -> {
                draftCommentWithGemini(outcome.platform, outcome.topicHint, outcome.isHindi)
            }
            is CommandRouter.CommandOutcome.NeedsAppDisambiguation -> {
                if (_uiState.value.conversationOn && _uiState.value.wakeWordOn) {
                    awaitingCommand = true
                    awaitingCommandSinceMs = System.currentTimeMillis()
                }
                _uiState.update {
                    it.copy(
                        pendingAppChoices = outcome.choices,
                        needsNotificationAccess = false
                    )
                }
                postSpeechEmotion = HaruState.LISTENING
                say(outcome.prompt)
            }
            is CommandRouter.CommandOutcome.NeedsNotificationAccess -> {
                _uiState.update { it.copy(needsNotificationAccess = true) }
                postSpeechEmotion = HaruState.SAD
                say(outcome.prompt)
            }
            is CommandRouter.CommandOutcome.NeedsIdentityConfirmation -> {
                if (_uiState.value.conversationOn && _uiState.value.wakeWordOn) {
                    awaitingCommand = true
                    awaitingCommandSinceMs = System.currentTimeMillis()
                }
                _uiState.update { it.copy(pendingIdentityConfirmation = outcome.pending) }
                postSpeechEmotion = HaruState.LISTENING
                say(outcome.pending.prompt)
            }
            is CommandRouter.CommandOutcome.Greeting -> {
                wave()
                if (!GeminiBrain.isNetworkAvailable(app)) {
                    val isHindi = outcome.cleanText.any { it in '\u0900'..'\u097F' } || speech.isHindiSelected()
                    postSpeechEmotion = HaruState.HAPPY
                    say(buildPersonalizedGreeting(_uiState.value.personalityMode, _uiState.value.userIdentity, isHindi))
                } else {
                    askGemini(outcome.cleanText, initialState = HaruState.GREETING, normalizedKey = normalized)
                }
            }
            CommandRouter.CommandOutcome.NotACommand -> {
                askGemini(canonicalCommand.ifBlank { command }, initialState = HaruState.THINKING, normalizedKey = normalized)
            }
        }
    }

    private fun draftCommentWithGemini(platform: String, topicHint: String, isHindi: Boolean) {
        aiJob?.cancel()
        _uiState.update {
            it.copy(
                haruState = HaruState.THINKING,
                isLoadingAi = true,
                errorMessage = null,
                pendingComment = null
            )
        }
        aiJob = scope.launch {
            when (val result = brain.draftSocialComment(platform, topicHint, isHindi)) {
                is GeminiBrain.Result.Success -> {
                    val draft = result.reply
                    _uiState.update {
                        it.copy(
                            isLoadingAi = false,
                            pendingComment = PendingSocialComment(
                                platform = platform,
                                draftText = draft,
                                topicHint = topicHint,
                                isHindi = isHindi
                            ),
                            haruState = HaruState.LISTENING
                        )
                    }
                    postSpeechEmotion = HaruState.LISTENING
                    say(
                        if (isHindi) "मैंने $platform के लिए यह कमेंट तैयार किया है: \"$draft\"। पोस्ट करने से पहले कन्फर्म कीजिए।"
                        else "Here is the $platform comment I prepared: \"$draft\". Please review and confirm before posting."
                    )
                }
                is GeminiBrain.Result.Error -> {
                    _uiState.update {
                        it.copy(
                            isLoadingAi = false,
                            haruState = HaruState.ERROR,
                            errorMessage = result.message,
                            canRetrySpeech = true
                        )
                    }
                    postSpeechEmotion = HaruState.ERROR
                    say(result.message)
                }
            }
        }
    }

    private fun askGemini(
        prompt: String,
        initialState: HaruState,
        normalizedKey: String = normalizeForDedup(prompt)
    ) {
        if (inFlightAiNormalized == normalizedKey && aiJob?.isActive == true) {
            return
        }
        aiJob?.cancel()
        inFlightAiNormalized = normalizedKey
        _uiState.update {
            it.copy(
                haruState = initialState,
                isLoadingAi = true,
                reply = "",
                errorMessage = null
            )
        }
        aiJob = scope.launch {
            try {
                val activePersonality = _uiState.value.personalityMode
                when (
                    val result = brain.ask(prompt, personalityMode = activePersonality) { partial ->
                        _uiState.update { it.copy(reply = partial) }
                    }
                ) {
                    is GeminiBrain.Result.Success -> {
                        lastCommandFailed = false
                        lastCommandTimestampMs = System.currentTimeMillis()
                        if (ready) {
                            val isHindi = speech.isHindiSelected()
                            MaxMindStore.recordChatTurn(app, prompt, result.reply, result.emotion, isHindi)
                            VoiceGuardianStore.recordCommand(app, prompt, "Gemini AI Response", true)
                        }
                        _uiState.update {
                            it.copy(
                                isLoadingAi = false
                            )
                        }
                        postSpeechEmotion = result.emotion
                        say(result.reply)
                    }
                    is GeminiBrain.Result.Error -> {
                        lastCommandFailed = true
                        if (ready) {
                            VoiceGuardianStore.recordCommand(app, prompt, "Gemini Error", false, result.message)
                        }
                        _uiState.update {
                            it.copy(
                                isLoadingAi = false,
                                haruState = HaruState.ERROR,
                                errorMessage = result.message,
                                canRetrySpeech = true
                            )
                        }
                        postSpeechEmotion = HaruState.ERROR
                        say(result.message)
                    }
                }
            } finally {
                if (inFlightAiNormalized == normalizedKey) {
                    inFlightAiNormalized = null
                }
            }
        }
    }

    internal fun detectWakeUtterance(raw: String): WakeMatch {
        val activeAssistantName = _uiState.value.userIdentity.resolvedAssistantName()
        if (CommandRouter.isStopVoiceCommand(raw, activeAssistantName)) {
            return WakeMatch(WakeAction.STOP_LISTENING)
        }
        val trimmed = raw.trim()
        val lowerTrimmed = trimmed.lowercase()
        val customMatch = _uiState.value.personalization.wakePhrases.firstOrNull { phrase ->
            val p = phrase.trim().lowercase()
            p.isNotEmpty() && lowerTrimmed.startsWith(p)
        }
        if (customMatch != null) {
            val remainder = trimmed.drop(customMatch.length).trim(' ', ',', '.', '!', '?', '।')
            return if (remainder.isBlank()) {
                WakeMatch(WakeAction.WAKE_AND_LISTEN)
            } else {
                WakeMatch(WakeAction.WAKE_WITH_COMMAND, remainder)
            }
        }
        val hasCustomAssistant = !activeAssistantName.equals(UserIdentityStore.DEFAULT_ASSISTANT_NAME, ignoreCase = true)
        val customAssistantMatched = if (hasCustomAssistant) {
            val escaped = Regex.escape(activeAssistantName)
            val customGreetRegex = Regex(
                "(?:^|\\s)(?:hey|hello|hi|ok|okay|हे|हाय|हेलो|हैलो|ओके|सुनो|अरे)\\s+$escaped(?:\\s|[,.?!।]|$)",
                RegexOption.IGNORE_CASE
            )
            val customStandaloneRegex = Regex("(?:^|\\s)$escaped(?:\\s|[,.?!।]|$)", RegexOption.IGNORE_CASE)
            customGreetRegex.containsMatchIn(trimmed) || customStandaloneRegex.containsMatchIn(trimmed)
        } else {
            false
        }
        val matched = customAssistantMatched ||
            WAKE_GREET_WORD_REGEX.containsMatchIn(trimmed) ||
            STANDALONE_MAX_PREFIX_REGEX.containsMatchIn(trimmed) ||
            STANDALONE_MAX_ANYWHERE_REGEX.containsMatchIn(trimmed)
        if (!matched) {
            return WakeMatch(WakeAction.NONE)
        }
        val stripped = CommandRouter.stripLeadingWakePhrase(trimmed, activeAssistantName)
        val bareAfterWake = stripped.lowercase().trim(' ', ',', '.', '!', '?', '।')
        val isGreetingOnly = bareAfterWake.isBlank() ||
            bareAfterWake in setOf("hey", "hello", "hi", "ok", "okay", "हे", "हाय", "हेलो", "हैलो", "ओके", "सुनो", "अरे")
        return if (isGreetingOnly) {
            WakeMatch(WakeAction.WAKE_AND_LISTEN)
        } else {
            WakeMatch(WakeAction.WAKE_WITH_COMMAND, stripped)
        }
    }

    internal fun resolvePendingContactChoice(
        spokenLower: String,
        candidates: List<PhoneActions.ContactCandidate>
    ): PhoneActions.ContactCandidate? {
        val ordinalMap = listOf(
            0 to listOf("1", "one", "first", "पहला", "पहले", "एक", "pehla", "ek"),
            1 to listOf("2", "two", "second", "दूसरा", "दूसरे", "दो", "dusra", "do"),
            2 to listOf("3", "three", "third", "तीसरा", "तीसरे", "तीन", "teesra", "teen"),
            3 to listOf("4", "four", "fourth", "चौथा", "चौथे", "चार", "chautha", "char"),
            4 to listOf("5", "five", "fifth", "पांचवा", "पाँचवा", "पांच", "paanch")
        )
        for ((idx, words) in ordinalMap) {
            if (idx < candidates.size && words.any { spokenLower == it || spokenLower.contains(" $it") || spokenLower.startsWith("$it ") }) {
                return candidates[idx]
            }
        }
        val spokenDigits = PhoneActions.normalizeNumberForDedup(spokenLower)
        if (spokenDigits.length >= 4) {
            candidates.firstOrNull {
                PhoneActions.normalizeNumberForDedup(it.number).endsWith(spokenDigits)
            }?.let { return it }
        }
        val labelAliases = mapOf(
            "office" to "work",
            "ऑफिस" to "work",
            "काम" to "work",
            "वर्क" to "work",
            "घर" to "home",
            "होम" to "home",
            "मोबाइल" to "mobile",
            "मेन" to "main"
        )
        val normalizedLabelQuery = labelAliases.entries.fold(spokenLower) { acc, (k, v) ->
            acc.replace(k, v)
        }
        val labelMatches = candidates.filter { candidate ->
            val lbl = candidate.phoneTypeLabel.lowercase()
            lbl.isNotBlank() && (normalizedLabelQuery == lbl || normalizedLabelQuery.contains(lbl))
        }
        if (labelMatches.size == 1) {
            return labelMatches.first()
        }
        val nameMatches = candidates.filter { candidate ->
            val candidateLower = candidate.displayName.lowercase()
            candidateLower == spokenLower || spokenLower.contains(candidateLower)
        }
        return if (nameMatches.size == 1) nameMatches.first() else null
    }

    private fun say(text: String) {
        if (ready) {
            relistenJob?.cancel()
            speech.stop()
        }
        _uiState.update { it.copy(reply = text) }
        val spokenForTts = UserIdentityStore.applyTtsPronunciation(text, _uiState.value.userIdentity)
        voice.speak(spokenForTts)
    }

    private const val DUPLICATE_WINDOW_MS = 5000L
    private const val SILENCE_RELISTEN_DELAY_MS = 650L
    private const val RECOVERY_RELISTEN_DELAY_MS = 15_000L
    private const val AWAITING_COMMAND_TIMEOUT_MS = 15_000L
    internal const val MAX_REAL_ERROR_RETRIES = 6

    internal fun normalizeForDedup(
        text: String,
        assistantName: String = _uiState.value.userIdentity.resolvedAssistantName()
    ): String =
        CommandRouter.stripLeadingWakePhrase(text, assistantName)
            .lowercase()
            .replace(Regex("\\s+"), " ")
            .trim(' ', '.', ',', '?', '!', '।')

    internal fun shouldSuppressDuplicate(normalized: String, nowMs: Long): Boolean {
        if (normalized.isEmpty()) return false
        if (inFlightAiNormalized == normalized && aiJob?.isActive == true) return true
        return !lastCommandFailed &&
            normalized == lastCommandNormalized &&
            (nowMs - lastCommandTimestampMs) < DUPLICATE_WINDOW_MS
    }

    internal fun recordCommandForTesting(
        normalized: String,
        timestampMs: Long,
        failed: Boolean = false
    ) {
        lastCommandNormalized = normalized
        lastCommandTimestampMs = timestampMs
        lastCommandFailed = failed
        inFlightAiNormalized = null
    }

    internal fun resetDedupForTesting() {
        lastCommandNormalized = ""
        lastCommandTimestampMs = 0L
        lastCommandFailed = false
        inFlightAiNormalized = null
    }

    fun openAvatarPackSheet() {
        _uiState.update { it.copy(showAvatarPackSheet = true) }
    }

    fun closeAvatarPackSheet() {
        _uiState.update { it.copy(showAvatarPackSheet = false) }
    }

    fun setPreviewNewCharacter(enabled: Boolean) {
        _uiState.update { it.copy(previewNewCharacter = enabled) }
    }

    fun updatePersonalization(config: AssistantPersonalization) {
        val persisted = prefStore?.savePersonalization(config) ?: config.sanitized()
        _uiState.update { it.copy(personalization = persisted) }
    }

    fun updateUserIdentity(profile: UserIdentityStore.UserIdentityProfile): UserIdentityStore.SaveOutcome<UserIdentityStore.UserIdentityProfile> {
        val ctx = if (ready) app else return UserIdentityStore.SaveOutcome.Invalid("Controller not initialized")
        val outcome = UserIdentityStore.saveProfile(ctx, profile)
        if (outcome is UserIdentityStore.SaveOutcome.Saved) {
            brain.clearModelCache()
            _uiState.update { it.copy(userIdentity = outcome.data) }
        }
        return outcome
    }

    fun resetUserIdentityProfile(): UserIdentityStore.UserIdentityProfile {
        val defaults = if (ready) {
            brain.clearModelCache()
            UserIdentityStore.resetProfile(app)
        } else {
            UserIdentityStore.UserIdentityProfile()
        }
        _uiState.update {
            it.copy(
                userIdentity = defaults,
                pendingIdentityConfirmation = null
            )
        }
        return defaults
    }

    fun refreshUserIdentityState(ctx: Context = if (ready) app else throw IllegalStateException()) {
        if (ready) brain.clearModelCache()
        _uiState.update { it.copy(userIdentity = UserIdentityStore.loadProfile(ctx)) }
    }

    fun clearAllUserMemory(ctx: Context = if (ready) app else throw IllegalStateException()) {
        UserIdentityStore.clearAllMemory(ctx)
        if (ready) {
            brain.clearHistory()
            brain.clearModelCache()
        }
        _uiState.update {
            it.copy(
                userIdentity = UserIdentityStore.UserIdentityProfile(),
                pendingIdentityConfirmation = null
            )
        }
    }

    fun reloadPersistedPreferences(ctx: Context) {
        val store = MaxPreferenceStore(ctx)
        prefStore = store
        if (ready) brain.clearModelCache()
        _uiState.update {
            it.copy(
                personalityMode = store.loadPersonalityMode(),
                rgbSettings = store.loadRgbSettings(),
                personalization = store.loadPersonalization(),
                userIdentity = UserIdentityStore.loadProfile(ctx)
            )
        }
    }

    fun emergencyStopListening() {
        relistenJob?.cancel()
        aiJob?.cancel()
        inFlightAiNormalized = null
        if (ready) {
            voice.stop()
            speech.stop()
            ListenService.stop(app)
        }
        _uiState.update {
            it.copy(
                conversationOn = false,
                isLoadingAi = false,
                haruState = HaruState.IDLE,
                canRetrySpeech = false
            )
        }
    }

    fun speakAutomationAnnouncement(message: String) {
        if (!ready) return
        postSpeechEmotion = HaruState.HAPPY
        say(message)
    }

    fun onIncomingCallSession(ctx: Context, session: CallSessionManager.IncomingCallState) {
        init(ctx)
        relistenJob?.cancel()
        if (_uiState.value.conversationOn) {
            resumeListeningAfterCall = true
        }
        if (speech.isCurrentlyListening()) {
            speech.stop()
        }
        _uiState.update { it.copy(activeIncomingCall = session) }
        VoiceGuardianStore.recordCommand(
            ctx = app,
            heardText = session.announcementText,
            outcomeLabel = "Incoming Call (${session.callSessionId})",
            succeeded = true
        )
        postSpeechEmotion = HaruState.HAPPY
        say(session.announcementText)
    }

    fun syncIncomingCallStateOnly(session: CallSessionManager.IncomingCallState) {
        _uiState.update { it.copy(activeIncomingCall = session) }
    }

    fun onCallAnsweredOrOffhook() {
        if (_uiState.value.activeIncomingCall != null && speaking && ready) {
            speaking = false
            voice.stop()
            _uiState.update { it.copy(haruState = HaruState.IDLE) }
        }
    }

    fun onCallEnded() {
        val shouldResume = resumeListeningAfterCall ||
            (_uiState.value.conversationOn && ListenService.isServiceRunning())
        resumeListeningAfterCall = false
        _uiState.update { it.copy(activeIncomingCall = null) }
        if (ready && shouldResume && _uiState.value.conversationOn && ListenService.isServiceRunning()) {
            relisten(600L)
        }
    }

    private fun extractQuickTimerSeconds(raw: String): Int? {
        val lower = raw.lowercase()
        val hasTimerWord = lower.contains("timer") || lower.contains("टाइमर") || lower.contains("countdown")
        if (!hasTimerWord) return null
        val match = Regex("(\\d+)\\s*(?:sec|secs|second|seconds|सेकंड|min|mins|minute|minutes|मिनट)?").find(lower)
            ?: return null
        val num = match.groupValues[1].toIntOrNull() ?: return null
        val isMinutes = lower.contains("min") || lower.contains("मिनट")
        return (if (isMinutes) num * 60 else num).coerceIn(3, 3600)
    }

    fun openPersonalityRgbSheet() {
        _uiState.update { it.copy(showPersonalityRgbSheet = true) }
    }

    fun closePersonalityRgbSheet() {
        _uiState.update { it.copy(showPersonalityRgbSheet = false) }
    }

    fun setPersonalityMode(mode: PersonalityMode) {
        prefStore?.savePersonalityMode(mode)
        _uiState.update { it.copy(personalityMode = mode) }
    }

    fun previewPersonalityVoice(mode: PersonalityMode) {
        val isHindi = !ready || speech.isHindiSelected()
        val sample = if (isHindi) mode.previewSampleHi else mode.previewSampleEn
        postSpeechEmotion = HaruState.HAPPY
        if (ready) {
            say(sample)
        } else {
            _uiState.update { it.copy(reply = sample) }
        }
    }

    fun setRgbEnabled(enabled: Boolean) {
        updateRgbSettings { it.copy(enabled = enabled) }
    }

    fun setRgbTheme(theme: RgbEdgeTheme) {
        updateRgbSettings { it.copy(theme = theme) }
    }

    fun setRgbSpeed(speed: Float) {
        updateRgbSettings { it.copy(speed = speed) }
    }

    fun setRgbBrightness(brightness: Float) {
        updateRgbSettings { it.copy(brightness = brightness) }
    }

    fun setRgbThicknessDp(thicknessDp: Float) {
        updateRgbSettings { it.copy(thicknessDp = thicknessDp) }
    }

    private fun updateRgbSettings(transform: (RgbEdgeSettings) -> RgbEdgeSettings) {
        val nextRaw = transform(_uiState.value.rgbSettings)
        val persisted = prefStore?.saveRgbSettings(nextRaw) ?: nextRaw.sanitized()
        _uiState.update { it.copy(rgbSettings = persisted) }
    }

    internal fun setStateForTesting(transform: (UiState) -> UiState) {
        _uiState.update(transform)
    }

    internal fun handleVoiceCommandForTesting(text: String) {
        if (ready) handle(text)
    }

    internal fun isCallConfirmationResponse(lower: String): Boolean {
        if (isAffirmative(lower) || wantsDirectCall(lower)) return true
        val normalized = lower.trim().trimEnd('.', '?', '!', '।')
        return normalized in setOf(
            "call", "dial", "call karo", "dial karo", "call lagao",
            "कॉल", "कॉल करो", "डायल करो", "कॉल लगाओ", "लगाओ", "करो"
        )
    }

    internal fun wantsDirectCall(lower: String): Boolean = listOf(
        "direct call", "call directly", "call now",
        "सीधे कॉल", "सीधा कॉल", "डायरेक्ट कॉल", "अभी कॉल करो"
    ).any { lower.contains(it) }

    internal fun isAffirmative(lower: String): Boolean = listOf(
        "yes", "yeah", "yep", "confirm", "do it", "ok", "okay",
        "हाँ", "हां", "haan", "ha", "जी", "हाँ जी", "हां जी", "ठीक है"
    ).any { lower == it || lower.contains(" $it") || lower.startsWith("$it ") }

    internal fun isNegative(lower: String): Boolean = listOf(
        "no", "nope", "cancel", "stop", "don't",
        "नहीं", "ना", "nahi", "na", "mat", "रद्द", "बंद"
    ).any { lower == it || lower.contains(" $it") || lower.startsWith("$it ") }

    internal fun resolvePendingAppChoice(
        spokenLower: String,
        choices: List<UniversalAppLauncher.AppChoice>
    ): UniversalAppLauncher.AppChoice? {
        val ordinalMap = listOf(
            0 to listOf("1", "one", "first", "पहला", "पहले", "एक", "pehla", "ek"),
            1 to listOf("2", "two", "second", "दूसरा", "दूसरे", "दो", "dusra", "do"),
            2 to listOf("3", "three", "third", "तीसरा", "तीसरे", "तीन", "teesra", "teen"),
            3 to listOf("4", "four", "fourth", "चौथा", "चौथे", "चार", "chautha", "char")
        )
        for ((idx, words) in ordinalMap) {
            if (idx < choices.size && words.any { spokenLower == it || spokenLower.contains(" $it") || spokenLower.startsWith("$it ") }) {
                return choices[idx]
            }
        }
        val syntheticInfos = choices.map {
            UniversalAppLauncher.InstalledAppInfo(
                packageName = it.packageName,
                activityName = it.activityName,
                displayLabel = it.label
            )
        }
        return when (val matched = UniversalAppLauncher.matchApps(spokenLower, syntheticInfos)) {
            is UniversalAppLauncher.MatchDecision.ExactOrBest ->
                choices.firstOrNull { it.packageName == matched.app.packageName }
            else -> null
        }
    }
}

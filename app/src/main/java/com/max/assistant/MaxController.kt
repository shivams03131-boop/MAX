package com.max.assistant

import android.content.Context
import android.content.Intent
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
 * Coordinates speech recognition, wake-word gating, Android command routing,
 * Gemini AI responses, female Hindi/English TTS, and Haru's animation state machine.
 */
object MaxController {

    data class PendingCall(
        val displayName: String,
        val number: String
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
        val pendingCall: PendingCall? = null,
        val pendingAppChoices: List<UniversalAppLauncher.AppChoice> = emptyList(),
        val needsNotificationAccess: Boolean = false,
        val needsAppCheckSetup: Boolean = false,
        val voiceSettings: MaxVoice.VoiceSettings = MaxVoice.VoiceSettings(),
        val voiceReport: MaxVoice.VoiceAvailabilityReport = MaxVoice.VoiceAvailabilityReport()
    )

    private val _uiState = MutableStateFlow(UiState())
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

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
    private var postSpeechEmotion: HaruState = HaruState.IDLE
    private var emotionResetJob: Job? = null
    private var waveJob: Job? = null
    private var aiJob: Job? = null

    // Duplicate command suppression & bounded retry backoff
    private var lastCommandNormalized: String = ""
    private var lastCommandTimestampMs: Long = 0L
    private var lastCommandFailed: Boolean = false
    private var inFlightAiNormalized: String? = null
    private var consecutiveSpeechErrors: Int = 0

    private val wakeWords = listOf("max", "मैक्स", "मेक्स", "मैक्क्स", "macs", "mex")
    private val fillers = listOf("hey", "hi", "ok", "okay", "हे", "हाय", "ओके", "ए")

    fun init(ctx: Context) {
        if (ready) return
        ready = true
        app = ctx.applicationContext
        brain = GeminiBrain(context = app)

        voice = MaxVoice(
            app,
            onStart = {
                speaking = true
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
            }
        )
        _uiState.update { it.copy(voiceSettings = voice.getSettings()) }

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
                        canRetrySpeech = false,
                        needsAppCheckSetup = false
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
                if (!speaking) {
                    _uiState.update {
                        it.copy(
                            haruState = if (_uiState.value.conversationOn) HaruState.IDLE else HaruState.ERROR,
                            errorMessage = if (_uiState.value.conversationOn) null else info.message,
                            canRetrySpeech = info.isRetryable
                        )
                    }
                }
                if (info.isPermissionError) {
                    setConversation(false)
                } else if (_uiState.value.conversationOn && info.isRetryable) {
                    consecutiveSpeechErrors++
                    if (consecutiveSpeechErrors <= MAX_AUTO_RETRIES) {
                        val backoff = (700L * consecutiveSpeechErrors).coerceAtMost(3500L)
                        relisten(backoff)
                    } else {
                        _uiState.update {
                            it.copy(
                                errorMessage = info.message,
                                canRetrySpeech = true
                            )
                        }
                    }
                }
            }
        )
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

    /** True while MAX waits silently for its wake word in Always-Listen mode. */
    private fun gated(): Boolean {
        val state = _uiState.value
        return state.conversationOn && state.wakeWordOn && !manual && !awaitingCommand
    }

    private fun relisten(delayMs: Long = 300) {
        if (!_uiState.value.conversationOn) return
        scope.launch {
            delay(delayMs)
            if (_uiState.value.conversationOn && !speaking) {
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
        say("हाय! मैं मैक्स हूँ। बताइए, मैं आपकी क्या मदद करूँ?")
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
                needsAppCheckSetup = false,
                haruState = HaruState.LISTENING
            )
        }
        speech.start()
    }

    fun retryListening() {
        listenOnce()
    }

    fun setConversation(on: Boolean) {
        if (!ready) return
        _uiState.update {
            it.copy(
                conversationOn = on,
                errorMessage = null,
                canRetrySpeech = false
            )
        }
        awaitingCommand = false
        manual = false
        consecutiveSpeechErrors = 0
        if (on) {
            speech.start()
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

    fun confirmPendingCall() {
        val pending = _uiState.value.pendingCall ?: return
        _uiState.update { it.copy(pendingCall = null) }
        val isHindi = speech.isHindiSelected()
        val launched = PhoneActions.executeConfirmedCall(app, pending.number)
        if (launched) {
            postSpeechEmotion = HaruState.HAPPY
            say(
                if (isHindi) "${pending.displayName} को कॉल लगा रही हूँ।"
                else "Calling ${pending.displayName}."
            )
        } else {
            postSpeechEmotion = HaruState.SAD
            say(
                if (isHindi) "कॉल शुरू नहीं हो सकी। कृपया कॉल अनुमति जांचें।"
                else "I couldn't start the call. Please check phone permission."
            )
        }
    }

    fun cancelPendingCall() {
        if (_uiState.value.pendingCall == null) return
        _uiState.update { it.copy(pendingCall = null) }
        postSpeechEmotion = HaruState.IDLE
        say(
            if (speech.isHindiSelected()) "ठीक है, कॉल रद्द कर दी।"
            else "Okay, call cancelled."
        )
    }

    fun launchAppChoice(choice: UniversalAppLauncher.AppChoice) {
        _uiState.update { it.copy(pendingAppChoices = emptyList()) }
        val isHindi = speech.isHindiSelected()
        when (val outcome = UniversalAppLauncher.launchChoice(app, choice)) {
            is UniversalAppLauncher.LaunchOutcome.Launched -> {
                postSpeechEmotion = HaruState.HAPPY
                say(if (isHindi) "${outcome.appLabel} खोल रही हूँ।" else "Opening ${outcome.appLabel}.")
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
        _uiState.update { it.copy(pendingAppChoices = emptyList()) }
        postSpeechEmotion = HaruState.IDLE
        say(
            if (speech.isHindiSelected()) "ठीक है, रद्द कर दिया।"
            else "Okay, cancelled."
        )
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

    private fun handle(text: String) {
        var command = text.trim()

        // If awaiting yes/no confirmation for an outgoing phone call
        if (_uiState.value.pendingCall != null) {
            val lower = command.lowercase()
            when {
                isAffirmative(lower) -> {
                    _uiState.update { it.copy(heard = text) }
                    confirmPendingCall()
                    return
                }
                isNegative(lower) -> {
                    _uiState.update { it.copy(heard = text) }
                    cancelPendingCall()
                    return
                }
            }
        }

        // If awaiting selection among multiple matching apps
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

        if (gated()) {
            val lower = command.lowercase()
            val hit = wakeWords.firstOrNull { lower.contains(it) }
            if (hit == null) {
                relisten()
                return
            }
            command = stripWakeWord(lower, hit)
            if (command.isBlank()) {
                awaitingCommand = true
                _uiState.update { it.copy(heard = text) }
                wave()
                postSpeechEmotion = HaruState.LISTENING
                say("हाँ, बोलिए?")
                return
            }
        }

        manual = false
        awaitingCommand = false

        // Duplicate command prevention: strip leading/trailing wake phrase first so
        // "Hey MAX, ..." and "..." match identically, and skip while identical AI job is active.
        val canonicalCommand = CommandRouter.stripLeadingWakePhrase(command)
        val normalized = normalizeForDedup(canonicalCommand)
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
                pendingAppChoices = emptyList()
            )
        }

        when (val outcome = CommandRouter.handle(app, command)) {
            is CommandRouter.CommandOutcome.Handled -> {
                postSpeechEmotion = outcome.emotion
                say(outcome.reply)
            }
            is CommandRouter.CommandOutcome.NeedsCallConfirmation -> {
                _uiState.update {
                    it.copy(
                        pendingCall = PendingCall(outcome.displayName, outcome.number),
                        needsNotificationAccess = false
                    )
                }
                postSpeechEmotion = HaruState.LISTENING
                say(outcome.prompt)
            }
            is CommandRouter.CommandOutcome.NeedsAppDisambiguation -> {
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
            is CommandRouter.CommandOutcome.Greeting -> {
                wave()
                askGemini(outcome.cleanText, initialState = HaruState.GREETING, normalizedKey = normalized)
            }
            CommandRouter.CommandOutcome.NotACommand -> {
                askGemini(canonicalCommand.ifBlank { command }, initialState = HaruState.THINKING, normalizedKey = normalized)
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
                errorMessage = null,
                needsAppCheckSetup = false
            )
        }
        aiJob = scope.launch {
            try {
                when (
                    val result = brain.ask(prompt) { partial ->
                        _uiState.update { it.copy(reply = partial) }
                    }
                ) {
                    is GeminiBrain.Result.Success -> {
                        lastCommandFailed = false
                        lastCommandTimestampMs = System.currentTimeMillis()
                        _uiState.update {
                            it.copy(
                                isLoadingAi = false,
                                needsAppCheckSetup = false
                            )
                        }
                        postSpeechEmotion = result.emotion
                        say(result.reply)
                    }
                    is GeminiBrain.Result.Error -> {
                        lastCommandFailed = true
                        _uiState.update {
                            it.copy(
                                isLoadingAi = false,
                                haruState = HaruState.ERROR,
                                errorMessage = result.message,
                                canRetrySpeech = true,
                                needsAppCheckSetup = result.kind == GeminiBrain.ErrorKind.APP_CHECK ||
                                    result.kind == GeminiBrain.ErrorKind.TIMEOUT ||
                                    result.kind == GeminiBrain.ErrorKind.SERVICE_DISABLED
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

    private fun stripWakeWord(lower: String, hit: String): String {
        var s = lower.replace(hit, " ")
        fillers.forEach { f ->
            s = s.replace(Regex("(^|\\s)${Regex.escape(f)}(\\s|$)"), " ")
        }
        return s.trim(' ', ',', '.', '!', '?', '।')
    }

    private fun say(text: String) {
        _uiState.update { it.copy(reply = text) }
        voice.speak(text)
    }

    private const val DUPLICATE_WINDOW_MS = 5000L
    private const val MAX_AUTO_RETRIES = 4

    internal fun normalizeForDedup(text: String): String =
        CommandRouter.stripLeadingWakePhrase(text)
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

    internal fun isAffirmative(lower: String): Boolean = listOf(
        "yes", "yeah", "yep", "confirm", "do it", "call",
        "हाँ", "हां", "haan", "ha", "जी", "करो", "लगाओ", "karo", "lagao"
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

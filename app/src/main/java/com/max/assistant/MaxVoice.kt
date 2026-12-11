package com.max.assistant

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import java.util.Locale

/**
 * Natural female Hindi + English Text-to-Speech engine with real-time utterance range
 * lip-sync forwarding to Haru via MaxAvatarBridge, plus honest voice availability reporting.
 */
class MaxVoice(
    ctx: Context,
    private val onStart: () -> Unit,
    private val onDone: () -> Unit,
    private val onReportUpdated: (VoiceAvailabilityReport) -> Unit = {},
    private val onSpeechAmplitude: (Float) -> Unit = {}
) : TextToSpeech.OnInitListener {

    enum class VoiceLanguagePref(val label: String) {
        AUTO("Auto (Hindi + English)"),
        HINDI("Hindi"),
        ENGLISH("English")
    }

    data class VoiceSettings(
        val speechRate: Float = 1.0f,
        val pitch: Float = 1.15f,
        val languagePref: VoiceLanguagePref = VoiceLanguagePref.AUTO
    )

    data class VoiceCandidate(
        val name: String,
        val localeTag: String,
        val isNetworkRequired: Boolean
    )

    data class LanguageVoiceStatus(
        val available: Boolean = false,
        val isVerifiedFemale: Boolean = false,
        val voiceName: String = "",
        val statusLabel: String = "Checking device voices..."
    )

    data class VoiceAvailabilityReport(
        val ready: Boolean = false,
        val hindi: LanguageVoiceStatus = LanguageVoiceStatus(),
        val english: LanguageVoiceStatus = LanguageVoiceStatus()
    )

    private val main = Handler(Looper.getMainLooper())
    private val prefs = ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val tts = TextToSpeech(ctx.applicationContext, this)
    private var ready = false
    private var initFailed = false
    private var pendingText: String? = null
    private var settings = loadSavedSettings(prefs)
    private var report = VoiceAvailabilityReport()

    @Volatile
    private var activeText: String = ""

    @Volatile
    private var activeUtteranceId: String = ""

    @Volatile
    private var intentionallyStopped: Boolean = false

    private var ttsWatchdogRunnable: Runnable? = null

    private var cachedHindiVoice: Voice? = null
    private var cachedEnglishVoice: Voice? = null

    override fun onInit(status: Int) {
        ready = status == TextToSpeech.SUCCESS
        initFailed = !ready
        if (!ready) {
            pendingText = null
            cancelTtsWatchdog()
            MaxAvatarBridge.onSpeechEnded()
            report = VoiceAvailabilityReport(
                ready = false,
                hindi = LanguageVoiceStatus(false, false, "", "TTS engine unavailable"),
                english = LanguageVoiceStatus(false, false, "", "TTS engine unavailable")
            )
            main.post {
                onSpeechAmplitude(0f)
                onReportUpdated(report)
                onDone()
            }
            return
        }

        tts.setPitch(settings.pitch)
        tts.setSpeechRate(settings.speechRate)
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                MaxAvatarBridge.setSpeaking(true)
                main.post {
                    onSpeechAmplitude(0.45f)
                    onStart()
                }
            }

            override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) {
                if (utteranceId == activeUtteranceId && activeText.isNotEmpty()) {
                    val safeStart = start.coerceIn(0, activeText.length)
                    val safeEnd = end.coerceIn(safeStart, activeText.length)
                    val token = activeText.substring(safeStart, safeEnd)
                    val amp = HaruAnimationProfile.computeSpeechMouthAmplitude(token)
                    MaxAvatarBridge.onSpeechRange(amp)
                    main.post { onSpeechAmplitude(amp) }
                }
            }

            override fun onDone(utteranceId: String?) {
                if (utteranceId == activeUtteranceId || activeUtteranceId.isEmpty()) {
                    cancelTtsWatchdog()
                    activeUtteranceId = ""
                    activeText = ""
                    MaxAvatarBridge.onSpeechEnded()
                    main.post {
                        onSpeechAmplitude(0f)
                        onDone()
                    }
                }
            }

            override fun onStop(utteranceId: String?, interrupted: Boolean) {
                cancelTtsWatchdog()
                activeUtteranceId = ""
                activeText = ""
                MaxAvatarBridge.onSpeechEnded()
                main.post {
                    onSpeechAmplitude(0f)
                    if (!intentionallyStopped) {
                        onDone()
                    }
                }
            }

            @Deprecated("Deprecated in Java")
            @Suppress("OVERRIDE_DEPRECATION")
            override fun onError(utteranceId: String?) {
                cancelTtsWatchdog()
                activeUtteranceId = ""
                activeText = ""
                MaxAvatarBridge.onSpeechEnded()
                main.post {
                    onSpeechAmplitude(0f)
                    onDone()
                }
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                cancelTtsWatchdog()
                activeUtteranceId = ""
                activeText = ""
                MaxAvatarBridge.onSpeechEnded()
                main.post {
                    onSpeechAmplitude(0f)
                    onDone()
                }
            }
        })

        refreshVoiceInventory()
        pendingText?.let { queued ->
            pendingText = null
            speak(queued)
        }
    }

    private fun armTtsWatchdog(uid: String, cleanText: String) {
        cancelTtsWatchdog()
        val timeoutMs = (cleanText.length * 160L).coerceIn(10_000L, 35_000L)
        val task = Runnable {
            if (activeUtteranceId == uid && !intentionallyStopped) {
                activeUtteranceId = ""
                activeText = ""
                MaxAvatarBridge.onSpeechEnded()
                onSpeechAmplitude(0f)
                onDone()
            }
        }
        ttsWatchdogRunnable = task
        main.postDelayed(task, timeoutMs)
    }

    private fun cancelTtsWatchdog() {
        ttsWatchdogRunnable?.let { main.removeCallbacks(it) }
        ttsWatchdogRunnable = null
    }

    fun getSettings(): VoiceSettings = settings

    fun getReport(): VoiceAvailabilityReport = report

    fun updateSettings(newSettings: VoiceSettings) {
        settings = newSettings.copy(
            speechRate = newSettings.speechRate.coerceIn(0.6f, 1.6f),
            pitch = newSettings.pitch.coerceIn(0.7f, 1.6f)
        )
        prefs.edit()
            .putFloat(KEY_RATE, settings.speechRate)
            .putFloat(KEY_PITCH, settings.pitch)
            .putString(KEY_LANG, settings.languagePref.name)
            .apply()
        if (ready) {
            tts.setSpeechRate(settings.speechRate)
            tts.setPitch(settings.pitch)
        }
    }

    fun refreshVoiceInventory() {
        if (!ready) return
        val voices = try {
            tts.voices?.toList().orEmpty()
        } catch (_: Exception) {
            emptyList()
        }

        val candidates = voices.map { v ->
            VoiceCandidate(
                name = v.name,
                localeTag = v.locale.toLanguageTag(),
                isNetworkRequired = v.isNetworkConnectionRequired
            )
        }

        val hindiSelection = selectVoiceForLanguage(candidates, languageCode = "hi")
        val englishSelection = selectVoiceForLanguage(candidates, languageCode = "en")

        cachedHindiVoice = hindiSelection.selected?.let { sel ->
            voices.firstOrNull { it.name == sel.name }
        }
        cachedEnglishVoice = englishSelection.selected?.let { sel ->
            voices.firstOrNull { it.name == sel.name }
        }

        val hiAvailable = cachedHindiVoice != null ||
            tts.isLanguageAvailable(Locale.forLanguageTag("hi-IN")) >= TextToSpeech.LANG_AVAILABLE
        val enAvailable = cachedEnglishVoice != null ||
            tts.isLanguageAvailable(Locale.forLanguageTag("en-IN")) >= TextToSpeech.LANG_AVAILABLE ||
            tts.isLanguageAvailable(Locale.US) >= TextToSpeech.LANG_AVAILABLE

        report = VoiceAvailabilityReport(
            ready = true,
            hindi = hindiSelection.status.copy(available = hiAvailable || hindiSelection.status.available),
            english = englishSelection.status.copy(available = enAvailable || englishSelection.status.available)
        )
        main.post { onReportUpdated(report) }
    }

    fun speak(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        if (!ready) {
            if (initFailed) {
                MaxAvatarBridge.onSpeechEnded()
                main.post(onDone)
            } else {
                pendingText = clean
            }
            return
        }

        val useHindi = shouldUseHindiVoice(clean, settings.languagePref)
        val locale = if (useHindi) Locale.forLanguageTag("hi-IN") else selectBestEnglishLocale()
        tts.setSpeechRate(settings.speechRate)
        tts.setPitch(settings.pitch)
        tts.language = locale

        val preferredVoice = if (useHindi) cachedHindiVoice else cachedEnglishVoice
        if (preferredVoice != null) {
            tts.voice = preferredVoice
        }

        val uid = "max_${System.nanoTime()}"
        intentionallyStopped = false
        activeUtteranceId = uid
        activeText = clean
        armTtsWatchdog(uid, clean)
        val status = tts.speak(clean, TextToSpeech.QUEUE_FLUSH, null, uid)
        if (status != TextToSpeech.SUCCESS) {
            cancelTtsWatchdog()
            activeUtteranceId = ""
            activeText = ""
            MaxAvatarBridge.onSpeechEnded()
            main.post {
                onSpeechAmplitude(0f)
                onDone()
            }
        }
    }

    fun stop() {
        intentionallyStopped = true
        pendingText = null
        cancelTtsWatchdog()
        activeUtteranceId = ""
        activeText = ""
        MaxAvatarBridge.onSpeechEnded()
        main.post { onSpeechAmplitude(0f) }
        if (ready) {
            tts.stop()
        }
    }

    fun shutdown() {
        stop()
        tts.shutdown()
        ready = false
    }

    private fun selectBestEnglishLocale(): Locale {
        val enIn = Locale.forLanguageTag("en-IN")
        return if (tts.isLanguageAvailable(enIn) >= TextToSpeech.LANG_AVAILABLE) {
            enIn
        } else {
            Locale.US
        }
    }

    companion object {
        private const val PREFS_NAME = "max_voice_prefs"
        private const val KEY_RATE = "speech_rate"
        private const val KEY_PITCH = "voice_pitch"
        private const val KEY_LANG = "voice_lang"

        private fun loadSavedSettings(prefs: SharedPreferences): VoiceSettings {
            val rate = prefs.getFloat(KEY_RATE, 1.0f).coerceIn(0.6f, 1.6f)
            val pitch = prefs.getFloat(KEY_PITCH, 1.15f).coerceIn(0.7f, 1.6f)
            val langName = prefs.getString(KEY_LANG, VoiceLanguagePref.AUTO.name)
            val langPref = VoiceLanguagePref.entries.firstOrNull { it.name == langName }
                ?: VoiceLanguagePref.AUTO
            return VoiceSettings(speechRate = rate, pitch = pitch, languagePref = langPref)
        }

        internal data class VoiceSelection(
            val selected: VoiceCandidate?,
            val status: LanguageVoiceStatus
        )

        private val FEMALE_NAME_HINTS = listOf(
            "female", "-f-", "_f_", "hi-in-x-hia", "hi-in-x-hie", "hi-in-x-cfn",
            "en-in-x-ena", "en-in-x-enc", "en-us-x-sfg", "en-us-x-tpf",
            "en-us-x-iob", "en-us-x-iog", "en-gb-x-gba", "en-gb-x-gbb",
            "lekha", "kalpana", "heera", "priya", "aditi", "raveena", "kajal",
            "swara", "samantha", "karen", "moira", "tessa", "victoria", "veena"
        )

        private val MALE_NAME_HINTS = listOf(
            "-m-", "_m_", "hi-in-x-hid", "hi-in-x-hib", "en-in-x-end",
            "en-in-x-ene", "en-us-x-iom", "en-us-x-tpd", "en-us-x-iol",
            "en-gb-x-gbd", "rishi", "prabhat", "madhur", "hemant",
            "alex", "daniel", "oliver", "arjun"
        )

        private val STANDALONE_MALE_REGEX = Regex("(^|[^a-z])male([^a-z]|$)")

        fun shouldUseHindiVoice(text: String, pref: VoiceLanguagePref): Boolean = when (pref) {
            VoiceLanguagePref.HINDI -> true
            VoiceLanguagePref.ENGLISH -> false
            VoiceLanguagePref.AUTO -> {
                if (text.any { it in '\u0900'..'\u097F' }) {
                    true
                } else {
                    // Hinglish heuristics: common Hindi words in Latin script
                    val lower = " ${text.lowercase()} "
                    val hinglishMarkers = listOf(
                        " hai ", " hain ", " hoon ", " hu ", " karo ", " kholo ",
                        " batao ", " mujhe ", " mera ", " meri ", " mere ", " aap ", " tum ",
                        " kya ", " kaise ", " theek ", " namaste ", " kripya ",
                        " chalu ", " lagao ", " suno ", " rahi ", " raha ",
                        " naam ", " yaad ", " bulao ", " dost ", " behan ",
                        " sakti ", " karti ", " aapki ", " tumhari ", " madad "
                    )
                    hinglishMarkers.any { lower.contains(it) }
                }
            }
        }

        internal fun isExplicitlyFemaleVoice(voiceName: String): Boolean {
            val lower = voiceName.lowercase()
            if (isExplicitlyMaleVoice(lower)) return false
            return FEMALE_NAME_HINTS.any { lower.contains(it) }
        }

        internal fun isExplicitlyMaleVoice(voiceName: String): Boolean {
            val lower = voiceName.lowercase()
            return STANDALONE_MALE_REGEX.containsMatchIn(lower) ||
                MALE_NAME_HINTS.any { lower.contains(it) }
        }

        internal fun selectVoiceForLanguage(
            candidates: List<VoiceCandidate>,
            languageCode: String
        ): VoiceSelection {
            val langPrefix = languageCode.lowercase()
            val matching = candidates.filter {
                val tag = it.localeTag.lowercase()
                tag == langPrefix || tag.startsWith("$langPrefix-") || tag.startsWith("${langPrefix}_")
            }.sortedWith(
                compareBy<VoiceCandidate> { it.isNetworkRequired }
                    .thenByDescending { it.localeTag.equals("$langPrefix-IN", ignoreCase = true) }
            )

            if (matching.isEmpty()) {
                return VoiceSelection(
                    selected = null,
                    status = LanguageVoiceStatus(
                        available = false,
                        isVerifiedFemale = false,
                        voiceName = "",
                        statusLabel = "Not installed on device"
                    )
                )
            }

            val female = matching.firstOrNull { isExplicitlyFemaleVoice(it.name) }
            if (female != null) {
                return VoiceSelection(
                    selected = female,
                    status = LanguageVoiceStatus(
                        available = true,
                        isVerifiedFemale = true,
                        voiceName = female.name,
                        statusLabel = "Female voice (${female.name})"
                    )
                )
            }

            val neutral = matching.firstOrNull { !isExplicitlyMaleVoice(it.name) }
            if (neutral != null) {
                return VoiceSelection(
                    selected = neutral,
                    status = LanguageVoiceStatus(
                        available = true,
                        isVerifiedFemale = false,
                        voiceName = neutral.name,
                        statusLabel = "System default (female unverified: ${neutral.name})"
                    )
                )
            }

            val fallbackOnlyMale = matching.first()
            return VoiceSelection(
                selected = fallbackOnlyMale,
                status = LanguageVoiceStatus(
                    available = true,
                    isVerifiedFemale = false,
                    voiceName = fallbackOnlyMale.name,
                    statusLabel = "Female voice unavailable (only male voice installed)"
                )
            )
        }
    }
}

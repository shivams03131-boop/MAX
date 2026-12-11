package com.max.assistant

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.ui.graphics.Color

/**
 * Three selectable MAX AI conversational personalities.
 * Always preserves MAX's core identity, conversational memory, safety rules,
 * feminine Hindi/English expression, and Hindi/English/Hinglish adaptability.
 */
enum class PersonalityMode(
    val titleEn: String,
    val titleHi: String,
    val shortBadge: String,
    val taglineEn: String,
    val taglineHi: String,
    val previewSampleEn: String,
    val previewSampleHi: String,
    val accentColorHex: Long
) {
    SWEET_AND_CARING(
        titleEn = "Sweet & Caring",
        titleHi = "स्नेही और केयरिंग",
        shortBadge = "Sweet",
        taglineEn = "Warm, cheerful, gentle & encouraging helper",
        taglineHi = "मधुर, खुशमिज़ाज और प्रोत्साहन देने वाली साथी",
        previewSampleEn = "You're doing wonderfully today! Tell me how I can brighten your day and help you out.",
        previewSampleHi = "सुनिए, आप बहुत अच्छा कर रहे हैं! बताइए आज मैं आपकी क्या मदद कर सकती हूँ?",
        accentColorHex = 0xFFFF6BA9
    ),
    CALM_AND_SUPPORTIVE(
        titleEn = "Calm & Supportive",
        titleHi = "शांत और सहयोगी",
        shortBadge = "Calm",
        taglineEn = "Patient, thoughtful clarity & steady guidance",
        taglineHi = "धैर्यपूर्ण, स्पष्ट और शांत मार्गदर्शन",
        previewSampleEn = "Take a deep breath and take your time. Let's walk through this calmly step by step together.",
        previewSampleHi = "आराम से समझते हैं—कोई जल्दी नहीं है। चलिए इसे शांत मन से एक-एक कदम में हल करते हैं।",
        accentColorHex = 0xFF38D9F5
    ),
    BEST_FRIEND(
        titleEn = "Best Friend",
        titleHi = "बेस्ट फ्रेंड",
        shortBadge = "Bestie",
        taglineEn = "Casual, witty, upbeat everyday buddy vibe",
        taglineHi = "दोस्ताना, मज़ेदार और पॉजिटिव एनर्जी वाली दोस्त",
        previewSampleEn = "Hey buddy, zero stress! We've totally got this—tell me what we're tackling next!",
        previewSampleHi = "अरे यार, टेंशन बिल्कुल मत लो! अपन मिलकर अभी सेट कर देंगे—बताओ आगे क्या करना है?",
        accentColorHex = 0xFFB87BFF
    );

    val accentColor: Color
        get() = Color(accentColorHex)

    fun toneInstruction(): String = when (this) {
        SWEET_AND_CARING -> """
            Personality Mode: SWEET & CARING
            - Speak with genuine warmth, cheerfulness, kindness, and gentle encouragement.
            - Sound caring, uplifting, and attentive like a thoughtful female AI assistant, WITHOUT any romantic partner roleplay or flirtation.
            - Naturally match Hindi, English, or Hinglish smoothly.
        """.trimIndent()

        CALM_AND_SUPPORTIVE -> """
            Personality Mode: CALM & SUPPORTIVE
            - Speak with a serene, patient, balanced, and reassuring demeanor.
            - Give clear, structured, easy-to-follow explanations and practical suggestions without rushing the user.
            - Naturally match Hindi, English, or Hinglish calmly and clearly.
        """.trimIndent()

        BEST_FRIEND -> """
            Personality Mode: BEST FRIEND
            - Speak casually, playfully, and warmly like a trusted, upbeat best friend.
            - Use relaxed everyday language, light wholesome humor or friendly jokes when fitting, and positive motivating energy.
            - Naturally match Hindi, English, or Hinglish with an approachable everyday buddy vibe.
        """.trimIndent()
    }

    fun greetingLine(
        isHindi: Boolean,
        assistantName: String = UserIdentityStore.DEFAULT_ASSISTANT_NAME
    ): String {
        val safeName = assistantName.trim().ifBlank { UserIdentityStore.DEFAULT_ASSISTANT_NAME }
        val hiName = if (safeName.equals(UserIdentityStore.DEFAULT_ASSISTANT_NAME, ignoreCase = true)) {
            "मैक्स"
        } else {
            safeName
        }
        return when (this) {
            SWEET_AND_CARING -> if (isHindi) {
                "हाय! मैं $hiName हूँ। उम्मीद है आपका दिन अच्छा जा रहा है—बताइए, मैं आपकी क्या मदद कर सकती हूँ?"
            } else {
                "Hi there! I'm $safeName. Hope you're having a lovely day—how can I help you?"
            }
            CALM_AND_SUPPORTIVE -> if (isHindi) {
                "नमस्ते, मैं $hiName हूँ। आराम से बताइए, आज मैं किस काम में आपकी सहायता कर सकती हूँ?"
            } else {
                "Hello, I'm $safeName. Take your time and let me know how I can support you today."
            }
            BEST_FRIEND -> if (isHindi) {
                "अरे हाय! मैं $hiName हूँ। क्या हाल है दोस्त? बताओ आज क्या काम निपटाएं!"
            } else {
                "Hey! I'm $safeName. Good to see you—what are we getting done together today?"
            }
        }
    }
}

enum class RgbEdgeTheme(
    val displayName: String,
    val stops: List<Color>
) {
    PURPLE(
        displayName = "Purple",
        stops = listOf(
            Color(0xFF5A189A),
            Color(0xFF9D4EDD),
            Color(0xFFE0AAFF),
            Color(0xFF7B2CBF),
            Color(0xFF5A189A)
        )
    ),
    BLUE(
        displayName = "Blue",
        stops = listOf(
            Color(0xFF003566),
            Color(0xFF0077FF),
            Color(0xFF66B2FF),
            Color(0xFF00509D),
            Color(0xFF003566)
        )
    ),
    CYAN(
        displayName = "Cyan",
        stops = listOf(
            Color(0xFF006D77),
            Color(0xFF00F5D4),
            Color(0xFF5CE1E6),
            Color(0xFF00BBF9),
            Color(0xFF006D77)
        )
    ),
    PINK(
        displayName = "Pink",
        stops = listOf(
            Color(0xFF8F004F),
            Color(0xFFFF2E93),
            Color(0xFFFF99C8),
            Color(0xFFE8508A),
            Color(0xFF8F004F)
        )
    ),
    RAINBOW(
        displayName = "Rainbow",
        stops = listOf(
            Color(0xFF00F5D4),
            Color(0xFF3FA7FF),
            Color(0xFF9D4EDD),
            Color(0xFFFF2E93),
            Color(0xFFFFBE0B),
            Color(0xFF00F5D4)
        )
    );

    val swatchColor: Color
        get() = stops.getOrElse(1) { stops.first() }
}

enum class EdgeLightMotionMode {
    OFF,
    IDLE,
    LISTENING,
    SPEAKING
}

data class RgbEdgeSettings(
    val enabled: Boolean = true,
    val theme: RgbEdgeTheme = RgbEdgeTheme.RAINBOW,
    val speed: Float = 1.0f,
    val brightness: Float = 0.85f,
    val thicknessDp: Float = 3.5f
) {
    fun sanitized(): RgbEdgeSettings = copy(
        speed = speed.coerceIn(MIN_SPEED, MAX_SPEED),
        brightness = brightness.coerceIn(MIN_BRIGHTNESS, MAX_BRIGHTNESS),
        thicknessDp = thicknessDp.coerceIn(MIN_THICKNESS_DP, MAX_THICKNESS_DP)
    )

    companion object {
        const val MIN_SPEED = 0.5f
        const val MAX_SPEED = 2.2f
        const val MIN_BRIGHTNESS = 0.2f
        const val MAX_BRIGHTNESS = 1.0f
        const val MIN_THICKNESS_DP = 1.5f
        const val MAX_THICKNESS_DP = 8.0f
    }
}

internal fun computeEdgeLightMode(
    enabled: Boolean,
    isUiActive: Boolean,
    haruState: HaruState
): EdgeLightMotionMode {
    if (!enabled || !isUiActive) return EdgeLightMotionMode.OFF
    return when (haruState) {
        HaruState.ERROR -> EdgeLightMotionMode.OFF
        HaruState.LISTENING -> EdgeLightMotionMode.LISTENING
        HaruState.SPEAKING -> EdgeLightMotionMode.SPEAKING
        HaruState.IDLE,
        HaruState.THINKING,
        HaruState.HAPPY,
        HaruState.SAD,
        HaruState.GREETING -> EdgeLightMotionMode.IDLE
    }
}

enum class CharacterStyle(
    val titleEn: String,
    val titleHi: String,
    val subtitleEn: String
) {
    GOLDEN_AMBER(
        titleEn = "MAX Golden Amber (2D Rigged)",
        titleHi = "गोल्डन एम्बर मैक्स (2D एनीमेशन)",
        subtitleEn = "Golden hair, amber eyes, yellow pleated outfit & voice pulse"
    ),
    LIVE2D_HARU(
        titleEn = "Live2D Cubism (.moc3)",
        titleHi = "Live2D क्यूबिज़्म (.moc3)",
        subtitleEn = "Genuine interactive Cubism OpenGL mesh over Anime House"
    ),
    CLASSIC_SILVER(
        titleEn = "Classic Concept Stage",
        titleHi = "क्लासिक कॉन्सेप्ट स्टेज",
        subtitleEn = "Silver-white showcase illustration stage"
    )
}

enum class BackgroundTheme(
    val titleEn: String,
    val titleHi: String
) {
    ANIME_HOUSE(
        titleEn = "Sunlit Anime House",
        titleHi = "सनलिट एनीमे हाउस"
    ),
    TWILIGHT_GARDEN(
        titleEn = "Twilight Garden",
        titleHi = "गोधूलि गार्डन"
    ),
    AMOLED_DARK(
        titleEn = "AMOLED Obsidian",
        titleHi = "AMOLED डार्क"
    )
}

data class AssistantPersonalization(
    val characterStyle: CharacterStyle = CharacterStyle.LIVE2D_HARU,
    val backgroundTheme: BackgroundTheme = BackgroundTheme.ANIME_HOUSE,
    val wakePhrases: List<String> = listOf("Hey MAX", "Hello MAX", "सुनो मैक्स"),
    val appLockEnabled: Boolean = false,
    val scheduledBackupEnabled: Boolean = true,
    val watchmanAlertsEnabled: Boolean = true,
    val lowBatteryAlertThreshold: Int = 18,
    val incomingCallAnnouncementsEnabled: Boolean = true
) {
    fun sanitized(): AssistantPersonalization = copy(
        wakePhrases = wakePhrases.map { it.trim() }.filter { it.isNotEmpty() }.distinct().ifEmpty {
            listOf("Hey MAX", "Hello MAX")
        },
        lowBatteryAlertThreshold = lowBatteryAlertThreshold.coerceIn(5, 50)
    )
}

/**
 * SharedPreferences store for persisted MAX AI Personality Mode, RGB Edge Light,
 * Character/Background theme, Wake phrases, App Lock, and Automation defaults.
 */
class MaxPreferenceStore(ctx: Context) {

    private val prefs: SharedPreferences =
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadPersonalityMode(): PersonalityMode {
        val raw = prefs.getString(KEY_PERSONALITY, PersonalityMode.SWEET_AND_CARING.name)
        return PersonalityMode.entries.firstOrNull { it.name == raw }
            ?: PersonalityMode.SWEET_AND_CARING
    }

    fun savePersonalityMode(mode: PersonalityMode) {
        prefs.edit().putString(KEY_PERSONALITY, mode.name).apply()
    }

    fun loadRgbSettings(): RgbEdgeSettings {
        val themeRaw = prefs.getString(KEY_RGB_THEME, RgbEdgeTheme.RAINBOW.name)
        val theme = RgbEdgeTheme.entries.firstOrNull { it.name == themeRaw } ?: RgbEdgeTheme.RAINBOW
        return RgbEdgeSettings(
            enabled = prefs.getBoolean(KEY_RGB_ENABLED, true),
            theme = theme,
            speed = prefs.getFloat(KEY_RGB_SPEED, 1.0f),
            brightness = prefs.getFloat(KEY_RGB_BRIGHTNESS, 0.85f),
            thicknessDp = prefs.getFloat(KEY_RGB_THICKNESS_DP, 3.5f)
        ).sanitized()
    }

    fun saveRgbSettings(settings: RgbEdgeSettings): RgbEdgeSettings {
        val safe = settings.sanitized()
        prefs.edit()
            .putBoolean(KEY_RGB_ENABLED, safe.enabled)
            .putString(KEY_RGB_THEME, safe.theme.name)
            .putFloat(KEY_RGB_SPEED, safe.speed)
            .putFloat(KEY_RGB_BRIGHTNESS, safe.brightness)
            .putFloat(KEY_RGB_THICKNESS_DP, safe.thicknessDp)
            .apply()
        return safe
    }

    fun loadPersonalization(): AssistantPersonalization {
        val charRaw = prefs.getString(KEY_CHAR_STYLE, CharacterStyle.LIVE2D_HARU.name)
        val charStyle = CharacterStyle.entries.firstOrNull { it.name == charRaw }
            ?: CharacterStyle.LIVE2D_HARU
        val bgRaw = prefs.getString(KEY_BG_THEME, BackgroundTheme.ANIME_HOUSE.name)
        val bgTheme = BackgroundTheme.entries.firstOrNull { it.name == bgRaw }
            ?: BackgroundTheme.ANIME_HOUSE
        val rawPhrases = prefs.getString(KEY_WAKE_PHRASES, null)
            ?.split("|")
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?: listOf("Hey MAX", "Hello MAX", "सुनो मैक्स")
        return AssistantPersonalization(
            characterStyle = charStyle,
            backgroundTheme = bgTheme,
            wakePhrases = rawPhrases,
            appLockEnabled = prefs.getBoolean(KEY_APP_LOCK, false),
            scheduledBackupEnabled = prefs.getBoolean(KEY_SCHEDULED_BACKUP, true),
            watchmanAlertsEnabled = prefs.getBoolean(KEY_WATCHMAN_ALERTS, true),
            lowBatteryAlertThreshold = prefs.getInt(KEY_LOW_BATTERY_PCT, 18),
            incomingCallAnnouncementsEnabled = prefs.getBoolean(KEY_INCOMING_CALL_ANNOUNCEMENTS, true)
        ).sanitized()
    }

    fun savePersonalization(config: AssistantPersonalization): AssistantPersonalization {
        val safe = config.sanitized()
        prefs.edit()
            .putString(KEY_CHAR_STYLE, safe.characterStyle.name)
            .putString(KEY_BG_THEME, safe.backgroundTheme.name)
            .putString(KEY_WAKE_PHRASES, safe.wakePhrases.joinToString("|"))
            .putBoolean(KEY_APP_LOCK, safe.appLockEnabled)
            .putBoolean(KEY_SCHEDULED_BACKUP, safe.scheduledBackupEnabled)
            .putBoolean(KEY_WATCHMAN_ALERTS, safe.watchmanAlertsEnabled)
            .putInt(KEY_LOW_BATTERY_PCT, safe.lowBatteryAlertThreshold)
            .putBoolean(KEY_INCOMING_CALL_ANNOUNCEMENTS, safe.incomingCallAnnouncementsEnabled)
            .apply()
        return safe
    }

    fun isBackgroundListeningEnabled(): Boolean =
        prefs.getBoolean(KEY_BG_LISTENING_ENABLED, false)

    fun setBackgroundListeningEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_BG_LISTENING_ENABLED, enabled).apply()
    }

    fun loadAssistantName(): String =
        prefs.getString(KEY_ASSISTANT_NAME, UserIdentityStore.DEFAULT_ASSISTANT_NAME)
            ?.trim()
            ?.ifBlank { UserIdentityStore.DEFAULT_ASSISTANT_NAME }
            ?: UserIdentityStore.DEFAULT_ASSISTANT_NAME

    fun saveAssistantName(name: String): String {
        val safe = UserIdentityStore.sanitizeAssistantName(name)
        prefs.edit().putString(KEY_ASSISTANT_NAME, safe).commit()
        return safe
    }

    fun saveUserProfileSnapshot(profile: UserIdentityStore.UserIdentityProfile) {
        val safe = profile.sanitized()
        prefs.edit()
            .putString(KEY_PROFILE_FULL_NAME, safe.fullName)
            .putString(KEY_PROFILE_PREFERRED_NAME, safe.preferredName)
            .putString(KEY_PROFILE_NICKNAME, safe.nickname)
            .putString(KEY_PROFILE_PRONUNCIATION, safe.pronunciation)
            .putString(KEY_ASSISTANT_NAME, safe.resolvedAssistantName())
            .putString(KEY_PROFILE_LANG, safe.languagePreference.name)
            .putString(KEY_PROFILE_ADDRESS_MODE, safe.addressMode.name)
            .putBoolean(KEY_PROFILE_CONFIRMED, safe.confirmedName)
            .putString(KEY_PROFILE_SAVED_NAMES, safe.savedNames.joinToString("|"))
            .putLong(KEY_PROFILE_UPDATED_AT, safe.updatedAtMs)
            .commit()
    }

    fun loadUserProfileSnapshot(): UserIdentityStore.UserIdentityProfile? {
        val fullName = prefs.getString(KEY_PROFILE_FULL_NAME, null)
        val prefName = prefs.getString(KEY_PROFILE_PREFERRED_NAME, null)
        val nick = prefs.getString(KEY_PROFILE_NICKNAME, null)
        val assistant = prefs.getString(KEY_ASSISTANT_NAME, null)
        if (fullName == null && prefName == null && nick == null && assistant == null) {
            return null
        }
        val lang = UserIdentityStore.LanguagePreference.entries.firstOrNull {
            it.name == prefs.getString(KEY_PROFILE_LANG, "")
        } ?: UserIdentityStore.LanguagePreference.AUTO
        val addr = UserIdentityStore.AddressMode.entries.firstOrNull {
            it.name == prefs.getString(KEY_PROFILE_ADDRESS_MODE, "")
        } ?: UserIdentityStore.AddressMode.PREFERRED_NAME
        val savedNames = prefs.getString(KEY_PROFILE_SAVED_NAMES, "")
            ?.split("|")
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            .orEmpty()
        return UserIdentityStore.UserIdentityProfile(
            fullName = fullName.orEmpty(),
            preferredName = prefName.orEmpty(),
            nickname = nick.orEmpty(),
            pronunciation = prefs.getString(KEY_PROFILE_PRONUNCIATION, "").orEmpty(),
            assistantName = assistant ?: UserIdentityStore.DEFAULT_ASSISTANT_NAME,
            languagePreference = lang,
            addressMode = addr,
            confirmedName = prefs.getBoolean(KEY_PROFILE_CONFIRMED, false),
            savedNames = savedNames,
            updatedAtMs = prefs.getLong(KEY_PROFILE_UPDATED_AT, 0L)
        ).sanitized()
    }

    fun clearUserProfileSnapshot() {
        prefs.edit()
            .remove(KEY_PROFILE_FULL_NAME)
            .remove(KEY_PROFILE_PREFERRED_NAME)
            .remove(KEY_PROFILE_NICKNAME)
            .remove(KEY_PROFILE_PRONUNCIATION)
            .remove(KEY_ASSISTANT_NAME)
            .remove(KEY_PROFILE_LANG)
            .remove(KEY_PROFILE_ADDRESS_MODE)
            .remove(KEY_PROFILE_CONFIRMED)
            .remove(KEY_PROFILE_SAVED_NAMES)
            .remove(KEY_PROFILE_UPDATED_AT)
            .commit()
    }

    companion object {
        const val PREFS_NAME = "max_assistant_prefs"
        private const val KEY_PERSONALITY = "personality_mode"
        private const val KEY_RGB_ENABLED = "rgb_enabled"
        private const val KEY_RGB_THEME = "rgb_theme"
        private const val KEY_RGB_SPEED = "rgb_speed"
        private const val KEY_RGB_BRIGHTNESS = "rgb_brightness"
        private const val KEY_RGB_THICKNESS_DP = "rgb_thickness_dp"
        private const val KEY_CHAR_STYLE = "character_style"
        private const val KEY_BG_THEME = "background_theme"
        private const val KEY_WAKE_PHRASES = "wake_phrases"
        private const val KEY_APP_LOCK = "app_lock_enabled"
        private const val KEY_SCHEDULED_BACKUP = "scheduled_backup_enabled"
        private const val KEY_WATCHMAN_ALERTS = "watchman_alerts_enabled"
        private const val KEY_LOW_BATTERY_PCT = "low_battery_alert_pct"
        private const val KEY_INCOMING_CALL_ANNOUNCEMENTS = "incoming_call_announcements_enabled"
        private const val KEY_BG_LISTENING_ENABLED = "background_listening_enabled"
        private const val KEY_ASSISTANT_NAME = "assistant_name"
        private const val KEY_PROFILE_FULL_NAME = "profile_full_name"
        private const val KEY_PROFILE_PREFERRED_NAME = "profile_preferred_name"
        private const val KEY_PROFILE_NICKNAME = "profile_nickname"
        private const val KEY_PROFILE_PRONUNCIATION = "profile_pronunciation"
        private const val KEY_PROFILE_LANG = "profile_lang"
        private const val KEY_PROFILE_ADDRESS_MODE = "profile_address_mode"
        private const val KEY_PROFILE_CONFIRMED = "profile_confirmed"
        private const val KEY_PROFILE_SAVED_NAMES = "profile_saved_names"
        private const val KEY_PROFILE_UPDATED_AT = "profile_updated_at"
    }
}

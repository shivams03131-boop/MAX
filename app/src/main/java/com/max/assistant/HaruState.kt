package com.max.assistant

/**
 * Unified interaction and animation states for MAX and Haru.
 */
enum class HaruState {
    IDLE,
    LISTENING,
    THINKING,
    SPEAKING,
    HAPPY,
    SAD,
    GREETING,
    ERROR
}

/**
 * Verified mapping between HaruState and the existing assets declared in Haru.model3.json.
 * Expressions: F01..F08
 * Motion Groups: "Idle" (haru_g_idle, haru_g_m15), "TapBody" (m26, m06, m20, m09)
 */
object HaruAnimationProfile {
    val VALID_EXPRESSIONS = setOf("F01", "F02", "F03", "F04", "F05", "F06", "F07", "F08")

    fun expressionFor(state: HaruState): String = when (state) {
        HaruState.IDLE -> "F01"
        HaruState.LISTENING -> "F06"
        HaruState.THINKING -> "F04"
        HaruState.SPEAKING -> "F01"
        HaruState.HAPPY -> "F05"
        HaruState.SAD -> "F03"
        HaruState.GREETING -> "F07"
        HaruState.ERROR -> "F03"
    }

    fun prefersBodyMotion(state: HaruState): Boolean = when (state) {
        HaruState.GREETING, HaruState.HAPPY -> true
        else -> false
    }

    /**
     * Computes a realistic mouth openness target (0.18 .. 1.0) for the active spoken token
     * delivered by TextToSpeech.UtteranceProgressListener.onRangeStart.
     */
    fun computeSpeechMouthAmplitude(token: String): Float {
        if (token.isBlank()) return 0.1f
        val trimmed = token.trim()
        if (trimmed.all { !it.isLetterOrDigit() }) return 0.08f

        var openWeight = 0f
        var count = 0
        for (ch in trimmed.lowercase()) {
            count++
            openWeight += when (ch) {
                'a', 'o', 'आ', 'ओ', 'औ', 'अ', 'ा', 'ो', 'ौ' -> 1.0f
                'e', 'u', 'ए', 'ऐ', 'उ', 'ऊ', 'े', 'ै', 'ु', 'ू' -> 0.72f
                'i', 'इ', 'ई', 'ि', 'ी' -> 0.52f
                else -> 0.38f
            }
        }
        val avg = if (count > 0) openWeight / count else 0.4f
        return (0.22f + avg * 0.78f).coerceIn(0.18f, 1.0f)
    }
}

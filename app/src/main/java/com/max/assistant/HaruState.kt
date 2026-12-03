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

    /**
     * Semantic candidate list supporting both new character rigs (Idle/Listening/Speaking/Happy...)
     * and Haru's F01..F08 expression IDs.
     */
    fun expressionCandidatesFor(state: HaruState): List<String> = when (state) {
        HaruState.IDLE -> listOf("Idle", "Neutral", "Default", "F01")
        HaruState.LISTENING -> listOf("Listening", "Curious", "Attentive", "F06", "F01")
        HaruState.THINKING -> listOf("Thinking", "F04", "F01")
        HaruState.SPEAKING -> listOf("Speaking", "Talk", "Smile", "F01")
        HaruState.HAPPY -> listOf("Happy", "Joy", "F05", "F07")
        HaruState.SAD -> listOf("Sad", "Sorry", "F03")
        HaruState.GREETING -> listOf("Greeting", "Happy", "Wave", "F07", "F05")
        HaruState.ERROR -> listOf("Error", "Sad", "F03")
    }

    fun resolveExpression(state: HaruState, availableExpressions: Set<String>): String? =
        expressionCandidatesFor(state).firstOrNull { candidate ->
            availableExpressions.any { it.equals(candidate, ignoreCase = true) }
        }?.let { match ->
            availableExpressions.first { it.equals(match, ignoreCase = true) }
        }

    fun motionGroupsFor(state: HaruState): List<String> = when (state) {
        HaruState.IDLE -> listOf("Idle")
        HaruState.LISTENING -> listOf("Listening", "Idle")
        HaruState.THINKING -> listOf("Thinking", "Idle")
        HaruState.SPEAKING -> listOf("Speaking", "TapBody", "Idle")
        HaruState.HAPPY -> listOf("Happy", "TapBody", "Idle")
        HaruState.SAD -> listOf("Sad", "Idle")
        HaruState.GREETING -> listOf("Greeting", "Happy", "TapBody", "Idle")
        HaruState.ERROR -> listOf("Error", "Sad", "Idle")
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

package com.max.assistant

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * Google Gemini AI conversation engine powered by Firebase AI Logic (no client-side API key).
 * Uses gemini-3.8-flash (free-tier compatible) with streaming, multi-turn history,
 * and Hindi / English / Hinglish persona.
 */
class GeminiBrain(
    private val modelName: String = DEFAULT_MODEL_ID
) {
    enum class ErrorKind { NETWORK, QUOTA, AUTH, TIMEOUT, UNKNOWN }

    sealed interface Result {
        data class Success(val reply: String, val emotion: HaruState) : Result
        data class Error(val kind: ErrorKind, val message: String) : Result
    }

    data class Turn(val role: String, val text: String)

    private val history = mutableListOf<Turn>()

    private val model by lazy {
        Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                temperature = 0.7f
                maxOutputTokens = 300
            },
            systemInstruction = content {
                text(SYSTEM_PROMPT)
            }
        )
    }

    suspend fun ask(
        userText: String,
        onPartial: (String) -> Unit = {}
    ): Result = withContext(Dispatchers.IO) {
        val isHindi = isDevanagari(userText)
        val trimmed = userText.trim()
        if (trimmed.isEmpty()) {
            return@withContext Result.Error(
                ErrorKind.UNKNOWN,
                if (isHindi) "कुछ सुनाई नहीं दिया, कृपया दोबारा बोलिए।"
                else "I didn't catch that. Please say it again."
            )
        }

        val snapshotHistory = trimHistoryForChat(history)
        try {
            val chat = model.startChat(
                history = snapshotHistory.map { turn ->
                    content(turn.role) { text(turn.text) }
                }
            )
            val accumulated = StringBuilder()
            withTimeout(REQUEST_TIMEOUT_MS) {
                chat.sendMessageStream(trimmed).collect { chunk ->
                    val chunkText = chunk.text.orEmpty()
                    if (chunkText.isNotEmpty()) {
                        accumulated.append(chunkText)
                        onPartial(sanitizeForSpeech(accumulated.toString()))
                    }
                }
            }
            val cleanReply = sanitizeForSpeech(accumulated.toString())
            if (cleanReply.isBlank()) {
                Log.w(TAG, "Gemini returned an empty response.")
                return@withContext Result.Error(
                    ErrorKind.UNKNOWN,
                    if (isHindi) "माफ़ कीजिए, अभी कोई उत्तर नहीं मिला। दोबारा पूछिए।"
                    else "Sorry, I didn't get a response. Please try again."
                )
            }

            appendTurn(trimmed, cleanReply)
            Result.Success(cleanReply, inferEmotion(cleanReply))
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Gemini request timed out", e)
            Result.Error(
                ErrorKind.TIMEOUT,
                if (isHindi) "जवाब आने में बहुत समय लग गया। कृपया दोबारा कोशिश करें।"
                else "Gemini took too long to respond. Please try again."
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Gemini request failed", e)
            val kind = classifyError(e)
            Result.Error(kind, formatErrorMessage(kind, isHindi))
        }
    }

    fun clearHistory() {
        history.clear()
    }

    internal fun snapshotHistory(): List<Turn> = history.toList()

    private fun appendTurn(userText: String, modelText: String) {
        history.add(Turn("user", userText))
        history.add(Turn("model", modelText))
        if (history.size > MAX_HISTORY_TURNS * 2) {
            val dropCount = history.size - MAX_HISTORY_TURNS * 2
            repeat(dropCount) { history.removeAt(0) }
        }
    }

    companion object {
        private const val TAG = "GeminiBrain"
        const val DEFAULT_MODEL_ID = "gemini-3.8-flash"
        private const val MAX_HISTORY_TURNS = 10
        private const val REQUEST_TIMEOUT_MS = 60_000L

        private val SYSTEM_PROMPT = """
            You are MAX, a cheerful, friendly, intelligent girl AI assistant living on the user's Android phone.
            Language rules:
            - If the user speaks in Hindi (Devanagari), reply in natural conversational Hindi using feminine forms (for example "बता रही हूँ", "कर रही हूँ").
            - If the user speaks in Hinglish (Hindi written in Latin script mixed with English), reply in warm Hinglish or clear Hindi/English matching their style.
            - If the user speaks in English, reply in natural conversational English.
            Formatting rules:
            - Keep answers concise: 1 to 3 short spoken sentences.
            - Never use markdown, bullet lists, asterisks, backticks, or emojis because your reply is read aloud by Text-to-Speech.
        """.trimIndent()

        fun isDevanagari(text: String): Boolean = text.any { it in '\u0900'..'\u097F' }

        internal fun trimHistoryForChat(source: List<Turn>): List<Turn> {
            var recent = source.takeLast(MAX_HISTORY_TURNS * 2)
            while (recent.isNotEmpty() && recent.first().role != "user") {
                recent = recent.drop(1)
            }
            return recent
        }

        internal fun sanitizeForSpeech(raw: String): String =
            raw.replace(Regex("[*`#_~]+"), "")
                .replace(Regex("\\s+"), " ")
                .trim()

        internal fun classifyError(t: Throwable): ErrorKind {
            val msg = buildString {
                var cur: Throwable? = t
                while (cur != null) {
                    append(cur::class.java.simpleName).append(' ')
                    append(cur.message.orEmpty()).append(' ')
                    cur = cur.cause
                }
            }.lowercase()

            return when {
                msg.contains("429") || msg.contains("quota") || msg.contains("resource_exhausted") ||
                    msg.contains("rate limit") -> ErrorKind.QUOTA
                msg.contains("403") || msg.contains("401") || msg.contains("app check") ||
                    msg.contains("appcheck") || msg.contains("api key") ||
                    msg.contains("permission_denied") || msg.contains("unauthenticated") -> ErrorKind.AUTH
                msg.contains("timeout") || msg.contains("timed out") -> ErrorKind.TIMEOUT
                msg.contains("unknownhost") || msg.contains("connect") ||
                    msg.contains("network") || msg.contains("socket") ||
                    msg.contains("offline") || msg.contains("unavailable") -> ErrorKind.NETWORK
                else -> ErrorKind.UNKNOWN
            }
        }

        internal fun formatErrorMessage(kind: ErrorKind, isHindi: Boolean): String = when (kind) {
            ErrorKind.QUOTA -> if (isHindi) {
                "अभी Gemini की सीमा पूरी हो गई है। कृपया थोड़ी देर बाद फिर कोशिश करें।"
            } else {
                "Gemini usage limit reached for now. Please try again in a moment."
            }
            ErrorKind.AUTH -> if (isHindi) {
                "Gemini सेवा सत्यापित नहीं हो सकी। कृपया ऐप की Firebase App Check सेटिंग जांचें।"
            } else {
                "Gemini authorization failed. Please check Firebase App Check configuration."
            }
            ErrorKind.NETWORK -> if (isHindi) {
                "इंटरनेट कनेक्शन नहीं मिल रहा है। कृपया नेटवर्क जांचकर दोबारा बोलिए।"
            } else {
                "Network connection is unavailable. Please check your internet and try again."
            }
            ErrorKind.TIMEOUT -> if (isHindi) {
                "जवाब आने में समय लग रहा है। कृपया दोबारा कोशिश करें।"
            } else {
                "The request timed out. Please try again."
            }
            ErrorKind.UNKNOWN -> if (isHindi) {
                "माफ़ कीजिए, अभी जवाब बनाने में दिक्कत आई। कृपया दोबारा कोशिश करें।"
            } else {
                "Sorry, something went wrong while generating a reply. Please try again."
            }
        }

        internal fun inferEmotion(reply: String): HaruState {
            val lower = reply.lowercase()
            return when {
                listOf("sorry", "माफ़", "दिक्कत", "unfortunately", "couldn't", "नहीं कर").any {
                    lower.contains(it)
                } -> HaruState.SAD
                listOf("great", "happy", "glad", "awesome", "welcome", "ज़रूर", "बिल्कुल", "खुशी", "बढ़िया", "नमस्ते", "हाय", "hello")
                    .any { lower.contains(it) } -> HaruState.HAPPY
                else -> HaruState.IDLE
            }
        }
    }
}

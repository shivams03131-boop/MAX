package com.max.assistant

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.APINotConfiguredException
import com.google.firebase.ai.type.ContentBlockedException
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.ai.type.InvalidAPIKeyException
import com.google.firebase.ai.type.InvalidLocationException
import com.google.firebase.ai.type.PermissionMissingException
import com.google.firebase.ai.type.PromptBlockedException
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestOptions
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ResponseStoppedException
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ServiceConnectionHandshakeFailedException
import com.google.firebase.ai.type.ServiceDisabledException
import com.google.firebase.ai.type.UnknownException
import com.google.firebase.ai.type.UnsupportedUserLocationException
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import java.io.EOFException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.channels.ClosedChannelException
import java.nio.channels.UnresolvedAddressException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.coroutineContext

/**
 * Google Gemini AI conversation engine powered by Firebase AI Logic (no client-side API key).
 * Uses gemini-3.8-flash (free-tier compatible) with streaming, non-streaming/model fallback,
 * multi-turn history, accurate diagnostic error classification, and Hindi / English / Hinglish persona.
 */
class GeminiBrain(
    private val context: Context? = null,
    private val modelName: String = DEFAULT_MODEL_ID
) {
    enum class ErrorKind {
        NETWORK,
        QUOTA,
        API_KEY,
        APP_CHECK,
        SERVICE_DISABLED,
        MODEL_UNAVAILABLE,
        SAFETY_BLOCKED,
        LOCATION_UNSUPPORTED,
        TIMEOUT,
        UNKNOWN
    }

    sealed interface Result {
        data class Success(val reply: String, val emotion: HaruState) : Result
        data class Error(val kind: ErrorKind, val message: String) : Result
    }

    data class Turn(val role: String, val text: String)

    private val historyLock = Any()
    private val history = mutableListOf<Turn>()

    private fun buildModel(targetModel: String): GenerativeModel =
        Firebase.ai(backend = createBackend()).generativeModel(
            modelName = targetModel,
            generationConfig = generationConfig {
                temperature = 0.7f
                maxOutputTokens = 512
            },
            systemInstruction = content {
                text(SYSTEM_PROMPT)
            },
            requestOptions = RequestOptions(SDK_REQUEST_TIMEOUT_MS)
        )

    private val primaryModel by lazy { buildModel(modelName) }
    private val fallbackModel by lazy { buildModel(FALLBACK_MODEL_ID) }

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

        if (context != null) {
            if (!isNetworkAvailable(context)) {
                Log.w(TAG, "Preflight check failed: no active internet connection.")
                return@withContext Result.Error(
                    ErrorKind.NETWORK,
                    formatErrorMessage(ErrorKind.NETWORK, isHindi)
                )
            }
            if (!ensureFirebaseInitialized(context)) {
                Log.e(TAG, "Preflight check failed: FirebaseApp could not be initialized.")
                return@withContext Result.Error(
                    ErrorKind.SERVICE_DISABLED,
                    formatErrorMessage(
                        ErrorKind.SERVICE_DISABLED,
                        isHindi,
                        "FirebaseApp not initialized / google-services.json missing"
                    )
                )
            }
            if (!ensureAppCheckConfigured(context)) {
                Log.w(TAG, "App Check could not be verified before Gemini request; proceeding with Firebase check.")
            }
        }

        val snapshotHistory = synchronized(historyLock) { trimHistoryForChat(history) }
        val startMs = System.currentTimeMillis()
        Log.i(
            TAG,
            "Dispatching Gemini request | model=$modelName | lang=${if (isHindi) "hi" else "en/hinglish"} | historyTurns=${snapshotHistory.size / 2}"
        )

        try {
            val reply = executeChatRequest(primaryModel, snapshotHistory, trimmed, onPartial)
            if (reply.isBlank()) {
                Log.w(TAG, "Gemini ($modelName) returned an empty response.")
                return@withContext Result.Error(
                    ErrorKind.UNKNOWN,
                    formatErrorMessage(
                        ErrorKind.UNKNOWN,
                        isHindi,
                        "Empty response from $modelName"
                    )
                )
            }
            val elapsedMs = System.currentTimeMillis() - startMs
            Log.i(TAG, "Gemini response received | model=$modelName | chars=${reply.length} | elapsedMs=$elapsedMs")
            appendTurn(trimmed, reply)
            Result.Success(reply, inferEmotion(reply))
        } catch (e: TimeoutCancellationException) {
            coroutineContext.ensureActive()
            val detail = extractDiagnosticDetail(e)
            Log.e(TAG, "Gemini ($modelName) timed out after streaming + unary fallback: $detail")
            return@withContext retryWithFallback(
                snapshotHistory = snapshotHistory,
                prompt = trimmed,
                onPartial = onPartial,
                isHindi = isHindi,
                startMs = startMs,
                primaryKind = ErrorKind.TIMEOUT,
                primaryDetail = detail,
                preferUnary = true
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val primaryKind = classifyError(e)
            val detail = extractDiagnosticDetail(e)
            Log.e(TAG, "Gemini ($modelName) failed [$primaryKind]: $detail")
            if (primaryKind == ErrorKind.APP_CHECK) {
                Log.e(
                    TAG,
                    "Firebase App Check rejected request (403). Verify active App Check provider & registered debug token or Play Integrity SHA-256 in Firebase Console."
                )
            }

            if (primaryKind == ErrorKind.MODEL_UNAVAILABLE ||
                primaryKind == ErrorKind.NETWORK ||
                primaryKind == ErrorKind.TIMEOUT
            ) {
                if (primaryKind == ErrorKind.NETWORK) {
                    delay(RETRY_BACKOFF_MS)
                }
                return@withContext retryWithFallback(
                    snapshotHistory = snapshotHistory,
                    prompt = trimmed,
                    onPartial = onPartial,
                    isHindi = isHindi,
                    startMs = startMs,
                    primaryKind = primaryKind,
                    primaryDetail = detail,
                    preferUnary = primaryKind == ErrorKind.TIMEOUT
                )
            }

            Result.Error(primaryKind, formatErrorMessage(primaryKind, isHindi, detail))
        }
    }

    private suspend fun retryWithFallback(
        snapshotHistory: List<Turn>,
        prompt: String,
        onPartial: (String) -> Unit,
        isHindi: Boolean,
        startMs: Long,
        primaryKind: ErrorKind,
        primaryDetail: String,
        preferUnary: Boolean
    ): Result {
        coroutineContext.ensureActive()
        if (context != null && !isNetworkAvailable(context)) {
            return Result.Error(ErrorKind.NETWORK, formatErrorMessage(ErrorKind.NETWORK, isHindi))
        }
        val targetModel = if (modelName != FALLBACK_MODEL_ID) fallbackModel else primaryModel
        val targetModelId = if (modelName != FALLBACK_MODEL_ID) FALLBACK_MODEL_ID else modelName
        return try {
            Log.i(TAG, "Retrying Gemini request | model=$targetModelId | preferUnary=$preferUnary | reason=$primaryKind")
            val fallbackReply = executeChatRequest(
                generativeModel = targetModel,
                snapshotHistory = snapshotHistory,
                prompt = prompt,
                onPartial = onPartial,
                preferUnary = preferUnary
            )
            if (fallbackReply.isNotBlank()) {
                val elapsedMs = System.currentTimeMillis() - startMs
                Log.i(TAG, "Gemini retry response received | model=$targetModelId | chars=${fallbackReply.length} | elapsedMs=$elapsedMs")
                appendTurn(prompt, fallbackReply)
                Result.Success(fallbackReply, inferEmotion(fallbackReply))
            } else {
                Result.Error(primaryKind, formatErrorMessage(primaryKind, isHindi, primaryDetail))
            }
        } catch (retryEx: TimeoutCancellationException) {
            coroutineContext.ensureActive()
            val detail = extractDiagnosticDetail(retryEx)
            Log.e(TAG, "Gemini retry ($targetModelId) timed out: $detail")
            Result.Error(ErrorKind.TIMEOUT, formatErrorMessage(ErrorKind.TIMEOUT, isHindi, detail))
        } catch (retryEx: CancellationException) {
            throw retryEx
        } catch (retryEx: Exception) {
            val retryKind = classifyError(retryEx)
            val retryDetail = extractDiagnosticDetail(retryEx)
            Log.e(TAG, "Gemini retry ($targetModelId) also failed [$retryKind]: $retryDetail")
            Result.Error(retryKind, formatErrorMessage(retryKind, isHindi, retryDetail))
        }
    }

    private suspend fun executeChatRequest(
        generativeModel: GenerativeModel,
        snapshotHistory: List<Turn>,
        prompt: String,
        onPartial: (String) -> Unit,
        preferUnary: Boolean = false
    ): String {
        val mappedHistory = snapshotHistory.map { turn ->
            content(turn.role) { text(turn.text) }
        }

        if (!preferUnary) {
            val accumulated = StringBuilder()
            var streamTimedOut = false
            try {
                val streamChat = generativeModel.startChat(history = mappedHistory)
                withTimeout(STREAM_TIMEOUT_MS) {
                    streamChat.sendMessageStream(prompt).collect { chunk ->
                        val chunkText = chunk.text.orEmpty()
                        if (chunkText.isNotEmpty()) {
                            accumulated.append(chunkText)
                            onPartial(sanitizeForSpeech(accumulated.toString()))
                        }
                    }
                }
            } catch (e: TimeoutCancellationException) {
                coroutineContext.ensureActive()
                streamTimedOut = true
                Log.w(TAG, "Streaming timed out after ${STREAM_TIMEOUT_MS}ms; falling back to non-streaming sendMessage.")
            }

            val streamed = sanitizeForSpeech(accumulated.toString())
            if (streamed.isNotBlank()) {
                return streamed
            }
            if (!streamTimedOut) {
                Log.w(TAG, "Streaming completed with empty text; trying non-streaming sendMessage.")
            }
        }

        // Fresh chat session for unary POST fallback (avoids SSE stalls and duplicate history entries)
        val unaryChat = generativeModel.startChat(history = mappedHistory)
        val response = withTimeout(UNARY_TIMEOUT_MS) {
            unaryChat.sendMessage(prompt)
        }
        return sanitizeForSpeech(response.text.orEmpty())
    }

    fun clearHistory() {
        synchronized(historyLock) {
            history.clear()
        }
    }

    internal fun snapshotHistory(): List<Turn> =
        synchronized(historyLock) { history.toList() }

    private fun appendTurn(userText: String, modelText: String) {
        synchronized(historyLock) {
            history.add(Turn("user", userText))
            history.add(Turn("model", modelText))
            if (history.size > MAX_HISTORY_TURNS * 2) {
                val dropCount = history.size - MAX_HISTORY_TURNS * 2
                repeat(dropCount) { history.removeAt(0) }
            }
        }
    }

    companion object {
        private const val TAG = "GeminiBrain"
        const val DEFAULT_MODEL_ID = "gemini-3.8-flash"
        const val FALLBACK_MODEL_ID = "gemini-3.5-flash-lite"
        private const val MAX_HISTORY_TURNS = 10
        private const val STREAM_TIMEOUT_MS = 20_000L
        private const val UNARY_TIMEOUT_MS = 25_000L
        private const val SDK_REQUEST_TIMEOUT_MS = 28_000L
        private const val RETRY_BACKOFF_MS = 600L

        internal fun createBackend(): GenerativeBackend = GenerativeBackend.googleAI()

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

        internal fun isNetworkAvailable(ctx: Context): Boolean {
            return try {
                val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                    ?: return true
                val activeNetwork = cm.activeNetwork ?: return false
                val caps = cm.getNetworkCapabilities(activeNetwork) ?: return false
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            } catch (e: Exception) {
                Log.w(TAG, "Unable to query ConnectivityManager (${e::class.java.simpleName}); proceeding with request")
                true
            }
        }

        private fun ensureFirebaseInitialized(ctx: Context): Boolean {
            return try {
                if (FirebaseApp.getApps(ctx).isEmpty()) {
                    FirebaseApp.initializeApp(ctx) != null
                } else {
                    true
                }
            } catch (e: Exception) {
                Log.e(TAG, "FirebaseApp initialization error: ${redactSensitiveInfo(e.message.orEmpty())}")
                false
            }
        }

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

        internal fun redactSensitiveInfo(raw: String): String =
            raw.replace(Regex("AIza[0-9A-Za-z_\\-]{15,}"), "[REDACTED_API_KEY]")
                .replace(Regex("eyJ[0-9A-Za-z_\\-]{10,}\\.[0-9A-Za-z_\\-]{10,}\\.[0-9A-Za-z_\\-]{10,}"), "[REDACTED_TOKEN]")
                .replace(Regex("(?i)bearer\\s+[A-Za-z0-9._~+/=-]+"), "Bearer [REDACTED]")
                .replace(Regex("(?i)(api_?key|x-goog-api-key|token|secret|authorization)\\s*[=:]\\s*[^\\s,;)}\"]+"), "$1=[REDACTED]")

        internal fun extractDiagnosticDetail(t: Throwable): String {
            val causes = generateSequence(t) { it.cause }.toList()
            val deepest = causes.lastOrNull()
            val primaryMsg = redactSensitiveInfo(t.message?.trim().orEmpty())
            val deepMsg = redactSensitiveInfo(deepest?.message?.trim().orEmpty())
            val summary = when {
                primaryMsg.isNotEmpty() && deepMsg.isNotEmpty() && deepMsg != primaryMsg &&
                    !primaryMsg.contains(deepMsg) ->
                    "${t::class.java.simpleName}: $primaryMsg (${deepest!!::class.java.simpleName}: $deepMsg)"
                primaryMsg.isNotEmpty() ->
                    "${t::class.java.simpleName}: $primaryMsg"
                deepest != null && deepMsg.isNotEmpty() ->
                    "${t::class.java.simpleName} -> ${deepest::class.java.simpleName}: $deepMsg"
                deepest != null && deepest !== t ->
                    "${t::class.java.simpleName} -> ${deepest::class.java.simpleName}"
                else ->
                    t::class.java.simpleName
            }
            return summary.replace(Regex("\\s+"), " ").take(160)
        }

        internal fun classifyError(t: Throwable): ErrorKind {
            val chain = generateSequence(t) { it.cause }.toList()
            val combinedText = buildString {
                for (err in chain) {
                    append(err::class.java.simpleName).append(' ')
                    append(err.message.orEmpty()).append(' ')
                }
            }.lowercase()

            // 1. Check strongly typed Firebase AI Logic & Java/Ktor exceptions along the cause chain
            for (err in chain) {
                when (err) {
                    is InvalidAPIKeyException -> return ErrorKind.API_KEY
                    is ServiceDisabledException,
                    is APINotConfiguredException -> return ErrorKind.SERVICE_DISABLED
                    is QuotaExceededException -> return ErrorKind.QUOTA
                    is RequestTimeoutException,
                    is TimeoutCancellationException,
                    is SocketTimeoutException -> return ErrorKind.TIMEOUT
                    is PromptBlockedException,
                    is ContentBlockedException,
                    is ResponseStoppedException -> return ErrorKind.SAFETY_BLOCKED
                    is UnsupportedUserLocationException,
                    is InvalidLocationException -> return ErrorKind.LOCATION_UNSUPPORTED
                    is PermissionMissingException -> {
                        return when {
                            combinedText.contains("api key") || combinedText.contains("apikey") ->
                                ErrorKind.API_KEY
                            combinedText.contains("has not been used") ||
                                combinedText.contains("is disabled") ||
                                combinedText.contains("enable it by visiting") ||
                                combinedText.contains("firebasevertexai") ||
                                combinedText.contains("service disabled") ->
                                ErrorKind.SERVICE_DISABLED
                            else -> ErrorKind.APP_CHECK
                        }
                    }
                    is ServiceConnectionHandshakeFailedException -> return ErrorKind.NETWORK
                }
            }

            // 2. Check text patterns from server / HTTP / Ktor errors before generic IO fallback
            when {
                combinedText.contains("429") || combinedText.contains("quota") ||
                    combinedText.contains("resource_exhausted") || combinedText.contains("rate limit") ||
                    combinedText.contains("too many requests") -> return ErrorKind.QUOTA

                combinedText.contains("api key") || combinedText.contains("api_key") ||
                    combinedText.contains("apikey") || combinedText.contains("invalid key") ||
                    combinedText.contains("key_invalid") -> return ErrorKind.API_KEY

                // Must check disabled/unconfigured API patterns before generic HTTP 403 / PERMISSION_DENIED
                combinedText.contains("has not been used") || combinedText.contains("is disabled") ||
                    combinedText.contains("enable it by visiting") || combinedText.contains("firebasevertexai") ||
                    combinedText.contains("generativelanguage") || combinedText.contains("service_disabled") ||
                    combinedText.contains("service disabled") || combinedText.contains("api_not_configured") ||
                    combinedText.contains("not configured") || combinedText.contains("firebaseapp") ||
                    combinedText.contains("firebaseai") -> return ErrorKind.SERVICE_DISABLED

                combinedText.contains("app check") || combinedText.contains("appcheck") ||
                    combinedText.contains("attestation") || combinedText.contains("401") ||
                    combinedText.contains("403") || combinedText.contains("unauthenticated") ||
                    combinedText.contains("permission_denied") || combinedText.contains("permission denied") ->
                    return ErrorKind.APP_CHECK

                combinedText.contains("404") || combinedText.contains("not_found") ||
                    combinedText.contains("model_not_found") ||
                    (combinedText.contains("model") && (combinedText.contains("not found") ||
                        combinedText.contains("unsupported") || combinedText.contains("unavailable"))) ->
                    return ErrorKind.MODEL_UNAVAILABLE

                combinedText.contains("safety") || combinedText.contains("blocked") ||
                    combinedText.contains("prohibited") -> return ErrorKind.SAFETY_BLOCKED

                combinedText.contains("location") || combinedText.contains("region") ||
                    combinedText.contains("country") -> return ErrorKind.LOCATION_UNSUPPORTED

                combinedText.contains("timeout") || combinedText.contains("timed out") ||
                    combinedText.contains("deadline_exceeded") -> return ErrorKind.TIMEOUT
            }

            // 3. Check network exception classes (Ktor UnresolvedAddressException, SSL, Socket, IO)
            for (err in chain) {
                when (err) {
                    is UnknownHostException,
                    is UnresolvedAddressException,
                    is ConnectException,
                    is SocketException,
                    is ClosedChannelException,
                    is SSLHandshakeException,
                    is SSLException,
                    is EOFException -> return ErrorKind.NETWORK
                    is IOException -> return ErrorKind.NETWORK
                }
                val simple = err::class.java.simpleName.lowercase()
                if (simple.contains("timeout")) return ErrorKind.TIMEOUT
                if (simple.contains("network") || simple.contains("connect") ||
                    simple.contains("socket") || simple.contains("unresolved") ||
                    simple.contains("closedchannel") || simple.contains("ssl")
                ) {
                    return ErrorKind.NETWORK
                }
            }

            if (combinedText.contains("unknownhost") || combinedText.contains("unresolved") ||
                combinedText.contains("connect") || combinedText.contains("network") ||
                combinedText.contains("socket") || combinedText.contains("offline") ||
                combinedText.contains("unavailable") || combinedText.contains("ssl") ||
                combinedText.contains("dns") || combinedText.contains("host")
            ) {
                return ErrorKind.NETWORK
            }

            // ServerException or UnknownException without specific classification
            for (err in chain) {
                if (err is ServerException || err is UnknownException) {
                    return ErrorKind.UNKNOWN
                }
            }

            return ErrorKind.UNKNOWN
        }

        internal fun formatErrorMessage(
            kind: ErrorKind,
            isHindi: Boolean,
            detail: String? = null
        ): String {
            val cleanDetail = detail?.trim()?.takeIf { it.isNotEmpty() }
            val suffix = if (cleanDetail != null) " ($cleanDetail)" else ""
            return when (kind) {
                ErrorKind.QUOTA -> if (isHindi) {
                    "अभी Gemini की API सीमा पूरी हो गई है। कृपया थोड़ी देर बाद फिर कोशिश करें$suffix।"
                } else {
                    "Gemini API quota limit reached. Please try again in a moment$suffix."
                }
                ErrorKind.API_KEY -> if (isHindi) {
                    "Gemini API Key अमान्य या अनुपलब्ध है। कृपया Firebase प्रोजेक्ट की API कुंजी जांचें$suffix।"
                } else {
                    "Gemini API key is missing, invalid, or restricted. Check Firebase project credentials$suffix."
                }
                ErrorKind.APP_CHECK -> if (isHindi) {
                    "Firebase App Check सत्यापन असफल रहा (403)। इस APK के लिए Firebase Console में App Check debug टोकन या Play Integrity सत्यापन आवश्यक है$suffix।"
                } else {
                    "Firebase App Check verification failed (403). Register this build's App Check debug token or Play Integrity SHA-256 in Firebase Console$suffix."
                }
                ErrorKind.SERVICE_DISABLED -> if (isHindi) {
                    "इस Firebase प्रोजेक्ट में Gemini / Firebase AI Logic सेवा सक्रिय नहीं है या कॉन्फ़िगरेशन अधूरा है$suffix।"
                } else {
                    "Firebase AI Logic service is disabled or not configured for this project$suffix."
                }
                ErrorKind.MODEL_UNAVAILABLE -> if (isHindi) {
                    "चयनित Gemini मॉडल अभी उपलब्ध नहीं है$suffix।"
                } else {
                    "The requested Gemini model is unavailable right now$suffix."
                }
                ErrorKind.SAFETY_BLOCKED -> if (isHindi) {
                    "सुरक्षा नीति के कारण इस प्रश्न का उत्तर नहीं बनाया जा सका।"
                } else {
                    "That response was blocked by safety filters. Please rephrase your question."
                }
                ErrorKind.LOCATION_UNSUPPORTED -> if (isHindi) {
                    "यह Gemini सेवा आपके वर्तमान क्षेत्र में समर्थित नहीं है$suffix।"
                } else {
                    "Gemini service is not supported in your current region$suffix."
                }
                ErrorKind.NETWORK -> if (isHindi) {
                    "इंटरनेट कनेक्शन नहीं मिल रहा है। कृपया नेटवर्क जांचकर दोबारा बोलिए।"
                } else {
                    "Network connection is unavailable. Please check your internet and try again."
                }
                ErrorKind.TIMEOUT -> if (isHindi) {
                    "Gemini से जवाब आने में बहुत समय लग गया। कृपया नेटवर्क जांचकर दोबारा कोशिश करें$suffix।"
                } else {
                    "Gemini request timed out. Please check your connection and try again$suffix."
                }
                ErrorKind.UNKNOWN -> if (isHindi) {
                    if (cleanDetail != null) {
                        "Gemini से जवाब नहीं मिल सका: $cleanDetail"
                    } else {
                        "माफ़ कीजिए, अभी जवाब बनाने में दिक्कत आई। कृपया दोबारा कोशिश करें।"
                    }
                } else {
                    if (cleanDetail != null) {
                        "Gemini request failed: $cleanDetail"
                    } else {
                        "Sorry, something went wrong while generating a reply. Please try again."
                    }
                }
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

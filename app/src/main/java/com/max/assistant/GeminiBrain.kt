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
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.UnknownException
import com.google.firebase.ai.type.UnsupportedUserLocationException
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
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
 * Uses gemini-4-hydrogen (ThinkingLevel.LOW) by default with automatic failover to
 * gemini-3.5-flash-lite (ThinkingLevel.MINIMAL) and gemini-3.8-flash (ThinkingLevel.LOW),
 * exponential backoff for 429/503/504 spikes, split timeouts, multi-turn history,
 * and Hindi / English / Hinglish persona.
 */
class GeminiBrain(
    private val context: Context? = null,
    private val modelName: String = DEFAULT_MODEL_ID,
    private val fallbackModelName: String = FALLBACK_MODEL_ID,
    private val tertiaryModelName: String = TERTIARY_MODEL_ID,
    private val requestExecutor: (suspend (
        targetModel: String,
        preferUnary: Boolean,
        history: List<Turn>,
        prompt: String,
        onPartial: (String) -> Unit
    ) -> String)? = null,
    private val delayFn: suspend (Long) -> Unit = { ms -> delay(ms) }
) {
    enum class ErrorKind {
        NETWORK,
        SERVER_BUSY,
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

    private sealed interface AttemptOutcome {
        data class Success(val reply: String, val modelUsed: String) : AttemptOutcome
        data class Failure(val kind: ErrorKind, val detail: String) : AttemptOutcome
    }

    private val historyLock = Any()
    private val history = mutableListOf<Turn>()

    private data class ModelCacheKey(
        val personalityMode: PersonalityMode,
        val targetModel: String,
        val assistantName: String,
        val identitySignature: String
    )

    private val modelCache = mutableMapOf<ModelCacheKey, GenerativeModel>()

    @Synchronized
    fun clearModelCache() {
        modelCache.clear()
    }

    @Synchronized
    private fun getOrCreateModel(
        targetModel: String,
        personalityMode: PersonalityMode,
        assistantName: String,
        userIdentity: UserIdentityStore.UserIdentityProfile?
    ): GenerativeModel {
        val safeAssistant = UserIdentityStore.sanitizeAssistantName(assistantName)
        val sig = userIdentity?.let {
            "${it.fullName}|${it.preferredName}|${it.nickname}|${it.languagePreference.name}|${it.addressMode.name}"
        }.orEmpty()
        val key = ModelCacheKey(personalityMode, targetModel, safeAssistant, sig)
        return modelCache.getOrPut(key) {
            Firebase.ai(backend = createBackend()).generativeModel(
                modelName = targetModel,
                generationConfig = generationConfig {
                    temperature = 0.7f
                    // maxOutputTokens is shared with internal thinking tokens; keep headroom to avoid ResponseStoppedException.
                    maxOutputTokens = DEFAULT_MAX_OUTPUT_TOKENS
                    thinkingConfig = thinkingConfig {
                        thinkingLevel = recommendedThinkingLevel(targetModel)
                    }
                },
                systemInstruction = content {
                    text(buildSystemPrompt(personalityMode, safeAssistant, userIdentity))
                },
                requestOptions = RequestOptions(SDK_REQUEST_TIMEOUT_MS)
            )
        }
    }

    suspend fun ask(
        userText: String,
        personalityMode: PersonalityMode = PersonalityMode.SWEET_AND_CARING,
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

        if (context != null && requestExecutor == null) {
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
        val activeIdentity = if (context != null) UserIdentityStore.loadProfile(context) else null
        val assistantName = activeIdentity?.resolvedAssistantName() ?: UserIdentityStore.DEFAULT_ASSISTANT_NAME
        val memoryContext = if (context != null) {
            MaxMindStore.buildRelevantMemoryContext(context, trimmed)
        } else {
            ""
        }
        val augmentedPrompt = if (memoryContext.isNotEmpty()) {
            "User profile & approved memories (use preferred name naturally at most once where fitting — NEVER repeat it in every sentence; never guess unconfirmed facts or names, and ask to confirm if uncertain):\n$memoryContext\n\nUser message: $trimmed"
        } else {
            trimmed
        }
        val startMs = System.currentTimeMillis()
        Log.i(
            TAG,
            "Dispatching Gemini request | model=$modelName | assistant=$assistantName | lang=${if (isHindi) "hi" else "en/hinglish"} | historyTurns=${snapshotHistory.size / 2}"
        )

        try {
            return@withContext withTimeout(TOTAL_ASK_TIMEOUT_MS) {
                val primaryOutcome = attemptModelWithBackoff(
                    targetModelId = modelName,
                    personalityMode = personalityMode,
                    assistantName = assistantName,
                    userIdentity = activeIdentity,
                    maxAttempts = PRIMARY_MAX_ATTEMPTS,
                    modelBudgetMs = PRIMARY_TIMEOUT_MS,
                    snapshotHistory = snapshotHistory,
                    prompt = augmentedPrompt,
                    onPartial = onPartial,
                    isHindi = isHindi,
                    startPreferUnary = false
                )

                when (primaryOutcome) {
                    is AttemptOutcome.Success -> {
                        val elapsedMs = System.currentTimeMillis() - startMs
                        Log.i(
                            TAG,
                            "Gemini response received | model=${primaryOutcome.modelUsed} | chars=${primaryOutcome.reply.length} | elapsedMs=$elapsedMs"
                        )
                        appendTurn(trimmed, primaryOutcome.reply)
                        Result.Success(primaryOutcome.reply, inferEmotion(primaryOutcome.reply))
                    }
                    is AttemptOutcome.Failure -> {
                        val alternateModels = listOf(fallbackModelName, tertiaryModelName)
                            .distinct()
                            .filter { it.isNotBlank() && it != modelName }
                        if (alternateModels.isEmpty() || !shouldFallbackToAlternateModel(primaryOutcome.kind)) {
                            val installSource = context?.let(::detectAppInstallSource) ?: AppInstallSource.UNKNOWN
                            return@withTimeout Result.Error(
                                primaryOutcome.kind,
                                formatErrorMessage(
                                    primaryOutcome.kind,
                                    isHindi,
                                    primaryOutcome.detail,
                                    installSource = installSource
                                )
                            )
                        }

                        var lastFailure: AttemptOutcome.Failure = primaryOutcome
                        for ((index, altModelId) in alternateModels.withIndex()) {
                            coroutineContext.ensureActive()
                            if (context != null && requestExecutor == null && !isNetworkAvailable(context)) {
                                return@withTimeout Result.Error(
                                    ErrorKind.NETWORK,
                                    formatErrorMessage(ErrorKind.NETWORK, isHindi)
                                )
                            }
                            Log.w(
                                TAG,
                                "Model failure [${lastFailure.kind}]; failing over to alternate model $altModelId"
                            )
                            val budgetMs = if (index == 0) FALLBACK_TIMEOUT_MS else TERTIARY_TIMEOUT_MS
                            val altOutcome = attemptModelWithBackoff(
                                targetModelId = altModelId,
                                personalityMode = personalityMode,
                                assistantName = assistantName,
                                userIdentity = activeIdentity,
                                maxAttempts = FALLBACK_MAX_ATTEMPTS,
                                modelBudgetMs = budgetMs,
                                snapshotHistory = snapshotHistory,
                                prompt = augmentedPrompt,
                                onPartial = onPartial,
                                isHindi = isHindi,
                                startPreferUnary = lastFailure.kind == ErrorKind.TIMEOUT
                            )
                            when (altOutcome) {
                                is AttemptOutcome.Success -> {
                                    val elapsedMs = System.currentTimeMillis() - startMs
                                    Log.i(
                                        TAG,
                                        "Gemini failover response received | model=${altOutcome.modelUsed} | chars=${altOutcome.reply.length} | elapsedMs=$elapsedMs"
                                    )
                                    appendTurn(trimmed, altOutcome.reply)
                                    return@withTimeout Result.Success(
                                        altOutcome.reply,
                                        inferEmotion(altOutcome.reply)
                                    )
                                }
                                is AttemptOutcome.Failure -> {
                                    lastFailure = altOutcome
                                    if (!shouldFallbackToAlternateModel(altOutcome.kind)) {
                                        break
                                    }
                                }
                            }
                        }

                        val installSource = context?.let(::detectAppInstallSource) ?: AppInstallSource.UNKNOWN
                        Result.Error(
                            lastFailure.kind,
                            formatErrorMessage(
                                lastFailure.kind,
                                isHindi,
                                lastFailure.detail,
                                installSource = installSource
                            )
                        )
                    }
                }
            }
        } catch (e: TimeoutCancellationException) {
            coroutineContext.ensureActive()
            val detail = extractDiagnosticDetail(e)
            Log.e(TAG, "Gemini overall request budget (${TOTAL_ASK_TIMEOUT_MS}ms) timed out: $detail")
            Result.Error(ErrorKind.TIMEOUT, formatErrorMessage(ErrorKind.TIMEOUT, isHindi, detail))
        } catch (e: CancellationException) {
            throw e
        }
    }

    /**
     * Generates a single short, respectful comment draft for YouTube/Instagram without
     * polluting MAX's conversational chat history or auto-posting anything.
     */
    suspend fun draftSocialComment(
        platform: String,
        topicHint: String,
        isHindi: Boolean
    ): Result = withContext(Dispatchers.IO) {
        if (context != null) {
            if (!isNetworkAvailable(context)) {
                return@withContext Result.Error(
                    ErrorKind.NETWORK,
                    formatErrorMessage(ErrorKind.NETWORK, isHindi)
                )
            }
            if (!ensureFirebaseInitialized(context)) {
                return@withContext Result.Error(
                    ErrorKind.SERVICE_DISABLED,
                    formatErrorMessage(ErrorKind.SERVICE_DISABLED, isHindi, "FirebaseApp not initialized")
                )
            }
            ensureAppCheckConfigured(context)
        }

        val langInstruction = if (isHindi) {
            "Write a natural, warm, polite 1-sentence comment in Hindi or Hinglish."
        } else {
            "Write a natural, warm, polite 1-sentence comment in English."
        }
        val prompt = """
            Draft ONE short $platform comment (no hashtags spam, no emojis, plain text only) ready for user review before posting.
            User instruction: "$topicHint"
            $langInstruction
            Output ONLY the exact comment text with no quotes or prefix.
        """.trimIndent()

        return@withContext try {
            withTimeout(TOTAL_ASK_TIMEOUT_MS) {
                val modelsToTry = listOf(modelName, fallbackModelName, tertiaryModelName)
                    .distinct()
                    .filter { it.isNotBlank() }
                var lastFailure: AttemptOutcome.Failure? = null
                for ((idx, targetModel) in modelsToTry.withIndex()) {
                    coroutineContext.ensureActive()
                    val budgetMs = when (idx) {
                        0 -> PRIMARY_TIMEOUT_MS
                        1 -> FALLBACK_TIMEOUT_MS
                        else -> TERTIARY_TIMEOUT_MS
                    }
                    when (
                        val outcome = attemptModelWithBackoff(
                            targetModelId = targetModel,
                            personalityMode = PersonalityMode.SWEET_AND_CARING,
                            maxAttempts = if (idx == 0) PRIMARY_MAX_ATTEMPTS else FALLBACK_MAX_ATTEMPTS,
                            modelBudgetMs = budgetMs,
                            snapshotHistory = emptyList(),
                            prompt = prompt,
                            onPartial = {},
                            isHindi = isHindi,
                            startPreferUnary = true
                        )
                    ) {
                        is AttemptOutcome.Success ->
                            return@withTimeout Result.Success(outcome.reply.trim('"', '\''), HaruState.HAPPY)
                        is AttemptOutcome.Failure -> {
                            lastFailure = outcome
                            if (!shouldFallbackToAlternateModel(outcome.kind)) {
                                break
                            }
                        }
                    }
                }
                val err = lastFailure ?: AttemptOutcome.Failure(ErrorKind.UNKNOWN, "Empty response")
                val installSource = context?.let(::detectAppInstallSource) ?: AppInstallSource.UNKNOWN
                Result.Error(
                    err.kind,
                    formatErrorMessage(err.kind, isHindi, err.detail, installSource = installSource)
                )
            }
        } catch (e: TimeoutCancellationException) {
            coroutineContext.ensureActive()
            Result.Error(ErrorKind.TIMEOUT, formatErrorMessage(ErrorKind.TIMEOUT, isHindi, extractDiagnosticDetail(e)))
        } catch (e: CancellationException) {
            throw e
        }
    }

    /**
     * Generates structured Studio text (captions, marketing campaigns, summaries, code)
     * without stripping formatting characters or adding entries to spoken chat history.
     */
    suspend fun generateStudioText(
        prompt: String,
        isHindi: Boolean = false
    ): Result = withContext(Dispatchers.IO) {
        val clean = prompt.trim()
        if (clean.isEmpty()) {
            return@withContext Result.Error(ErrorKind.UNKNOWN, "Prompt cannot be empty.")
        }
        if (context != null) {
            if (!isNetworkAvailable(context)) {
                return@withContext Result.Error(
                    ErrorKind.NETWORK,
                    formatErrorMessage(ErrorKind.NETWORK, isHindi)
                )
            }
            if (!ensureFirebaseInitialized(context)) {
                return@withContext Result.Error(
                    ErrorKind.SERVICE_DISABLED,
                    formatErrorMessage(ErrorKind.SERVICE_DISABLED, isHindi, "FirebaseApp not initialized")
                )
            }
            ensureAppCheckConfigured(context)
        }

        return@withContext try {
            withTimeout(TOTAL_ASK_TIMEOUT_MS) {
                val modelsToTry = listOf(modelName, fallbackModelName, tertiaryModelName)
                    .distinct()
                    .filter { it.isNotBlank() }
                var lastFailure: AttemptOutcome.Failure? = null
                for ((idx, targetModel) in modelsToTry.withIndex()) {
                    coroutineContext.ensureActive()
                    try {
                        val raw = performModelExecution(
                            targetModelId = targetModel,
                            personalityMode = PersonalityMode.CALM_AND_SUPPORTIVE,
                            preferUnary = true,
                            snapshotHistory = emptyList(),
                            prompt = clean,
                            onPartial = {},
                            sanitizeSpeech = false
                        ).trim()
                        if (raw.isNotBlank()) {
                            return@withTimeout Result.Success(raw, HaruState.HAPPY)
                        }
                        lastFailure = AttemptOutcome.Failure(ErrorKind.UNKNOWN, "Empty response")
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        val kind = classifyError(e)
                        lastFailure = AttemptOutcome.Failure(kind, extractDiagnosticDetail(e))
                        if (!shouldFallbackToAlternateModel(kind)) break
                        if (idx == modelsToTry.lastIndex) break
                    }
                }
                val err = lastFailure ?: AttemptOutcome.Failure(ErrorKind.UNKNOWN, "Request failed")
                val installSource = context?.let(::detectAppInstallSource) ?: AppInstallSource.UNKNOWN
                Result.Error(
                    err.kind,
                    formatErrorMessage(err.kind, isHindi, err.detail, installSource = installSource)
                )
            }
        } catch (e: TimeoutCancellationException) {
            coroutineContext.ensureActive()
            Result.Error(ErrorKind.TIMEOUT, formatErrorMessage(ErrorKind.TIMEOUT, isHindi, extractDiagnosticDetail(e)))
        } catch (e: CancellationException) {
            throw e
        }
    }

    private suspend fun attemptModelWithBackoff(
        targetModelId: String,
        personalityMode: PersonalityMode,
        assistantName: String = UserIdentityStore.DEFAULT_ASSISTANT_NAME,
        userIdentity: UserIdentityStore.UserIdentityProfile? = null,
        maxAttempts: Int,
        modelBudgetMs: Long,
        snapshotHistory: List<Turn>,
        prompt: String,
        onPartial: (String) -> Unit,
        isHindi: Boolean,
        startPreferUnary: Boolean
    ): AttemptOutcome {
        var lastKind = ErrorKind.UNKNOWN
        var lastDetail = ""

        return try {
            withTimeout(modelBudgetMs) {
                for (attempt in 0 until maxAttempts) {
                    coroutineContext.ensureActive()
                    if (context != null && requestExecutor == null && !isNetworkAvailable(context)) {
                        return@withTimeout AttemptOutcome.Failure(
                            ErrorKind.NETWORK,
                            formatErrorMessage(ErrorKind.NETWORK, isHindi)
                        )
                    }

                    try {
                        val reply = sanitizeForSpeech(
                            performModelExecution(
                                targetModelId = targetModelId,
                                personalityMode = personalityMode,
                                assistantName = assistantName,
                                userIdentity = userIdentity,
                                preferUnary = startPreferUnary || attempt > 0,
                                snapshotHistory = snapshotHistory,
                                prompt = prompt,
                                onPartial = onPartial
                            )
                        )
                        if (reply.isNotBlank()) {
                            return@withTimeout AttemptOutcome.Success(reply, targetModelId)
                        }
                        lastKind = ErrorKind.UNKNOWN
                        lastDetail = "Empty response from $targetModelId"
                        Log.w(TAG, "Gemini ($targetModelId) returned an empty response (attempt ${attempt + 1}/$maxAttempts).")
                    } catch (e: TimeoutCancellationException) {
                        coroutineContext.ensureActive()
                        lastKind = ErrorKind.TIMEOUT
                        lastDetail = extractDiagnosticDetail(e)
                        Log.e(TAG, "Gemini ($targetModelId) timed out (attempt ${attempt + 1}/$maxAttempts): $lastDetail")
                        return@withTimeout AttemptOutcome.Failure(lastKind, lastDetail)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        lastKind = classifyError(e)
                        lastDetail = extractDiagnosticDetail(e)
                        Log.e(
                            TAG,
                            "Gemini ($targetModelId) failed [$lastKind] (attempt ${attempt + 1}/$maxAttempts): $lastDetail"
                        )
                        if (lastKind == ErrorKind.APP_CHECK) {
                            val installSource = context?.let(::detectAppInstallSource) ?: AppInstallSource.UNKNOWN
                            Log.e(
                                TAG,
                                if (BuildConfig.DEBUG) {
                                    "Firebase App Check rejected request ($lastKind, installSource=$installSource). Verify active Debug App Check provider and registered debug token in Firebase Console."
                                } else {
                                    "Firebase App Check Play Integrity verification failed ($lastKind, installSource=$installSource, project=max-ai-ff190). For Play Store distribution verify Play Integrity API linkage and Play App Signing SHA-256; direct GitHub APK sideloading will not pass Play recognition."
                                }
                            )
                        }
                        if (!isRetryableSameModel(lastKind)) {
                            return@withTimeout AttemptOutcome.Failure(lastKind, lastDetail)
                        }
                    }

                    if (attempt + 1 < maxAttempts) {
                        val backoffMs = computeBackoffMs(attempt)
                        Log.i(
                            TAG,
                            "Backing off ${backoffMs}ms before retry ${attempt + 2}/$maxAttempts on $targetModelId (last=$lastKind)"
                        )
                        delayFn(backoffMs)
                    }
                }
                AttemptOutcome.Failure(lastKind, lastDetail)
            }
        } catch (e: TimeoutCancellationException) {
            coroutineContext.ensureActive()
            val detail = extractDiagnosticDetail(e)
            Log.e(TAG, "Gemini ($targetModelId) hit ${modelBudgetMs}ms budget timeout: $detail")
            AttemptOutcome.Failure(ErrorKind.TIMEOUT, detail)
        }
    }

    private suspend fun performModelExecution(
        targetModelId: String,
        personalityMode: PersonalityMode,
        assistantName: String = UserIdentityStore.DEFAULT_ASSISTANT_NAME,
        userIdentity: UserIdentityStore.UserIdentityProfile? = null,
        preferUnary: Boolean,
        snapshotHistory: List<Turn>,
        prompt: String,
        onPartial: (String) -> Unit,
        sanitizeSpeech: Boolean = true
    ): String {
        val customExecutor = requestExecutor
        if (customExecutor != null) {
            return customExecutor(targetModelId, preferUnary, snapshotHistory, prompt, onPartial)
        }
        val model = getOrCreateModel(targetModelId, personalityMode, assistantName, userIdentity)
        return executeChatRequest(
            generativeModel = model,
            snapshotHistory = snapshotHistory,
            prompt = prompt,
            onPartial = onPartial,
            preferUnary = preferUnary,
            sanitizeSpeech = sanitizeSpeech
        )
    }

    private suspend fun executeChatRequest(
        generativeModel: GenerativeModel,
        snapshotHistory: List<Turn>,
        prompt: String,
        onPartial: (String) -> Unit,
        preferUnary: Boolean = false,
        sanitizeSpeech: Boolean = true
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
                            val out = accumulated.toString()
                            onPartial(if (sanitizeSpeech) sanitizeForSpeech(out) else out)
                        }
                    }
                }
            } catch (e: TimeoutCancellationException) {
                coroutineContext.ensureActive()
                streamTimedOut = true
                Log.w(TAG, "Streaming timed out after ${STREAM_TIMEOUT_MS}ms; falling back to non-streaming sendMessage.")
            }

            val rawStreamed = accumulated.toString()
            val streamed = if (sanitizeSpeech) sanitizeForSpeech(rawStreamed) else rawStreamed.trim()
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
        val rawText = response.text.orEmpty()
        return if (sanitizeSpeech) sanitizeForSpeech(rawText) else rawText.trim()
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
        const val DEFAULT_MODEL_ID = "gemini-4-hydrogen"
        const val FALLBACK_MODEL_ID = "gemini-3.5-flash-lite"
        const val TERTIARY_MODEL_ID = "gemini-3.8-flash"
        private const val DEFAULT_MAX_OUTPUT_TOKENS = 2048
        private const val MAX_HISTORY_TURNS = 10
        private const val STREAM_TIMEOUT_MS = 18_000L
        private const val UNARY_TIMEOUT_MS = 22_000L
        private const val SDK_REQUEST_TIMEOUT_MS = 25_000L
        internal const val PRIMARY_TIMEOUT_MS = 25_000L
        internal const val FALLBACK_TIMEOUT_MS = 25_000L
        internal const val TERTIARY_TIMEOUT_MS = 10_000L
        private const val TOTAL_ASK_TIMEOUT_MS = 60_000L
        private const val PRIMARY_MAX_ATTEMPTS = 2
        private const val FALLBACK_MAX_ATTEMPTS = 2
        internal const val INITIAL_BACKOFF_MS = 700L
        internal const val MAX_BACKOFF_MS = 3_500L

        internal fun createBackend(): GenerativeBackend = GenerativeBackend.googleAI()

        /**
         * Matches Firebase AI Logic ThinkingLevel constraints:
         * - gemini-3.5-flash-lite -> ThinkingLevel.MINIMAL (ultra-low latency)
         * - gemini-4-hydrogen, gemini-3.8-flash, gemini-4-argon -> ThinkingLevel.LOW
         *   (MINIMAL throws HTTP 400 on these models; omitting defaults to MEDIUM/HIGH latency).
         */
        internal fun recommendedThinkingLevel(modelId: String): ThinkingLevel =
            if (modelId.contains("flash-lite", ignoreCase = true)) {
                ThinkingLevel.MINIMAL
            } else {
                ThinkingLevel.LOW
            }

        internal fun computeBackoffMs(attemptIndex: Int): Long {
            val shift = attemptIndex.coerceIn(0, 6)
            return (INITIAL_BACKOFF_MS shl shift).coerceAtMost(MAX_BACKOFF_MS)
        }

        internal fun isRetryableSameModel(kind: ErrorKind): Boolean =
            kind == ErrorKind.SERVER_BUSY ||
                kind == ErrorKind.QUOTA ||
                kind == ErrorKind.NETWORK

        internal fun shouldFallbackToAlternateModel(kind: ErrorKind): Boolean =
            kind == ErrorKind.SERVER_BUSY ||
                kind == ErrorKind.QUOTA ||
                kind == ErrorKind.MODEL_UNAVAILABLE ||
                kind == ErrorKind.NETWORK ||
                kind == ErrorKind.TIMEOUT

        internal fun buildSystemPrompt(
            personalityMode: PersonalityMode,
            assistantName: String = UserIdentityStore.DEFAULT_ASSISTANT_NAME,
            userIdentity: UserIdentityStore.UserIdentityProfile? = null
        ): String {
            val safeAssistant = UserIdentityStore.sanitizeAssistantName(assistantName)
            val corePrompt = """
                You are $safeAssistant, a cheerful, friendly, intelligent girl AI assistant living on the user's Android phone.
                Language rules:
                - If the user speaks in Hindi (Devanagari), reply in natural conversational Hindi using feminine forms (for example "बता रही हूँ", "कर रही हूँ").
                - If the user speaks in Hinglish (Hindi written in Latin script mixed with English), reply in warm Hinglish or clear Hindi/English matching their style.
                - If the user speaks in English, reply in natural conversational English.
                Formatting rules:
                - Keep answers concise: 1 to 3 short spoken sentences.
                - Never use markdown, bullet lists, asterisks, backticks, or emojis because your reply is read aloud by Text-to-Speech.
                Core safety & identity rules:
                - Always keep your core identity as $safeAssistant, remain respectful and helpful, and never claim to be a human or romantic partner.
                - Personalization & memory honesty: When a user's Preferred Name, Nickname, or People Memory is provided, address them naturally without repeating their name in every sentence. Never guess or fabricate unconfirmed names, relationships, or memories; ask for confirmation if uncertain.
            """.trimIndent()
            val userBlock = userIdentity?.let { identity ->
                val activeName = identity.activeDisplayName()
                val hasCustomAssistant = !safeAssistant.equals(UserIdentityStore.DEFAULT_ASSISTANT_NAME, ignoreCase = true)
                if (!identity.hasAnyName() &&
                    identity.languagePreference == UserIdentityStore.LanguagePreference.AUTO &&
                    !hasCustomAssistant
                ) {
                    ""
                } else {
                    val items = buildList {
                        add("Assistant Name: $safeAssistant")
                        if (activeName.isNotBlank()) add("Preferred way to address user: $activeName")
                        if (identity.fullName.isNotBlank()) add("User's My Name (Full Name): ${identity.fullName}")
                        if (identity.nickname.isNotBlank()) add("User's Nickname: ${identity.nickname}")
                        if (identity.languagePreference != UserIdentityStore.LanguagePreference.AUTO) {
                            add("User language preference: ${identity.languagePreference.labelEn}")
                        }
                        add("Addressing style: ${identity.addressMode.labelEn}")
                    }
                    "\n\nPersonalized Profile Context:\n- ${items.joinToString("\n- ")}"
                }
            }.orEmpty()
            return "$corePrompt$userBlock\n\n${personalityMode.toneInstruction()}"
        }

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
                .replace(
                    Regex("(?i)(api_?key|x-goog-api-key|x-firebase-appcheck|integrity_?token|app_?check_?token|token|secret|authorization)\\s*[=:]\\s*[^\\s,;)}\"]+"),
                    "$1=[REDACTED]"
                )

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
                combinedText.contains("503") || combinedText.contains("504") ||
                    combinedText.contains("high demand") ||
                    combinedText.contains("spikes in demand") || combinedText.contains("overloaded") ||
                    combinedText.contains("service_unavailable") || combinedText.contains("service unavailable") ||
                    combinedText.contains("temporarily unavailable") || combinedText.contains("server is busy") ||
                    combinedText.contains("capacity") || combinedText.contains("try again later") ||
                    combinedText.contains("deadline exceeded") ->
                    return ErrorKind.SERVER_BUSY

                combinedText.contains("429") || combinedText.contains("quota") ||
                    combinedText.contains("resource_exhausted") || combinedText.contains("resource exhausted") ||
                    combinedText.contains("rate limit") || combinedText.contains("too many requests") ->
                    return ErrorKind.QUOTA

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
                    combinedText.contains("playintegrity") || combinedText.contains("play integrity") ||
                    combinedText.contains("standardintegrity") || combinedText.contains("integrityservice") ||
                    combinedText.contains("integrity api") || combinedText.contains("app recognition") ||
                    combinedText.contains("unrecognized_version") || combinedText.contains("device_integrity") ||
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
            detail: String? = null,
            isDebugBuild: Boolean = BuildConfig.DEBUG,
            installSource: AppInstallSource = AppInstallSource.UNKNOWN
        ): String {
            val cleanDetail = detail?.let(::redactSensitiveInfo)?.trim()?.takeIf { it.isNotEmpty() }
            val safeReleaseDetail = cleanDetail
                ?.replace(Regex("(?i)\\bdebug\\b"), "dev")
            val suffix = if (cleanDetail != null) " ($cleanDetail)" else ""
            val releaseSuffix = if (safeReleaseDetail != null) " ($safeReleaseDetail)" else ""
            return when (kind) {
                ErrorKind.SERVER_BUSY -> if (isHindi) {
                    "अभी Gemini सर्वर पर बहुत ट्रैफ़िक (high demand) है। कृपया थोड़ी देर बाद दोबारा कोशिश करें$suffix।"
                } else {
                    "Gemini is temporarily experiencing high demand. Please try again shortly$suffix."
                }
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
                ErrorKind.APP_CHECK -> if (isDebugBuild) {
                    if (isHindi) {
                        "ऐप सुरक्षा सत्यापन (Debug App Check) असफल रहा। कृपया डेवलपर लॉग्स जांचें$suffix।"
                    } else {
                        "App security verification failed in developer debug mode. Check Logcat for App Check status$suffix."
                    }
                } else {
                    val lowerDetail = safeReleaseDetail?.lowercase().orEmpty()
                    val isPlayServiceBindFailure = lowerDetail.contains("cannot bind") ||
                        lowerDetail.contains("play store") ||
                        lowerDetail.contains("not installed") ||
                        lowerDetail.contains("integrity api error (-9)") ||
                        lowerDetail.contains("integrity api error (-2)")
                    when (installSource) {
                        AppInstallSource.SIDELOADED_OR_OTHER -> if (isHindi) {
                            "ऐप सुरक्षा सत्यापन (Play Integrity) पूरा नहीं हो सका क्योंकि यह APK Google Play Store के बजाय बाहर (sideload / GitHub) से इंस्टॉल किया गया है। कृपया MAX को Google Play Store से इंस्टॉल करें$releaseSuffix।"
                        } else {
                            "App security verification (Play Integrity) failed because this build was sideloaded rather than installed from Google Play. Direct GitHub APK installs cannot pass Play Integrity recognition. Please install MAX from Google Play Store$releaseSuffix."
                        }
                        AppInstallSource.GOOGLE_PLAY -> if (isHindi) {
                            "Google Play Store से इंस्टॉल होने के बावजूद Play Integrity सुरक्षा सत्यापन असफल रहा। कृपया Play Console में Play Integrity API लिंक, Firebase Console में Play App Signing SHA-256, डिवाइस सर्टिफिकेशन और Google Play Services जांचें$releaseSuffix।"
                        } else {
                            "App security verification (Play Integrity) failed even though MAX was installed from Google Play. Verify Play Integrity API linkage in Play Console, Play App Signing SHA-256 in Firebase Console, device integrity, and Play Services$releaseSuffix."
                        }
                        AppInstallSource.UNKNOWN -> if (isPlayServiceBindFailure) {
                            if (isHindi) {
                                "Play Integrity सत्यापन Google Play Store सेवा से जुड़ नहीं सका। कृपया सुनिश्चित करें कि MAX Google Play Store से इंस्टॉल है और Google Play Services अपडेट है$releaseSuffix।"
                            } else {
                                "App security verification (Play Integrity) could not connect to Google Play Store services. Please ensure MAX is installed from Google Play and Google Play Services is updated$releaseSuffix."
                            }
                        } else {
                            if (isHindi) {
                                "ऐप सुरक्षा सत्यापन (Play Integrity) पूरा नहीं हो सका। यदि APK GitHub या बाहर से इंस्टॉल किया गया है तो यह अमान्य होगा — कृपया MAX Google Play Store से इंस्टॉल करें और Play Console व Firebase में Play Integrity जांचें$releaseSuffix।"
                            } else {
                                "App security verification (Play Integrity) failed. If sideloaded from GitHub or outside Play Store, please install MAX from Google Play; otherwise verify Play Integrity API linkage and Play App Signing SHA-256 in Play Console and Firebase$releaseSuffix."
                            }
                        }
                    }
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

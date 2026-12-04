package com.max.assistant

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.core.content.ContextCompat

/**
 * Hindi, English, and Hinglish speech recognition wrapper across Android 8–16.
 * Prevents duplicate recognizer sessions, ignores stale binder callbacks, recovers
 * partial transcripts reliably, distinguishes error classes cleanly, and includes a
 * hang watchdog so background Always-Listen never silently stalls.
 *
 * Call public methods on the MAIN thread.
 */
class SpeechListener(
    initialContext: Context,
    private val onPartial: (String) -> Unit = {},
    private val onFinal: (String) -> Unit,
    private val onStatus: (String) -> Unit = {},
    private val onErrorInfo: (SpeechErrorInfo) -> Unit = {}
) {
    data class SpeechErrorInfo(
        val code: Int,
        val message: String,
        val isRetryable: Boolean,
        val isPermissionError: Boolean = false,
        val isSilenceTimeout: Boolean = false,
        val isNetworkError: Boolean = false,
        val isServiceUnavailable: Boolean = false,
        val suggestedBackoffMs: Long = 1000L
    )

    private var boundContext: Context = initialContext
    private var recognizer: SpeechRecognizer? = null
    private var isListeningActive = false
    private var lastPartialText: String? = null
    private var speechStarted = false
    private var activeSessionId: Long = 0L
    private var needsRecreate: Boolean = true

    private val mainHandler = Handler(Looper.getMainLooper())
    private var watchdogRunnable: Runnable? = null
    internal var currentListenerForTesting: RecognitionListener? = null
        private set

    /** "hi-IN" = Hindi + Hinglish. "en-IN" = Indian/General English. */
    var language: String = "hi-IN"
        private set

    fun toggleLanguage() {
        language = if (language == "hi-IN") "en-IN" else "hi-IN"
    }

    fun isHindiSelected(): Boolean = language.startsWith("hi")

    fun isCurrentlyListening(): Boolean = isListeningActive

    /**
     * Binds SpeechRecognizer creation to the active microphone Foreground Service Context
     * when background listening is running, or back to ApplicationContext when stopped.
     */
    fun updateContext(newContext: Context, restartIfActive: Boolean = true) {
        if (boundContext === newContext) return
        val wasListening = isListeningActive
        boundContext = newContext
        if (wasListening) {
            stop()
        } else {
            destroyRecognizer()
            needsRecreate = true
        }
        if (wasListening && restartIfActive) {
            start(forceRestart = true)
        }
    }

    fun start(forceRestart: Boolean = false) {
        val ctx = boundContext
        val hasMicPermission = ContextCompat.checkSelfPermission(
            ctx,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasMicPermission) {
            stop()
            val info = mapSpeechError(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS, isHindiSelected())
            onStatus("error:permission")
            onErrorInfo(info)
            return
        }

        val networkRecognitionAvailable = SpeechRecognizer.isRecognitionAvailable(ctx)
        val onDeviceRecognitionAvailable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx)
        val isRobolectric = Build.FINGERPRINT.equals("robolectric", ignoreCase = true)

        if (!networkRecognitionAvailable && !onDeviceRecognitionAvailable && !isRobolectric) {
            stop()
            val info = SpeechErrorInfo(
                code = -1,
                message = if (isHindiSelected()) {
                    "इस डिवाइस पर वॉइस पहचान सेवा उपलब्ध नहीं है।"
                } else {
                    "Speech recognition service is not available on this device."
                },
                isRetryable = false,
                isServiceUnavailable = true
            )
            onStatus("error:unavailable")
            onErrorInfo(info)
            return
        }

        if (isListeningActive && !forceRestart) {
            return
        }

        if (isListeningActive) {
            cancelCurrentSession()
        }

        val sessionId = ++activeSessionId
        isListeningActive = true
        lastPartialText = null
        speechStarted = false

        val r = if (recognizer != null && !needsRecreate) {
            recognizer!!.also { existing ->
                val listener = createListenerForSession(sessionId)
                currentListenerForTesting = listener
                existing.setRecognitionListener(listener)
            }
        } else {
            destroyRecognizer()
            needsRecreate = false
            try {
                val created = if (!networkRecognitionAvailable && onDeviceRecognitionAvailable &&
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                ) {
                    SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx)
                } else {
                    SpeechRecognizer.createSpeechRecognizer(ctx)
                }
                created.also {
                    val listener = createListenerForSession(sessionId)
                    currentListenerForTesting = listener
                    it.setRecognitionListener(listener)
                    recognizer = it
                }
            } catch (e: Exception) {
                Log.w(TAG, "createSpeechRecognizer failed: ${e.message}")
                isListeningActive = false
                needsRecreate = true
                val info = mapSpeechError(SpeechRecognizer.ERROR_CLIENT, isHindiSelected())
                onStatus("error:client")
                onErrorInfo(info)
                return
            }
        }

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, language)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, ctx.packageName)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, false)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 1500L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1600L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2200L)
        }

        armWatchdog(sessionId, SESSION_WATCHDOG_MS)
        try {
            r.startListening(intent)
        } catch (se: SecurityException) {
            Log.e(TAG, "startListening SecurityException: ${se.message}")
            cancelWatchdog()
            isListeningActive = false
            destroyRecognizer()
            val info = mapSpeechError(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS, isHindiSelected())
            onStatus("error:permission")
            onErrorInfo(info)
        } catch (e: Exception) {
            Log.w(TAG, "startListening failed: ${e.message}")
            cancelWatchdog()
            isListeningActive = false
            destroyRecognizer()
            val info = mapSpeechError(SpeechRecognizer.ERROR_CLIENT, isHindiSelected())
            onStatus("error:client")
            onErrorInfo(info)
        }
    }

    fun stop() {
        activeSessionId++
        cancelWatchdog()
        isListeningActive = false
        lastPartialText = null
        speechStarted = false
        destroyRecognizer()
    }

    private fun cancelCurrentSession() {
        activeSessionId++
        cancelWatchdog()
        isListeningActive = false
        lastPartialText = null
        speechStarted = false
        try {
            recognizer?.cancel()
        } catch (_: Exception) {
            needsRecreate = true
        }
    }

    private fun destroyRecognizer() {
        needsRecreate = true
        try {
            recognizer?.cancel()
        } catch (_: Exception) {
        }
        try {
            recognizer?.destroy()
        } catch (_: Exception) {
        }
        recognizer = null
    }

    private fun armWatchdog(sessionId: Long, delayMs: Long) {
        cancelWatchdog()
        val task = Runnable {
            if (!isListeningActive || sessionId != activeSessionId) return@Runnable
            Log.w(TAG, "SpeechRecognizer watchdog timed out after ${delayMs}ms (speechStarted=$speechStarted); resetting.")
            val recovered = recoverPartialTranscript()
            isListeningActive = false
            destroyRecognizer()
            if (recovered != null) {
                onFinal(recovered)
            } else {
                val syntheticCode = if (speechStarted) {
                    SpeechRecognizer.ERROR_NO_MATCH
                } else {
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                }
                val info = mapSpeechError(syntheticCode, isHindiSelected())
                onStatus("error:watchdog")
                onErrorInfo(info)
            }
        }
        watchdogRunnable = task
        mainHandler.postDelayed(task, delayMs)
    }

    private fun cancelWatchdog() {
        watchdogRunnable?.let { mainHandler.removeCallbacks(it) }
        watchdogRunnable = null
    }

    private fun recoverPartialTranscript(): String? {
        val candidate = lastPartialText?.trim()
        lastPartialText = null
        return candidate?.takeIf { it.length >= 2 }
    }

    private fun createListenerForSession(expectedSessionId: Long): RecognitionListener {
        return object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                if (!isListeningActive || expectedSessionId != activeSessionId) return
                onStatus("listening")
            }

            override fun onBeginningOfSpeech() {
                if (!isListeningActive || expectedSessionId != activeSessionId) return
                speechStarted = true
                armWatchdog(expectedSessionId, ACTIVE_SPEECH_WATCHDOG_MS)
                onStatus("hearing")
            }

            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}

            override fun onEndOfSpeech() {
                if (!isListeningActive || expectedSessionId != activeSessionId) return
                armWatchdog(expectedSessionId, POST_END_WATCHDOG_MS)
                onStatus("processing")
            }

            override fun onEvent(eventType: Int, params: Bundle?) {}

            override fun onError(error: Int) {
                if (!isListeningActive || expectedSessionId != activeSessionId) return
                cancelWatchdog()
                isListeningActive = false

                val recovered = if (
                    error == SpeechRecognizer.ERROR_NO_MATCH ||
                    error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                ) {
                    recoverPartialTranscript()
                } else {
                    lastPartialText = null
                    null
                }
                if (recovered != null) {
                    onFinal(recovered)
                    return
                }

                // Tear down binder on hard/busy/server errors so the next attempt uses a fresh client
                if (error == SpeechRecognizer.ERROR_CLIENT ||
                    error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY ||
                    error == SpeechRecognizer.ERROR_AUDIO ||
                    error == ERROR_SERVER_DISCONNECTED_COMPAT
                ) {
                    destroyRecognizer()
                }

                val info = mapSpeechError(error, isHindiSelected())
                onStatus("error:$error")
                onErrorInfo(info)
            }

            override fun onPartialResults(partialResults: Bundle?) {
                if (!isListeningActive || expectedSessionId != activeSessionId) return
                selectBestHypothesis(partialResults)?.let { partial ->
                    lastPartialText = partial
                    onPartial(partial)
                }
            }

            override fun onResults(results: Bundle?) {
                if (!isListeningActive || expectedSessionId != activeSessionId) return
                cancelWatchdog()
                isListeningActive = false
                val resultText = selectBestHypothesis(results) ?: recoverPartialTranscript()
                lastPartialText = null
                if (resultText != null) {
                    onFinal(resultText)
                } else {
                    val info = mapSpeechError(SpeechRecognizer.ERROR_NO_MATCH, isHindiSelected())
                    onStatus("error:empty")
                    onErrorInfo(info)
                }
            }
        }
    }

    companion object {
        private const val TAG = "SpeechListener"
        private const val SESSION_WATCHDOG_MS = 22_000L
        private const val ACTIVE_SPEECH_WATCHDOG_MS = 25_000L
        private const val POST_END_WATCHDOG_MS = 8_000L

        // API 31+ / 33+ SpeechRecognizer error constants referenced safely on all API 26–36 levels
        internal const val ERROR_TOO_MANY_REQUESTS_COMPAT = 10
        internal const val ERROR_SERVER_DISCONNECTED_COMPAT = 11
        internal const val ERROR_LANGUAGE_NOT_SUPPORTED_COMPAT = 12
        internal const val ERROR_LANGUAGE_UNAVAILABLE_COMPAT = 13

        internal fun selectBestHypothesis(b: Bundle?): String? {
            val candidates = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.mapNotNull { it?.trim()?.takeIf { s -> s.isNotBlank() } }
                .orEmpty()
            if (candidates.isEmpty()) return null
            // Prefer wake-word variant if a secondary n-best match caught "MAX"/"मैक्स"
            val wakePreferred = candidates.firstOrNull { cand ->
                val lower = cand.lowercase()
                lower.contains(" max") || lower.startsWith("max ") ||
                    lower == "max" || cand.contains("मैक्स") || cand.contains("मेक्स")
            }
            return wakePreferred ?: candidates.first()
        }

        fun mapSpeechError(errorCode: Int, isHindi: Boolean): SpeechErrorInfo = when (errorCode) {
            SpeechRecognizer.ERROR_NO_MATCH -> SpeechErrorInfo(
                code = errorCode,
                message = if (isHindi) "आवाज़ साफ समझ नहीं आई। दोबारा बोलिए।"
                else "Didn't catch that clearly. Please try speaking again.",
                isRetryable = true,
                isSilenceTimeout = true,
                suggestedBackoffMs = 550L
            )
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> SpeechErrorInfo(
                code = errorCode,
                message = if (isHindi) "कोई आवाज़ नहीं सुनाई दी।"
                else "No speech detected. Please speak again.",
                isRetryable = true,
                isSilenceTimeout = true,
                suggestedBackoffMs = 550L
            )
            SpeechRecognizer.ERROR_AUDIO -> SpeechErrorInfo(
                code = errorCode,
                message = if (isHindi) "माइक्रोफ़ोन ऑडियो किसी दूसरे ऐप द्वारा उपयोग में है या रिकॉर्ड नहीं हो सका।"
                else "Microphone audio is busy or unavailable right now.",
                isRetryable = true,
                suggestedBackoffMs = 2000L
            )
            SpeechRecognizer.ERROR_NETWORK,
            SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> SpeechErrorInfo(
                code = errorCode,
                message = if (isHindi) "वॉइस पहचान के लिए इंटरनेट कनेक्शन की आवश्यकता है।"
                else "Internet connection issue during speech recognition.",
                isRetryable = true,
                isNetworkError = true,
                suggestedBackoffMs = 3000L
            )
            SpeechRecognizer.ERROR_SERVER,
            ERROR_SERVER_DISCONNECTED_COMPAT -> SpeechErrorInfo(
                code = errorCode,
                message = if (isHindi) "वॉइस सेवा का कनेक्शन अस्थायी रूप से टूट गया, दोबारा जोड़ रही हूँ।"
                else "Speech service disconnected temporarily; reconnecting.",
                isRetryable = true,
                isNetworkError = true,
                suggestedBackoffMs = 2000L
            )
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> SpeechErrorInfo(
                code = errorCode,
                message = if (isHindi) "माइक्रोफ़ोन की अनुमति आवश्यक है।"
                else "Microphone permission is required.",
                isRetryable = false,
                isPermissionError = true,
                suggestedBackoffMs = 0L
            )
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> SpeechErrorInfo(
                code = errorCode,
                message = if (isHindi) "माइक्रोफ़ोन पहचान सेवा व्यस्त है, फिर कोशिश कर रही हूँ।"
                else "Speech recognizer is busy; retrying shortly.",
                isRetryable = true,
                suggestedBackoffMs = 1500L
            )
            ERROR_TOO_MANY_REQUESTS_COMPAT -> SpeechErrorInfo(
                code = errorCode,
                message = if (isHindi) "वॉइस सेवा पर ज़्यादा अनुरोध हो गए, कुछ सेकंड रुककर फिर सुन रही हूँ।"
                else "Speech service rate-limited; cooling down briefly before resuming.",
                isRetryable = true,
                suggestedBackoffMs = 8000L
            )
            ERROR_LANGUAGE_NOT_SUPPORTED_COMPAT,
            ERROR_LANGUAGE_UNAVAILABLE_COMPAT -> SpeechErrorInfo(
                code = errorCode,
                message = if (isHindi) "चयनित भाषा पैक उपलब्ध नहीं है।"
                else "Selected speech recognition language pack is unavailable.",
                isRetryable = false,
                isServiceUnavailable = true,
                suggestedBackoffMs = 0L
            )
            else -> SpeechErrorInfo(
                code = errorCode,
                message = if (isHindi) "वॉइस सुनने में दिक्कत आई ($errorCode)। कृपया दोबारा कोशिश करें।"
                else "Voice recognition error ($errorCode). Please try again.",
                isRetryable = true,
                suggestedBackoffMs = 1500L
            )
        }
    }
}

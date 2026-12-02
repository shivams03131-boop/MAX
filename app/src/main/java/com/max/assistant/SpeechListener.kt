package com.max.assistant

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.content.ContextCompat

/**
 * Hindi, English, and Hinglish speech recognition wrapper.
 * Call every method on the MAIN thread.
 */
class SpeechListener(
    private val context: Context,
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
        val isSilenceTimeout: Boolean = false
    )

    private var recognizer: SpeechRecognizer? = null
    private var isListeningActive = false
    private var lastPartialText: String? = null
    private var speechStarted = false

    /** "hi-IN" = Hindi + Hinglish. "en-IN" = Indian/General English. */
    var language: String = "hi-IN"
        private set

    fun toggleLanguage() {
        language = if (language == "hi-IN") "en-IN" else "hi-IN"
    }

    fun isHindiSelected(): Boolean = language.startsWith("hi")

    fun start() {
        val hasMicPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasMicPermission) {
            val info = mapSpeechError(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS, isHindiSelected())
            onStatus("error:permission")
            onErrorInfo(info)
            return
        }

        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            val info = SpeechErrorInfo(
                code = -1,
                message = if (isHindiSelected()) {
                    "इस डिवाइस पर वॉइस पहचान सेवा उपलब्ध नहीं है।"
                } else {
                    "Speech recognition service is not available on this device."
                },
                isRetryable = false
            )
            onStatus("error:unavailable")
            onErrorInfo(info)
            return
        }
        stop()
        isListeningActive = true
        lastPartialText = null
        speechStarted = false
        recognizer = try {
            SpeechRecognizer.createSpeechRecognizer(context)
        } catch (_: Exception) {
            isListeningActive = false
            val info = mapSpeechError(SpeechRecognizer.ERROR_CLIENT, isHindiSelected())
            onStatus("error:client")
            onErrorInfo(info)
            return
        }.also { r ->
            r.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) = onStatus("listening")
                override fun onBeginningOfSpeech() {
                    speechStarted = true
                    onStatus("hearing")
                }
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() = onStatus("processing")
                override fun onEvent(eventType: Int, params: Bundle?) {}

                override fun onError(error: Int) {
                    isListeningActive = false
                    val recovered = lastPartialText?.takeIf {
                        speechStarted &&
                            it.length >= 2 &&
                            (error == SpeechRecognizer.ERROR_NO_MATCH ||
                                error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
                    }
                    lastPartialText = null
                    if (recovered != null) {
                        onFinal(recovered)
                        return
                    }
                    val info = mapSpeechError(error, isHindiSelected())
                    onStatus("error:$error")
                    onErrorInfo(info)
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    first(partialResults)?.let { partial ->
                        lastPartialText = partial
                        onPartial(partial)
                    }
                }

                override fun onResults(results: Bundle?) {
                    isListeningActive = false
                    val resultText = first(results) ?: lastPartialText?.takeIf { speechStarted && it.length >= 2 }
                    lastPartialText = null
                    if (resultText != null) {
                        onFinal(resultText)
                    } else {
                        val info = mapSpeechError(SpeechRecognizer.ERROR_NO_MATCH, isHindiSelected())
                        onStatus("error:empty")
                        onErrorInfo(info)
                    }
                }
            })
        }

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, language)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, false)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1200L)
        }
        try {
            recognizer?.startListening(intent)
        } catch (_: SecurityException) {
            isListeningActive = false
            val info = mapSpeechError(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS, isHindiSelected())
            onStatus("error:permission")
            onErrorInfo(info)
        } catch (_: Exception) {
            isListeningActive = false
            val info = mapSpeechError(SpeechRecognizer.ERROR_CLIENT, isHindiSelected())
            onStatus("error:client")
            onErrorInfo(info)
        }
    }

    fun stop() {
        isListeningActive = false
        lastPartialText = null
        speechStarted = false
        try {
            recognizer?.cancel()
            recognizer?.destroy()
        } catch (_: Exception) {
        }
        recognizer = null
    }

    private fun first(b: Bundle?): String? =
        b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            ?.firstOrNull { it.isNotBlank() }
            ?.trim()

    companion object {
        fun mapSpeechError(errorCode: Int, isHindi: Boolean): SpeechErrorInfo = when (errorCode) {
            SpeechRecognizer.ERROR_NO_MATCH -> SpeechErrorInfo(
                code = errorCode,
                message = if (isHindi) "आवाज़ साफ समझ नहीं आई। दोबारा बोलिए।" else "Didn't catch that clearly. Please try speaking again.",
                isRetryable = true,
                isSilenceTimeout = true
            )
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> SpeechErrorInfo(
                code = errorCode,
                message = if (isHindi) "कोई आवाज़ नहीं सुनाई दी।" else "No speech detected. Tap speak to try again.",
                isRetryable = true,
                isSilenceTimeout = true
            )
            SpeechRecognizer.ERROR_AUDIO -> SpeechErrorInfo(
                code = errorCode,
                message = if (isHindi) "माइक्रोफ़ोन ऑडियो रिकॉर्ड नहीं हो सका।" else "Microphone audio error occurred.",
                isRetryable = true
            )
            SpeechRecognizer.ERROR_NETWORK,
            SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> SpeechErrorInfo(
                code = errorCode,
                message = if (isHindi) "वॉइस पहचान के लिए नेटवर्क कनेक्शन चाहिए।" else "Network connection needed for speech recognition.",
                isRetryable = true
            )
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> SpeechErrorInfo(
                code = errorCode,
                message = if (isHindi) "माइक्रोफ़ोन की अनुमति आवश्यक है।" else "Microphone permission is required.",
                isRetryable = false,
                isPermissionError = true
            )
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> SpeechErrorInfo(
                code = errorCode,
                message = if (isHindi) "वॉइस पहचान व्यस्त है, कृपया एक सेकंड रुकें।" else "Speech recognizer is busy. Retrying shortly.",
                isRetryable = true
            )
            SpeechRecognizer.ERROR_TOO_MANY_REQUESTS -> SpeechErrorInfo(
                code = errorCode,
                message = if (isHindi) "बहुत अधिक अनुरोध, कृपया थोड़ी देर बाद बोलें।" else "Too many voice requests. Please wait a moment.",
                isRetryable = false
            )
            else -> SpeechErrorInfo(
                code = errorCode,
                message = if (isHindi) "वॉइस सुनने में दिक्कत आई। कृपया दोबारा कोशिश करें।" else "Voice recognition error ($errorCode). Please try again.",
                isRetryable = true
            )
        }
    }
}

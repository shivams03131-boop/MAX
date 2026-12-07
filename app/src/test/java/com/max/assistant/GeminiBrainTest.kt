package com.max.assistant

import com.google.firebase.ai.type.APINotConfiguredException
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.ai.type.InvalidAPIKeyException
import com.google.firebase.ai.type.InvalidLocationException
import com.google.firebase.ai.type.PromptBlockedException
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ServiceDisabledException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.UnknownException
import com.google.firebase.ai.type.UnsupportedUserLocationException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.channels.UnresolvedAddressException
import javax.net.ssl.SSLHandshakeException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class GeminiBrainTest {

    private inline fun <reified T : Throwable> newFirebaseEx(
        message: String,
        cause: Throwable? = null
    ): T = T::class.java
        .getConstructor(String::class.java, Throwable::class.java)
        .newInstance(message, cause)

    @Test
    fun `backend uses Gemini Developer API Google AI and supported stable models with safe thinking levels`() {
        assertEquals(GenerativeBackend.googleAI(), GeminiBrain.createBackend())
        assertNotEquals(GenerativeBackend.vertexAI(), GeminiBrain.createBackend())
        assertEquals("gemini-4-hydrogen", GeminiBrain.DEFAULT_MODEL_ID)
        assertEquals("gemini-3.5-flash-lite", GeminiBrain.FALLBACK_MODEL_ID)
        assertEquals("gemini-3.8-flash", GeminiBrain.TERTIARY_MODEL_ID)
        assertEquals(ThinkingLevel.LOW, GeminiBrain.recommendedThinkingLevel(GeminiBrain.DEFAULT_MODEL_ID))
        assertEquals(ThinkingLevel.MINIMAL, GeminiBrain.recommendedThinkingLevel(GeminiBrain.FALLBACK_MODEL_ID))
        assertEquals(ThinkingLevel.LOW, GeminiBrain.recommendedThinkingLevel(GeminiBrain.TERTIARY_MODEL_ID))
    }

    @Test
    fun `sanitizeForSpeech strips markdown symbols and extra whitespace`() {
        val dirty = "**Hello!** Here is `code` and # heading\n- item"
        val clean = GeminiBrain.sanitizeForSpeech(dirty)
        assertFalse(clean.contains("*"))
        assertFalse(clean.contains("`"))
        assertFalse(clean.contains("#"))
        assertEquals("Hello! Here is code and heading - item", clean)
    }

    @Test
    fun `trimHistoryForChat enforces bounded history starting with user turn`() {
        val source = buildList {
            add(GeminiBrain.Turn("model", "orphan"))
            repeat(15) { i ->
                add(GeminiBrain.Turn("user", "u$i"))
                add(GeminiBrain.Turn("model", "m$i"))
            }
        }
        val trimmed = GeminiBrain.trimHistoryForChat(source)
        assertTrue(trimmed.size <= 20)
        assertEquals("user", trimmed.first().role)
        assertEquals("model", trimmed.last().role)
    }

    @Test
    fun `classifyError accurately identifies typed FirebaseAIException and Ktor network errors`() {
        assertEquals(
            GeminiBrain.ErrorKind.API_KEY,
            GeminiBrain.classifyError(newFirebaseEx<InvalidAPIKeyException>("API key not valid"))
        )
        assertEquals(
            GeminiBrain.ErrorKind.SERVICE_DISABLED,
            GeminiBrain.classifyError(newFirebaseEx<ServiceDisabledException>("Firebase AI API disabled"))
        )
        assertEquals(
            GeminiBrain.ErrorKind.SERVICE_DISABLED,
            GeminiBrain.classifyError(newFirebaseEx<APINotConfiguredException>("App not configured"))
        )
        assertEquals(
            GeminiBrain.ErrorKind.SERVER_BUSY,
            GeminiBrain.classifyError(
                newFirebaseEx<ServerException>(
                    "This model is currently experiencing high demand. Spikes in demand are usually temporary. Please try again later."
                )
            )
        )
        assertEquals(
            GeminiBrain.ErrorKind.SERVER_BUSY,
            GeminiBrain.classifyError(newFirebaseEx<ServerException>("HTTP 503 SERVICE_UNAVAILABLE"))
        )
        assertEquals(
            GeminiBrain.ErrorKind.SERVER_BUSY,
            GeminiBrain.classifyError(newFirebaseEx<ServerException>("HTTP 504 Gateway Timeout DEADLINE_EXCEEDED"))
        )
        assertEquals(
            GeminiBrain.ErrorKind.QUOTA,
            GeminiBrain.classifyError(newFirebaseEx<QuotaExceededException>("Quota exceeded"))
        )
        assertEquals(
            GeminiBrain.ErrorKind.QUOTA,
            GeminiBrain.classifyError(RuntimeException("HTTP 429 RESOURCE_EXHAUSTED quota exceeded"))
        )
        assertEquals(
            GeminiBrain.ErrorKind.APP_CHECK,
            GeminiBrain.classifyError(newFirebaseEx<ServerException>("Firebase App Check token is invalid."))
        )
        assertEquals(
            GeminiBrain.ErrorKind.APP_CHECK,
            GeminiBrain.classifyError(newFirebaseEx<ServerException>("403 App Check token invalid"))
        )
        assertEquals(
            GeminiBrain.ErrorKind.APP_CHECK,
            GeminiBrain.classifyError(
                RuntimeException("StandardIntegrityException: Integrity API error (-9): Cannot bind to service in Play Store.")
            )
        )
        assertEquals(
            GeminiBrain.ErrorKind.APP_CHECK,
            GeminiBrain.classifyError(
                RuntimeException("Play Integrity verdict UNRECOGNIZED_VERSION")
            )
        )
        assertEquals(
            GeminiBrain.ErrorKind.SERVICE_DISABLED,
            GeminiBrain.classifyError(
                newFirebaseEx<ServerException>(
                    "403 PERMISSION_DENIED: Firebase AI Logic API has not been used in project 828011938720 before or it is disabled."
                )
            )
        )
        assertEquals(
            GeminiBrain.ErrorKind.MODEL_UNAVAILABLE,
            GeminiBrain.classifyError(newFirebaseEx<ServerException>("404 models/gemini-x is not found"))
        )
        assertEquals(
            GeminiBrain.ErrorKind.SAFETY_BLOCKED,
            GeminiBrain.classifyError(newFirebaseEx<PromptBlockedException>("Safety blocked"))
        )
        assertEquals(
            GeminiBrain.ErrorKind.LOCATION_UNSUPPORTED,
            GeminiBrain.classifyError(
                UnsupportedUserLocationException::class.java.getConstructor().newInstance()
            )
        )
        assertEquals(
            GeminiBrain.ErrorKind.LOCATION_UNSUPPORTED,
            GeminiBrain.classifyError(newFirebaseEx<InvalidLocationException>("Invalid location"))
        )
        assertEquals(
            GeminiBrain.ErrorKind.NETWORK,
            GeminiBrain.classifyError(UnknownHostException("Unable to resolve host"))
        )
        assertEquals(
            GeminiBrain.ErrorKind.NETWORK,
            GeminiBrain.classifyError(
                newFirebaseEx<UnknownException>("Something went wrong", UnresolvedAddressException())
            )
        )
        assertEquals(
            GeminiBrain.ErrorKind.NETWORK,
            GeminiBrain.classifyError(
                newFirebaseEx<UnknownException>("Handshake failure", SSLHandshakeException("TLS error"))
            )
        )
        assertEquals(
            GeminiBrain.ErrorKind.TIMEOUT,
            GeminiBrain.classifyError(
                RequestTimeoutException::class.java
                    .getConstructor(String::class.java, Throwable::class.java, List::class.java)
                    .newInstance("Timed out", null, emptyList<Any>())
            )
        )
        assertEquals(
            GeminiBrain.ErrorKind.TIMEOUT,
            GeminiBrain.classifyError(SocketTimeoutException("Read timed out"))
        )
    }

    @Test
    fun `extractDiagnosticDetail preserves root cause info redacts keys and respects length cap`() {
        val wrapped = newFirebaseEx<UnknownException>(
            "HTTP failure key=AIzaSyDummySecretValue1234567890 x-firebase-appcheck: appcheckSecret123 jwt=eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.abcDEF1234567890",
            IllegalStateException("App Check attestation failed Bearer secretToken999")
        )
        val detail = GeminiBrain.extractDiagnosticDetail(wrapped)
        assertTrue(detail.contains("UnknownException"))
        assertFalse(detail.contains("AIzaSyDummySecretValue1234567890"))
        assertFalse(detail.contains("appcheckSecret123"))
        assertFalse(detail.contains("eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9"))
        assertFalse(detail.contains("secretToken999"))
        assertTrue(detail.contains("[REDACTED"))
        assertTrue(detail.length <= 160)
    }

    @Test
    fun `inferEmotion maps replies cleanly to HAPPY, SAD, or IDLE`() {
        assertEquals(HaruState.HAPPY, GeminiBrain.inferEmotion("बिल्कुल, मुझे मदद करके खुशी हुई!"))
        assertEquals(HaruState.SAD, GeminiBrain.inferEmotion("Sorry, I couldn't find that right now."))
        assertEquals(HaruState.IDLE, GeminiBrain.inferEmotion("The capital of France is Paris."))
    }

    @Test
    fun `formatErrorMessage produces non-empty Hindi and English diagnostic messages`() {
        for (kind in GeminiBrain.ErrorKind.entries) {
            val hi = GeminiBrain.formatErrorMessage(kind, isHindi = true, detail = "HTTP 403")
            val en = GeminiBrain.formatErrorMessage(kind, isHindi = false, detail = "HTTP 403")
            assertTrue(hi.isNotBlank())
            assertTrue(en.isNotBlank())
        }
        val unknownHi = GeminiBrain.formatErrorMessage(
            GeminiBrain.ErrorKind.UNKNOWN,
            isHindi = true,
            detail = "ServerException: 500"
        )
        assertTrue(unknownHi.contains("ServerException: 500"))

        val releaseAppCheckEn = GeminiBrain.formatErrorMessage(
            GeminiBrain.ErrorKind.APP_CHECK,
            isHindi = false,
            detail = "403",
            isDebugBuild = false
        )
        val releaseAppCheckHi = GeminiBrain.formatErrorMessage(
            GeminiBrain.ErrorKind.APP_CHECK,
            isHindi = true,
            detail = "403",
            isDebugBuild = false
        )
        val debugAppCheckEn = GeminiBrain.formatErrorMessage(
            GeminiBrain.ErrorKind.APP_CHECK,
            isHindi = false,
            detail = "403",
            isDebugBuild = true
        )
        assertTrue(releaseAppCheckEn.contains("Play Integrity"))
        assertFalse(releaseAppCheckEn.contains("debug", ignoreCase = true))
        assertTrue(releaseAppCheckHi.contains("Play Integrity"))
        assertFalse(releaseAppCheckHi.contains("debug", ignoreCase = true))
        assertFalse(debugAppCheckEn.contains("token", ignoreCase = true))

        val sideloadEn = GeminiBrain.formatErrorMessage(
            GeminiBrain.ErrorKind.APP_CHECK,
            isHindi = false,
            detail = "HTTP 403",
            isDebugBuild = false,
            installSource = AppInstallSource.SIDELOADED_OR_OTHER
        )
        val sideloadHi = GeminiBrain.formatErrorMessage(
            GeminiBrain.ErrorKind.APP_CHECK,
            isHindi = true,
            detail = "HTTP 403",
            isDebugBuild = false,
            installSource = AppInstallSource.SIDELOADED_OR_OTHER
        )
        val playInstallEn = GeminiBrain.formatErrorMessage(
            GeminiBrain.ErrorKind.APP_CHECK,
            isHindi = false,
            detail = "HTTP 403",
            isDebugBuild = false,
            installSource = AppInstallSource.GOOGLE_PLAY
        )
        assertTrue(sideloadEn.contains("sideloaded", ignoreCase = true))
        assertTrue(sideloadEn.contains("GitHub"))
        assertTrue(sideloadEn.contains("HTTP 403"))
        assertFalse(sideloadEn.contains("debug", ignoreCase = true))
        assertTrue(sideloadHi.contains("GitHub"))
        assertFalse(sideloadHi.contains("debug", ignoreCase = true))
        assertTrue(playInstallEn.contains("SHA-256"))
        assertTrue(playInstallEn.contains("Play Console"))
        assertTrue(playInstallEn.contains("HTTP 403"))
        assertFalse(playInstallEn.contains("debug", ignoreCase = true))
    }

    @Test
    fun `ask retries 503 high demand with exponential backoff and falls back to alternate model`() = runBlocking {
        val modelsAttempted = mutableListOf<String>()
        val recordedDelays = mutableListOf<Long>()
        val brain = GeminiBrain(
            requestExecutor = { targetModel, _, _, _, _ ->
                modelsAttempted.add(targetModel)
                if (targetModel == GeminiBrain.DEFAULT_MODEL_ID) {
                    throw newFirebaseEx<ServerException>(
                        "This model is currently experiencing high demand. Spikes in demand are usually temporary. Please try again later."
                    )
                }
                "मैं बिल्कुल ठीक हूँ! बताइए, क्या मदद करूँ?"
            },
            delayFn = { ms -> recordedDelays.add(ms) }
        )

        val result = brain.ask("MAX, तुम कैसी हो?")
        assertTrue(result is GeminiBrain.Result.Success)
        assertEquals("मैं बिल्कुल ठीक हूँ! बताइए, क्या मदद करूँ?", (result as GeminiBrain.Result.Success).reply)
        assertEquals(
            listOf(
                GeminiBrain.DEFAULT_MODEL_ID,
                GeminiBrain.DEFAULT_MODEL_ID,
                GeminiBrain.FALLBACK_MODEL_ID
            ),
            modelsAttempted
        )
        assertEquals(listOf(700L), recordedDelays)
        assertEquals(700L, GeminiBrain.computeBackoffMs(0))
        assertEquals(1400L, GeminiBrain.computeBackoffMs(1))
        assertEquals(2800L, GeminiBrain.computeBackoffMs(2))
        assertEquals(3500L, GeminiBrain.computeBackoffMs(3))
        assertEquals(2, brain.snapshotHistory().size)
    }

    @Test
    fun `ask cascades through primary fallback and tertiary models on sustained 503 and 504 spikes`() = runBlocking {
        val modelsAttempted = mutableListOf<String>()
        val recordedDelays = mutableListOf<Long>()
        val brain = GeminiBrain(
            requestExecutor = { targetModel, _, _, _, _ ->
                modelsAttempted.add(targetModel)
                when (targetModel) {
                    GeminiBrain.DEFAULT_MODEL_ID ->
                        throw newFirebaseEx<ServerException>("503 high demand")
                    GeminiBrain.FALLBACK_MODEL_ID ->
                        throw newFirebaseEx<ServerException>("504 deadline exceeded")
                    else -> "मैं यहीं हूँ, बताइए कैसे मदद करूँ?"
                }
            },
            delayFn = { ms -> recordedDelays.add(ms) }
        )

        val result = brain.ask("MAX, तुम कैसी हो?")
        assertTrue(result is GeminiBrain.Result.Success)
        assertEquals("मैं यहीं हूँ, बताइए कैसे मदद करूँ?", (result as GeminiBrain.Result.Success).reply)
        assertEquals(
            listOf(
                GeminiBrain.DEFAULT_MODEL_ID,
                GeminiBrain.DEFAULT_MODEL_ID,
                GeminiBrain.FALLBACK_MODEL_ID,
                GeminiBrain.FALLBACK_MODEL_ID,
                GeminiBrain.TERTIARY_MODEL_ID
            ),
            modelsAttempted
        )
        assertEquals(listOf(700L, 700L), recordedDelays)
    }

    @Test
    fun `ask retries transient 429 error with exponential backoff and recovers without faking failures`() = runBlocking {
        var calls = 0
        val recordedDelays = mutableListOf<Long>()
        val recoveringBrain = GeminiBrain(
            requestExecutor = { _, _, _, _, _ ->
                calls++
                if (calls == 1) {
                    throw RuntimeException("HTTP 429 Too Many Requests")
                }
                "Recovered reply"
            },
            delayFn = { ms -> recordedDelays.add(ms) }
        )

        val okResult = recoveringBrain.ask("Hello MAX")
        assertTrue(okResult is GeminiBrain.Result.Success)
        assertEquals(listOf(700L), recordedDelays)

        val failingBrain = GeminiBrain(
            requestExecutor = { _, _, _, _, _ ->
                throw newFirebaseEx<ServerException>("503 high demand")
            },
            delayFn = { _ -> }
        )
        val errResult = failingBrain.ask("MAX, तुम कैसी हो?")
        assertTrue(errResult is GeminiBrain.Result.Error)
        assertEquals(GeminiBrain.ErrorKind.SERVER_BUSY, (errResult as GeminiBrain.Result.Error).kind)
        assertTrue(failingBrain.snapshotHistory().isEmpty())
    }

    @Test
    fun `ask fails fast without retrying non-transient App Check 403 errors`() = runBlocking {
        var calls = 0
        val brain = GeminiBrain(
            requestExecutor = { _, _, _, _, _ ->
                calls++
                throw newFirebaseEx<ServerException>("Firebase App Check token is invalid (403).")
            },
            delayFn = { _ -> throw AssertionError("Should not back off on 403 App Check") }
        )

        val res = brain.ask("Tell me a joke")
        assertTrue(res is GeminiBrain.Result.Error)
        assertEquals(GeminiBrain.ErrorKind.APP_CHECK, (res as GeminiBrain.Result.Error).kind)
        assertEquals(1, calls)
    }

    @Test
    fun `ask preserves multi-turn history across personality mode switches`() = runBlocking {
        val brain = GeminiBrain(
            requestExecutor = { _, _, history, prompt, _ ->
                "turns=${history.size}:$prompt"
            }
        )
        val r1 = brain.ask("Hello MAX", PersonalityMode.SWEET_AND_CARING)
        val r2 = brain.ask("How are you?", PersonalityMode.CALM_AND_SUPPORTIVE)
        val r3 = brain.ask("Tell me something fun", PersonalityMode.BEST_FRIEND)

        assertTrue(r1 is GeminiBrain.Result.Success)
        assertTrue(r2 is GeminiBrain.Result.Success)
        assertTrue(r3 is GeminiBrain.Result.Success)
        assertEquals("turns=0:Hello MAX", (r1 as GeminiBrain.Result.Success).reply)
        assertEquals("turns=2:How are you?", (r2 as GeminiBrain.Result.Success).reply)
        assertEquals("turns=4:Tell me something fun", (r3 as GeminiBrain.Result.Success).reply)
        assertEquals(6, brain.snapshotHistory().size)
    }
}

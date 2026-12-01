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
import com.google.firebase.ai.type.UnknownException
import com.google.firebase.ai.type.UnsupportedUserLocationException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.channels.UnresolvedAddressException
import javax.net.ssl.SSLHandshakeException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiBrainTest {

    private inline fun <reified T : Throwable> newFirebaseEx(
        message: String,
        cause: Throwable? = null
    ): T = T::class.java
        .getConstructor(String::class.java, Throwable::class.java)
        .newInstance(message, cause)

    @Test
    fun `backend uses Gemini Developer API Google AI and supported Flash models`() {
        assertEquals(GenerativeBackend.googleAI(), GeminiBrain.createBackend())
        assertNotEquals(GenerativeBackend.vertexAI(), GeminiBrain.createBackend())
        assertEquals("gemini-3.8-flash", GeminiBrain.DEFAULT_MODEL_ID)
        assertEquals("gemini-3.5-flash-lite", GeminiBrain.FALLBACK_MODEL_ID)
        assertTrue(GeminiBrain.DEFAULT_MODEL_ID.contains("flash"))
        assertTrue(GeminiBrain.FALLBACK_MODEL_ID.contains("flash"))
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
            "HTTP failure key=AIzaSyDummySecretValue1234567890 jwt=eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.abcDEF1234567890",
            IllegalStateException("App Check attestation failed Bearer secretToken999")
        )
        val detail = GeminiBrain.extractDiagnosticDetail(wrapped)
        assertTrue(detail.contains("UnknownException"))
        assertFalse(detail.contains("AIzaSyDummySecretValue1234567890"))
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
    }
}

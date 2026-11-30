package com.max.assistant

import java.net.SocketTimeoutException
import java.net.UnknownHostException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiBrainTest {

    @Test
    fun `default model ID is a valid Gemini Flash model`() {
        assertEquals("gemini-3.8-flash", GeminiBrain.DEFAULT_MODEL_ID)
        assertTrue(GeminiBrain.DEFAULT_MODEL_ID.contains("flash"))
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
    fun `classifyError accurately identifies quota, auth, network, and timeout errors`() {
        assertEquals(
            GeminiBrain.ErrorKind.QUOTA,
            GeminiBrain.classifyError(RuntimeException("HTTP 429 RESOURCE_EXHAUSTED quota exceeded"))
        )
        assertEquals(
            GeminiBrain.ErrorKind.AUTH,
            GeminiBrain.classifyError(RuntimeException("403 App Check token invalid"))
        )
        assertEquals(
            GeminiBrain.ErrorKind.NETWORK,
            GeminiBrain.classifyError(UnknownHostException("Unable to resolve host"))
        )
        assertEquals(
            GeminiBrain.ErrorKind.TIMEOUT,
            GeminiBrain.classifyError(SocketTimeoutException("Read timed out"))
        )
    }

    @Test
    fun `inferEmotion maps replies cleanly to HAPPY, SAD, or IDLE`() {
        assertEquals(HaruState.HAPPY, GeminiBrain.inferEmotion("बिल्कुल, मुझे मदद करके खुशी हुई!"))
        assertEquals(HaruState.SAD, GeminiBrain.inferEmotion("Sorry, I couldn't find that right now."))
        assertEquals(HaruState.IDLE, GeminiBrain.inferEmotion("The capital of France is Paris."))
    }

    @Test
    fun `formatErrorMessage produces non-empty Hindi and English messages`() {
        for (kind in GeminiBrain.ErrorKind.entries) {
            assertTrue(GeminiBrain.formatErrorMessage(kind, isHindi = true).isNotBlank())
            assertTrue(GeminiBrain.formatErrorMessage(kind, isHindi = false).isNotBlank())
        }
    }
}

package com.max.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MaxVoiceAndLipSyncTest {

    @Test
    fun `male voice is never falsely labeled as female`() {
        val candidates = listOf(
            MaxVoice.VoiceCandidate("hi-in-x-hid-local", "hi-IN", false),
            MaxVoice.VoiceCandidate("rishi-male", "hi-IN", false)
        )
        val selection = MaxVoice.selectVoiceForLanguage(candidates, "hi")
        assertFalse(selection.status.isVerifiedFemale)
        assertTrue(selection.status.statusLabel.contains("unavailable", ignoreCase = true))
    }

    @Test
    fun `explicitly female voice is prioritized over neutral and male voices`() {
        val candidates = listOf(
            MaxVoice.VoiceCandidate("hi-in-x-hid-local", "hi-IN", false),
            MaxVoice.VoiceCandidate("hi-in-x-hia-local", "hi-IN", false),
            MaxVoice.VoiceCandidate("hi-in-default", "hi-IN", false)
        )
        val selection = MaxVoice.selectVoiceForLanguage(candidates, "hi")
        assertTrue(selection.status.isVerifiedFemale)
        assertEquals("hi-in-x-hia-local", selection.selected?.name)
    }

    @Test
    fun `neutral unverified voice is not claimed as verified female`() {
        val candidates = listOf(
            MaxVoice.VoiceCandidate("en-in-default-engine", "en-IN", false)
        )
        val selection = MaxVoice.selectVoiceForLanguage(candidates, "en")
        assertTrue(selection.status.available)
        assertFalse(selection.status.isVerifiedFemale)
        assertTrue(selection.status.statusLabel.contains("unverified", ignoreCase = true))
    }

    @Test
    fun `shouldUseHindiVoice automatically detects Devanagari and Hinglish vs English`() {
        assertTrue(MaxVoice.shouldUseHindiVoice("नमस्ते, मैं आपकी कैसे मदद करूँ?", MaxVoice.VoiceLanguagePref.AUTO))
        assertTrue(MaxVoice.shouldUseHindiVoice("Aaj mausam kaisa hai", MaxVoice.VoiceLanguagePref.AUTO))
        assertFalse(MaxVoice.shouldUseHindiVoice("The weather is sunny today.", MaxVoice.VoiceLanguagePref.AUTO))
        assertTrue(MaxVoice.shouldUseHindiVoice("Hello world", MaxVoice.VoiceLanguagePref.HINDI))
        assertFalse(MaxVoice.shouldUseHindiVoice("नमस्ते", MaxVoice.VoiceLanguagePref.ENGLISH))
    }

    @Test
    fun `lip sync mouth opens during TTS range updates and closes smoothly on speech end`() {
        MaxAvatarBridge.onSpeechEnded()
        repeat(30) { MaxAvatarBridge.updateAndGetMouthValue(1f / 30f) }
        assertEquals(0f, MaxAvatarBridge.getCurrentMouthValue(), 0.01f)

        val openAmp = HaruAnimationProfile.computeSpeechMouthAmplitude("Aao")
        assertTrue(openAmp > 0.5f)

        MaxAvatarBridge.onSpeechRange(openAmp)
        var peak = 0f
        repeat(15) {
            peak = maxOf(peak, MaxAvatarBridge.updateAndGetMouthValue(1f / 30f))
        }
        assertTrue(peak > 0.25f)

        MaxAvatarBridge.onSpeechEnded()
        repeat(30) { MaxAvatarBridge.updateAndGetMouthValue(1f / 30f) }
        assertEquals(0f, MaxAvatarBridge.getCurrentMouthValue(), 0.01f)
    }
}

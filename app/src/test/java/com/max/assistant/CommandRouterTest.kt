package com.max.assistant

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CommandRouterTest {

    private val ctx: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `stripLeadingWakePhrase handles Hindi, Hinglish, and English prefixes`() {
        assertEquals("YouTube kholo.", CommandRouter.stripLeadingWakePhrase("Hey MAX, YouTube kholo."))
        assertEquals("Chrome open karo.", CommandRouter.stripLeadingWakePhrase("MAX, Chrome open karo."))
        assertEquals("mujhe time batao.", CommandRouter.stripLeadingWakePhrase("MAX, mujhe time batao."))
        assertEquals("समय बताओ", CommandRouter.stripLeadingWakePhrase("हे मैक्स समय बताओ"))
    }

    @Test
    fun `time and date commands resolve locally without calling Gemini`() {
        val time = LocalTime.of(14, 35)
        val date = LocalDate.of(2026, 4, 15)

        val hinglishTime = CommandRouter.handle(ctx, "MAX, mujhe time batao.", time, date)
        assertTrue(hinglishTime is CommandRouter.CommandOutcome.Handled)
        assertTrue((hinglishTime as CommandRouter.CommandOutcome.Handled).reply.contains("2:35 PM"))

        val englishTime = CommandRouter.handle(ctx, "What time is it?", time, date)
        assertTrue(englishTime is CommandRouter.CommandOutcome.Handled)
        assertTrue((englishTime as CommandRouter.CommandOutcome.Handled).reply.contains("2:35 PM"))

        val dateRes = CommandRouter.handle(ctx, "What is today's date?", time, date)
        assertTrue(dateRes is CommandRouter.CommandOutcome.Handled)
        assertTrue((dateRes as CommandRouter.CommandOutcome.Handled).reply.contains("2026"))
    }

    @Test
    fun `parseAlarmTime supports 12h, 24h, and Hindi time phrases`() {
        assertEquals(7 to 0, CommandRouter.parseAlarmTime("set alarm for 7 am"))
        assertEquals(19 to 30, CommandRouter.parseAlarmTime("set alarm 7:30 pm"))
        assertEquals(6 to 15, CommandRouter.parseAlarmTime("सुबह 6:15 बजे का अलार्म लगाओ"))
        assertEquals(20 to 0, CommandRouter.parseAlarmTime("शाम 8 बजे का अलार्म"))
        assertNull(CommandRouter.parseAlarmTime("set an alarm please"))
    }

    @Test
    fun `extractAppToOpen matches Hindi, Hinglish, and English commands`() {
        assertEquals("youtube", CommandRouter.extractAppToOpen("youtube kholo"))
        assertEquals("chrome", CommandRouter.extractAppToOpen("chrome open karo"))
        assertEquals("यूट्यूब", CommandRouter.extractAppToOpen("यूट्यूब खोलो"))
        assertEquals("spotify", CommandRouter.extractAppToOpen("open spotify"))
    }

    @Test
    fun `extractCallTarget matches Hindi, Hinglish, and English callers`() {
        assertEquals("राहुल", CommandRouter.extractCallTarget("राहुल को कॉल करो"))
        assertEquals("mom", CommandRouter.extractCallTarget("call mom"))
        assertEquals("rohit", CommandRouter.extractCallTarget("rohit ko call lagao"))
    }

    @Test
    fun `notification reading checks permission before reading`() {
        val result = CommandRouter.handle(ctx, "MAX, read my notifications")
        assertTrue(result is CommandRouter.CommandOutcome.NeedsNotificationAccess)
    }

    @Test
    fun `greeting triggers Greeting outcome`() {
        val result = CommandRouter.handle(ctx, "Hello MAX")
        assertTrue(result is CommandRouter.CommandOutcome.Greeting)
    }

    @Test
    fun `open question falls through to NotACommand for Gemini`() {
        val result = CommandRouter.handle(ctx, "Explain quantum computing simply")
        assertEquals(CommandRouter.CommandOutcome.NotACommand, result)
    }
}

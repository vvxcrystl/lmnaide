package dev.lmnaide.calendar.wear.model

import dev.lmnaide.calendar.domain.SmartEventParser
import dev.lmnaide.calendar.domain.SmartEventResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class SpeechPostProcessorTest {
    @Test
    fun `strips remember to regardless of position and casing`() {
        assertEquals(
            "buy milk tomorrow at 5pm",
            cleanSpeechTranscript("Remember to buy milk tomorrow at 5pm"),
        )
        assertEquals(
            "Buy milk tomorrow at 5pm",
            cleanSpeechTranscript("Buy milk tomorrow at 5pm remember to"),
        )
        assertEquals(
            "Buy milk tomorrow at 5pm",
            cleanSpeechTranscript("Buy milk REMEMBER TO tomorrow at 5pm"),
        )
        assertEquals(
            "Buy milk tomorrow at 5pm",
            cleanSpeechTranscript("Remember   to   Buy milk tomorrow at 5pm"),
        )
    }

    @Test
    fun `strips multiple occurrences and handles phrase-only transcripts`() {
        assertEquals(
            "Buy milk tomorrow",
            cleanSpeechTranscript("Remember to remember to Buy milk tomorrow"),
        )
        assertEquals("", cleanSpeechTranscript("Remember to"))
        assertEquals("", cleanSpeechTranscript("  Remember to.  "))
    }

    @Test
    fun `tidies punctuation around stripped phrase`() {
        assertEquals(
            "buy milk at 5pm",
            cleanSpeechTranscript("Remember to, buy milk at 5pm"),
        )
        assertEquals(
            "Buy milk at 5pm",
            cleanSpeechTranscript("Remember to. Buy milk at 5pm"),
        )
        assertEquals(
            "Buy milk at 5pm",
            cleanSpeechTranscript("Buy milk at 5pm, remember to."),
        )
        assertEquals(
            "Buy milk, tomorrow at 5pm",
            cleanSpeechTranscript("Buy milk, remember to, tomorrow at 5pm"),
        )
    }

    @Test
    fun `leaves unrelated text and partial word matches untouched`() {
        assertEquals(
            "Dentist tomorrow at 10am",
            cleanSpeechTranscript("  Dentist tomorrow at 10am  "),
        )
        assertEquals(
            "Remember tomorrow at 5pm",
            cleanSpeechTranscript("Remember tomorrow at 5pm"),
        )
        assertEquals(
            "Remember today's meeting at 5pm",
            cleanSpeechTranscript("Remember today's meeting at 5pm"),
        )
    }

    @Test
    fun `normalizes dotted meridiems`() {
        assertEquals(
            "Dentist tomorrow at 5 pm",
            cleanSpeechTranscript("Dentist tomorrow at 5 p.m"),
        )
        assertEquals(
            "Dentist tomorrow at 5 pm",
            cleanSpeechTranscript("Dentist tomorrow at 5 p.m."),
        )
        assertEquals(
            "Dentist tomorrow at 5:30pm",
            cleanSpeechTranscript("Dentist tomorrow at 5:30P.M."),
        )
        assertEquals(
            "Standup at 9 am",
            cleanSpeechTranscript("Standup at 9 a.m."),
        )
        assertEquals(
            "buy milk at 5 pm",
            cleanSpeechTranscript("Remember to buy milk at 5 p.m."),
        )
        assertEquals(
            "Open app.m tomorrow",
            cleanSpeechTranscript("Open app.m tomorrow"),
        )
    }

    @Test
    fun `cleaned transcript parses cleanly with SmartEventParser`() {
        val today = LocalDate.of(2026, 10, 8)
        val cleaned = cleanSpeechTranscript("Remember to, dentist tomorrow at 5 p.m.")
        val result = SmartEventParser.parse(cleaned, today, now = today.atTime(9, 0))
        assertTrue("Expected Success, got $result", result is SmartEventResult.Success)
        val draft = (result as SmartEventResult.Success).event
        assertEquals("dentist", draft.title)
        assertEquals(LocalDateTime.of(2026, 10, 9, 17, 0), draft.start)
    }
}

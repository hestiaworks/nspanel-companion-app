package dev.hacompanion.panel.ui.notify

import dev.hacompanion.panel.QuestionPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuestionHeaderTest {

    @Test
    fun `waiting, sending and failed still ask, with the countdown`() {
        for (phase in listOf(QuestionPhase.Open, QuestionPhase.Sending("KEEP"), QuestionPhase.Failed)) {
            assertEquals("ANSWER NEEDED", QuestionHeader.pill(phase))
            assertTrue(QuestionHeader.counting(phase, untilMs = 10_000))
        }
    }

    @Test
    fun `once answered or cleared it stops asking and stops counting`() {
        val closing = QuestionPhase.Closing("Answered on the phone: Keep on")
        assertEquals("ANSWERED", QuestionHeader.pill(closing))
        assertFalse(QuestionHeader.counting(closing, untilMs = 10_000))
    }

    @Test
    fun `a question without a countdown never counts`() {
        assertFalse(QuestionHeader.counting(QuestionPhase.Open, untilMs = null))
    }
}

package dev.hacompanion.panel.ui.notify

import dev.hacompanion.panel.NotificationButton
import org.junit.Assert.assertEquals
import org.junit.Test

class QuestionCountdownTest {

    @Test
    fun `m ss as drawn and minutes past an hour`() {
        assertEquals("4:05", QuestionCountdown.text(245_000, 0))
        assertEquals("75:00", QuestionCountdown.text(4_500_000, 0))
        assertEquals("0:00", QuestionCountdown.text(0, 5_000))
    }

    @Test
    fun `a part second still counts as a second, so 0 00 is time up`() {
        assertEquals("0:01", QuestionCountdown.text(1_000, 1))
        assertEquals("0:00", QuestionCountdown.text(1_000, 1_000))
    }

    @Test
    fun `the band empties from sent to until`() {
        assertEquals(1f, QuestionCountdown.fraction(1_000, 11_000, 1_000), 0f)
        assertEquals(.25f, QuestionCountdown.fraction(1_000, 11_000, 8_500), 0f)
        assertEquals(0f, QuestionCountdown.fraction(1_000, 11_000, 20_000), 0f)
        // Clocks that disagree never draw more than a full band, nor divide by zero.
        assertEquals(1f, QuestionCountdown.fraction(5_000, 11_000, 0), 0f)
        assertEquals(0f, QuestionCountdown.fraction(11_000, 11_000, 11_000), 0f)
    }

    @Test
    fun `destructive goes right`() = assertEquals(
        listOf("KEEP", "OFF"),
        slabOrder(
            listOf(NotificationButton("OFF", "Turn off", "destructive"), NotificationButton("KEEP", "Keep on", "primary")),
        ).map { it.action },
    )

    @Test
    fun `otherwise the given order stands`() = assertEquals(
        listOf("A", "C", "B"),
        slabOrder(
            listOf(
                NotificationButton("A", "A", "normal"),
                NotificationButton("B", "B", "destructive"),
                NotificationButton("C", "C", "primary"),
            ),
        ).map { it.action },
    )
}

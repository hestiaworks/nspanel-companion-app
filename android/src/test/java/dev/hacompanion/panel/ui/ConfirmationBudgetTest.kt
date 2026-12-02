package dev.hacompanion.panel.ui

import dev.hacompanion.panel.ui.notify.ConfirmationSize
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The question sheet rises over the whole screen, strip included, and the
 * panel does not scroll: its buttons are the part that matters, and they are
 * the part an overflow would push off the bottom.
 */
class ConfirmationBudgetTest {

    private val screen = 480

    /** The tallest it gets: a countdown, two lines of title, three of message, and the "try again" line. */
    private fun tallest(): Float = with(ConfirmationSize) {
        (rule + band + top + header +
            titleGap + titleLine * TITLE_LINES +
            messageGap + messageLine * MESSAGE_LINES +
            statusGap + statusLine +
            buttonsGap + stroke + buttons).value
    }

    @Test
    fun `the tallest confirmation sheet fits`() {
        val height = tallest()
        assertTrue("Confirmation sheet is $height px, taller than the $screen px panel", height <= screen)
    }

    @Test
    fun `its buttons clear the touch floor`() {
        assertTrue(ConfirmationSize.buttons.value >= 64f)
    }
}

package dev.hacompanion.panel.ui

import dev.hacompanion.panel.ui.theme.PanelSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Power screen's bands, as the canvas draws them, against the 480 px screen. */
class PowerBudgetTest {

    private val size = PanelSize()

    @Test
    fun `the bands fit under the strip`() = with(size) {
        val fixed = statusBar + pageBar + powerHeader + powerBattery + powerCells + powerOutage
        val bars = powerBarsTop + powerBar + powerBarGap + powerBar + powerBarGap + powerTicks
        assertTrue("${(fixed + bars).value} px", (fixed + bars).value <= 480f)
    }

    @Test
    fun `the canvas's literal heights`() = with(size) {
        assertEquals(56f, powerHeader.value)
        assertEquals(132f, powerBattery.value)
        assertEquals(88f, powerCells.value)
        assertEquals(64f, powerOutage.value)
        assertEquals(26f, powerBar.value)
    }
}

package dev.hacompanion.panel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * When to shake a panel off an access point it should not be using.
 *
 * Phones and laptops move to a nearer router by themselves. This hardware
 * often will not: after a power cut it comes up on whichever router was
 * already awake and stays there. Measured on one panel, upstairs, holding a
 * downstairs access point at -70 dBm with one at -44 in range — and its own
 * scoring preferred the near one, 100 against 44. It simply never looked
 * again.
 *
 * Reconnecting makes Android choose afresh, which is all this needs. The
 * care here is in not doing it for ever: a panel that genuinely has nothing
 * better in range would otherwise disconnect itself every half hour to no
 * purpose, and the app cannot tell the two cases apart, because reading what
 * else is in range needs a location permission a wall panel has no business
 * asking for.
 */
class LinkPolicyTest {

    private fun layout(
        enabled: Boolean = true,
        below: Int = -70,
        everyMinutes: Int = 30,
        lostReconnect: Boolean = true,
        lostEveryMinutes: Int = 2,
    ) = DashboardLayout(
        schemaVersion = 1,
        revision = "r",
        defaultPageId = "p",
        pages = emptyList(),
        wifiReconnectEnabled = enabled,
        wifiReconnectBelowDbm = below,
        wifiReconnectEveryMinutes = everyMinutes,
        wifiLostReconnect = lostReconnect,
        wifiLostEveryMinutes = lostEveryMinutes,
    )

    private val minute = 60_000L

    private val never = Long.MAX_VALUE / 2

    @Test
    fun `a healthy signal is left alone`() {
        assertFalse(LinkPolicy.isPoor(layout(), rssiDbm = -64))
        assertFalse(LinkPolicy.isPoor(layout(), rssiDbm = -70))
    }

    @Test
    fun `below the configured threshold counts as poor`() {
        assertTrue(LinkPolicy.isPoor(layout(), rssiDbm = -71))
        assertTrue(LinkPolicy.isPoor(layout(below = -60), rssiDbm = -64))
    }

    /** Off unless asked for: this is a workaround, not a default behaviour. */
    @Test
    fun `nothing happens while the setting is off`() {
        assertFalse(LinkPolicy.isPoor(layout(enabled = false), rssiDbm = -85))
    }

    @Test
    fun `a passing dip is not worth a disconnection`() {
        assertFalse(LinkPolicy.shouldReassociate(poorForMs = 60_000, sinceLastAttemptMs = never, attempts = 0, cooldownMs = 30 * minute))
    }

    @Test
    fun `a sustained poor signal earns one attempt`() {
        assertTrue(LinkPolicy.shouldReassociate(LinkPolicy.POOR_FOR_MS, never, attempts = 0, cooldownMs = 30 * minute))
    }

    @Test
    fun `attempts are spaced out rather than repeated`() {
        assertFalse(LinkPolicy.shouldReassociate(LinkPolicy.POOR_FOR_MS, sinceLastAttemptMs = 60_000, attempts = 1, cooldownMs = 30 * minute))
        assertTrue(LinkPolicy.shouldReassociate(LinkPolicy.POOR_FOR_MS, 30 * minute, attempts = 1, cooldownMs = 30 * minute))
    }

    /** The spacing is the panel's setting now, not a fixed half hour. */
    @Test
    fun `the poor-signal path waits as long as it was told to`() {
        assertEquals(10 * minute, LinkPolicy.cooldownMs(layout(everyMinutes = 10)))
        assertEquals(60 * minute, LinkPolicy.cooldownMs(layout(everyMinutes = 60)))
        val cooldown = LinkPolicy.cooldownMs(layout(everyMinutes = 10))
        assertTrue(LinkPolicy.shouldReassociate(LinkPolicy.POOR_FOR_MS, 10 * minute, attempts = 1, cooldownMs = cooldown))
        assertFalse(LinkPolicy.shouldReassociate(LinkPolicy.POOR_FOR_MS, 9 * minute, attempts = 1, cooldownMs = cooldown))
    }

    /**
     * Five tries, then stop and say so.
     *
     * A panel that is simply far from every router will not be helped by a
     * sixth reconnection, and going quiet about it leaves someone wondering
     * why the panel keeps dropping. It reports instead, and a fresh attempt
     * is something a person asks for by saving the panel's settings.
     */
    @Test
    fun `it gives up after five attempts`() {
        assertTrue(LinkPolicy.shouldReassociate(LinkPolicy.POOR_FOR_MS, never, attempts = 4, cooldownMs = 30 * minute))
        assertFalse(LinkPolicy.shouldReassociate(LinkPolicy.POOR_FOR_MS, never, attempts = 5, cooldownMs = 30 * minute))
        assertEquals(5, LinkPolicy.MAX_ATTEMPTS)
    }

    @Test
    fun `giving up is reported once, not on every look`() {
        assertTrue(LinkPolicy.shouldReport(attempts = 5, alreadyReported = false))
        assertFalse(LinkPolicy.shouldReport(attempts = 5, alreadyReported = true))
        assertFalse(LinkPolicy.shouldReport(attempts = 4, alreadyReported = false))
    }

    @Test
    fun `the report names the signal and what was tried`() {
        val message = LinkPolicy.report(rssiDbm = -78, attempts = 5)
        assertTrue(message, message.contains("-78"))
        assertTrue(message, message.contains("5"))
    }

    // A link that is gone, as against one that is merely weak.
    //
    // Android reports -127 dBm when it is not connected at all, so a lost
    // link used to look like the worst possible signal and wait five minutes
    // and then half an hour between tries, as a weak one does. After a power
    // cut the router came up slowly, the panel failed its handshakes, and
    // Android parked the saved network for a while; a panel in that state
    // needs prompt, repeated attempts, and there is nobody it can tell.

    private fun condition(
        layout: DashboardLayout = layout(),
        radioOn: Boolean = true,
        completed: Boolean = true,
        networkId: Int = 3,
        rssi: Int = -60,
    ) = LinkPolicy.condition(layout, radioOn, completed, networkId, rssi)

    @Test
    fun `a link that is not connected is lost, not poor`() {
        assertEquals(LinkCondition.LOST, condition(completed = false, networkId = -1, rssi = -127))
        assertEquals(LinkCondition.LOST, condition(completed = false))
        assertEquals(LinkCondition.LOST, condition(networkId = -1))
        assertEquals(LinkCondition.LOST, condition(rssi = -127))
    }

    @Test
    fun `a connected link is poor or good by the threshold`() {
        assertEquals(LinkCondition.POOR, condition(rssi = -75))
        assertEquals(LinkCondition.GOOD, condition(rssi = -60))
        assertEquals(LinkCondition.GOOD, condition(layout = layout(enabled = false), rssi = -85))
    }

    /** Someone who turned WiFi off did not lose it. */
    @Test
    fun `a radio that is off is neither lost nor poor`() {
        assertEquals(LinkCondition.OFF, condition(radioOn = false, completed = false, networkId = -1, rssi = -127))
    }

    @Test
    fun `the first attempt on a lost link comes a minute after it was lost`() {
        val tracker = LostLinkTracker()
        assertEquals(LostLinkTracker.Step.None, tracker.observe(LinkCondition.LOST, 0, layout()))
        assertEquals(LostLinkTracker.Step.None, tracker.observe(LinkCondition.LOST, 59_000, layout()))
        assertEquals(LostLinkTracker.Step.Attempt(1), tracker.observe(LinkCondition.LOST, 60_000, layout()))
    }

    @Test
    fun `later attempts follow the configured interval without a cap`() {
        val tracker = LostLinkTracker()
        val every5 = layout(lostEveryMinutes = 5)
        tracker.observe(LinkCondition.LOST, 0, every5)
        assertEquals(LostLinkTracker.Step.Attempt(1), tracker.observe(LinkCondition.LOST, minute, every5))
        assertEquals(LostLinkTracker.Step.None, tracker.observe(LinkCondition.LOST, minute + 4 * minute, every5))
        assertEquals(LostLinkTracker.Step.Attempt(2), tracker.observe(LinkCondition.LOST, minute + 5 * minute, every5))
        var now = minute + 5 * minute
        for (attempt in 3..20) {
            now += 5 * minute
            assertEquals(LostLinkTracker.Step.Attempt(attempt), tracker.observe(LinkCondition.LOST, now, every5))
        }
    }

    @Test
    fun `nothing is tried on a lost link while that setting is off`() {
        val tracker = LostLinkTracker()
        val off = layout(lostReconnect = false)
        tracker.observe(LinkCondition.LOST, 0, off)
        assertEquals(LostLinkTracker.Step.None, tracker.observe(LinkCondition.LOST, 10 * minute, off))
    }

    /**
     * The radio is off for a few seconds in the middle of a toggle, and a
     * look that lands there must not count as the link coming back.
     */
    @Test
    fun `a radio this app switched off during a lost spell does not end it`() {
        val tracker = LostLinkTracker()
        tracker.observe(LinkCondition.LOST, 0, layout())
        tracker.observe(LinkCondition.LOST, minute, layout())
        assertEquals(LostLinkTracker.Step.None, tracker.observe(LinkCondition.OFF, minute + 1_000, layout(), ourToggle = true))
        assertEquals(LostLinkTracker.Step.Attempt(2), tracker.observe(LinkCondition.OFF, 3 * minute, layout(), ourToggle = true))
    }

    /**
     * Someone switched WiFi off on purpose in the middle of an outage. That
     * is their choice, and the panel must not quietly undo it.
     */
    @Test
    fun `a radio a person switched off ends the lost spell and nothing is done`() {
        val tracker = LostLinkTracker()
        tracker.observe(LinkCondition.LOST, 0, layout())
        tracker.observe(LinkCondition.LOST, minute, layout())
        assertEquals(LostLinkTracker.Step.None, tracker.observe(LinkCondition.OFF, 3 * minute, layout(), ourToggle = false))
        assertFalse(tracker.isLost)
        assertEquals(LostLinkTracker.Step.None, tracker.observe(LinkCondition.OFF, 30 * minute, layout(), ourToggle = false))
    }

    @Test
    fun `a parked network or every second attempt toggles the radio`() {
        assertEquals(LostAction.RECONNECT, LinkPolicy.lostAction(attempt = 1, temporarilyDisabled = null, radioOn = true))
        assertEquals(LostAction.TOGGLE, LinkPolicy.lostAction(attempt = 2, temporarilyDisabled = null, radioOn = true))
        assertEquals(LostAction.RECONNECT, LinkPolicy.lostAction(attempt = 3, temporarilyDisabled = false, radioOn = true))
        assertEquals(LostAction.TOGGLE, LinkPolicy.lostAction(attempt = 1, temporarilyDisabled = true, radioOn = true))
        assertEquals(LostAction.TOGGLE, LinkPolicy.lostAction(attempt = 1, temporarilyDisabled = null, radioOn = false))
    }

    @Test
    fun `coming back is reported once with how long and how many tries`() {
        val tracker = LostLinkTracker()
        tracker.observe(LinkCondition.LOST, 0, layout())
        tracker.observe(LinkCondition.LOST, minute, layout())
        tracker.observe(LinkCondition.LOST, 3 * minute, layout())
        val back = tracker.observe(LinkCondition.GOOD, 7 * minute, layout())
        assertEquals(LostLinkTracker.Step.Back(7 * minute, 2), back)
        assertEquals(LostLinkTracker.Step.None, tracker.observe(LinkCondition.GOOD, 8 * minute, layout()))
        val message = LinkPolicy.backAfterLost(7 * minute, 2)
        assertTrue(message, message.contains("7 min"))
        assertTrue(message, message.contains("2 attempts"))
    }

    @Test
    fun `recovery starts the next lost spell from scratch`() {
        val tracker = LostLinkTracker()
        tracker.observe(LinkCondition.LOST, 0, layout())
        tracker.observe(LinkCondition.LOST, minute, layout())
        tracker.observe(LinkCondition.POOR, 2 * minute, layout())
        tracker.observe(LinkCondition.LOST, 10 * minute, layout())
        assertEquals(LostLinkTracker.Step.None, tracker.observe(LinkCondition.LOST, 10 * minute + 59_000, layout()))
        assertEquals(LostLinkTracker.Step.Attempt(1), tracker.observe(LinkCondition.LOST, 11 * minute, layout()))
    }

    /** A blip between two looks is not news. */
    @Test
    fun `a brief drop with nothing tried is not reported`() {
        val tracker = LostLinkTracker()
        tracker.observe(LinkCondition.LOST, 0, layout())
        assertEquals(LostLinkTracker.Step.None, tracker.observe(LinkCondition.GOOD, 30_000, layout()))
    }

    /**
     * The health journal keeps 120 entries. An attempt every two minutes,
     * each listing every saved network, would push out everything else in a
     * long outage, so after the first five only every tenth is written.
     */
    @Test
    fun `the first five attempts and every tenth after are journalled`() {
        val journalled = (1..40).filter(LinkPolicy::journalAttempt)
        assertEquals(listOf(1, 2, 3, 4, 5, 10, 20, 30, 40), journalled)
    }

    /**
     * An old network out of range can be parked as well, and toggling the
     * radio over it achieves nothing. The one that matters is the network
     * the panel was last on.
     */
    @Test
    fun `parked is judged by the network the panel was last on`() {
        val statuses = mapOf(1 to false, 2 to true, 3 to null)
        assertEquals(false, LinkPolicy.parked(statuses, lastNetworkId = 1))
        assertEquals(true, LinkPolicy.parked(statuses, lastNetworkId = 2))
        assertEquals(null, LinkPolicy.parked(statuses, lastNetworkId = 3))
    }

    @Test
    fun `with the last network unknown any parked network counts`() {
        assertEquals(true, LinkPolicy.parked(mapOf(1 to false, 2 to true), lastNetworkId = null))
        assertEquals(true, LinkPolicy.parked(mapOf(1 to false, 2 to true), lastNetworkId = 9))
        assertEquals(false, LinkPolicy.parked(mapOf(1 to false, 2 to null), lastNetworkId = null))
        assertEquals(null, LinkPolicy.parked(mapOf(1 to null), lastNetworkId = null))
        assertEquals(null, LinkPolicy.parked(emptyMap(), lastNetworkId = null))
    }
}

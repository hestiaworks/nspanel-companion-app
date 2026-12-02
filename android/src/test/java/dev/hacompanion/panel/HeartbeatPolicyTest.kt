package dev.hacompanion.panel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What the heartbeat does with each answer from Home Assistant.
 *
 * A 401 used to erase the panel's pairing outright. Home Assistant answers
 * 401 for a few moments while it starts, before the integration has loaded
 * its panel registry, so a power cut could unpair every panel in the house.
 * Only an answer that says why — this panel was revoked, or is not known at
 * all — is allowed to do that now. Anything else is waited out.
 */
class HeartbeatPolicyTest {

    @Test
    fun `only an explicit reason unpairs the panel`() {
        assertEquals(HeartbeatPolicy.Verdict.UNPAIR, HeartbeatPolicy.verdict(401, "revoked"))
        assertEquals(HeartbeatPolicy.Verdict.UNPAIR, HeartbeatPolicy.verdict(401, "unknown_panel"))
    }

    @Test
    fun `a refusal without a reason is waited out`() {
        assertEquals(HeartbeatPolicy.Verdict.BACK_OFF, HeartbeatPolicy.verdict(401, null))
        assertEquals(HeartbeatPolicy.Verdict.BACK_OFF, HeartbeatPolicy.verdict(401, ""))
        assertEquals(HeartbeatPolicy.Verdict.BACK_OFF, HeartbeatPolicy.verdict(401, "bad_token"))
        assertEquals(HeartbeatPolicy.Verdict.BACK_OFF, HeartbeatPolicy.verdict(401, "something_new"))
    }

    /** 503 is what a starting Home Assistant says; other errors are no better. */
    @Test
    fun `server errors are waited out`() {
        assertEquals(HeartbeatPolicy.Verdict.BACK_OFF, HeartbeatPolicy.verdict(503, null))
        assertEquals(HeartbeatPolicy.Verdict.BACK_OFF, HeartbeatPolicy.verdict(500, null))
        // A reason on anything but a 401 means nothing.
        assertEquals(HeartbeatPolicy.Verdict.BACK_OFF, HeartbeatPolicy.verdict(503, "revoked"))
    }

    @Test
    fun `success is success`() {
        assertEquals(HeartbeatPolicy.Verdict.OK, HeartbeatPolicy.verdict(200, null))
        assertEquals(HeartbeatPolicy.Verdict.OK, HeartbeatPolicy.verdict(204, null))
    }

    @Test
    fun `the wait doubles from fifteen seconds to at most five minutes`() {
        assertEquals(15, HeartbeatPolicy.backoffSeconds(1))
        assertEquals(30, HeartbeatPolicy.backoffSeconds(2))
        assertEquals(60, HeartbeatPolicy.backoffSeconds(3))
        assertEquals(120, HeartbeatPolicy.backoffSeconds(4))
        assertEquals(240, HeartbeatPolicy.backoffSeconds(5))
        assertEquals(300, HeartbeatPolicy.backoffSeconds(6))
        assertEquals(300, HeartbeatPolicy.backoffSeconds(60))
    }

    @Test
    fun `the refusal is described with its status and reason`() {
        assertEquals(
            "Heartbeat refused (401, no reason); retrying in 30s",
            HeartbeatPolicy.describe(401, null, 30),
        )
        assertEquals(
            "Heartbeat refused (401, bad_token); retrying in 15s",
            HeartbeatPolicy.describe(401, "bad_token", 15),
        )
        assertEquals("Heartbeat refused (503); retrying in 60s", HeartbeatPolicy.describe(503, null, 60))
    }

    /**
     * One panel's heartbeat went quiet for eleven hours while its websocket
     * stayed up, and nothing noticed. A heartbeat that has neither tried nor
     * been due to try for two minutes has stopped, whatever stopped it.
     */
    @Test
    fun `a heartbeat that has not tried for two minutes is stalled`() {
        assertFalse(HeartbeatPolicy.stalled(started = true, lastAttemptAt = 0, nextDueAt = 0, now = 120_000))
        assertTrue(HeartbeatPolicy.stalled(started = true, lastAttemptAt = 0, nextDueAt = 0, now = 120_001))
    }

    @Test
    fun `a stopped heartbeat is not stalled`() {
        assertFalse(HeartbeatPolicy.stalled(started = false, lastAttemptAt = 0, nextDueAt = 0, now = 10_000_000))
    }

    /** A five-minute back-off is a wait, not a stall. */
    @Test
    fun `a long back-off is measured from when the next try is due`() {
        assertFalse(HeartbeatPolicy.stalled(started = true, lastAttemptAt = 0, nextDueAt = 300_000, now = 400_000))
        assertTrue(HeartbeatPolicy.stalled(started = true, lastAttemptAt = 0, nextDueAt = 300_000, now = 420_001))
    }
}

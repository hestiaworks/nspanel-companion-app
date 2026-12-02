package dev.hacompanion.panel

/**
 * What the heartbeat makes of each answer from Home Assistant.
 *
 * A 401 used to erase the panel's pairing on the spot. Home Assistant can
 * answer 401 for a few moments while it starts, before the integration has
 * loaded its registry of panels, so a power cut was enough to unpair a panel
 * and leave it asking to be paired again. The integration now says why it
 * refused, and only a refusal that names this panel as revoked or unknown is
 * allowed to unpair it. Everything else — a bad token, a 401 from an older
 * integration that gives no reason, a server error — is waited out.
 */
object HeartbeatPolicy {

    enum class Verdict {
        /** Carry on at the pace Home Assistant asks for. */
        OK,

        /** Keep the pairing, and try again after a growing wait. */
        BACK_OFF,

        /** Home Assistant says, in so many words, that this panel is not paired. */
        UNPAIR,
    }

    /** The only reasons that mean the pairing is really gone. */
    private val UNPAIRING_REASONS = setOf("revoked", "unknown_panel")

    /** First wait after a refusal; it doubles from here. */
    const val FIRST_BACKOFF_SECONDS = 15

    /** The longest wait, so a panel notices Home Assistant's return within minutes. */
    const val MAX_BACKOFF_SECONDS = 300

    /**
     * How long without an attempt, beyond when one was due, counts as stalled.
     *
     * Well past the longest ordinary gap — sixty seconds between heartbeats
     * and a thirty-second ceiling on each call — so a slow answer is never
     * mistaken for a dead loop.
     */
    const val STALL_MS = 120_000L

    fun verdict(status: Int, reason: String?): Verdict = when {
        status in 200..299 -> Verdict.OK
        status == 401 && reason in UNPAIRING_REASONS -> Verdict.UNPAIR
        else -> Verdict.BACK_OFF
    }

    /** Seconds to wait after the [failures]th refusal in a row, counting from one. */
    fun backoffSeconds(failures: Int): Int {
        var seconds = FIRST_BACKOFF_SECONDS
        repeat((failures - 1).coerceIn(0, 10)) { seconds = (seconds * 2).coerceAtMost(MAX_BACKOFF_SECONDS) }
        return seconds
    }

    /** What goes into the health journal when Home Assistant refuses. */
    fun describe(status: Int, reason: String?, retrySeconds: Int): String {
        val why = when {
            status != 401 -> "$status"
            reason.isNullOrBlank() -> "401, no reason"
            else -> "401, $reason"
        }
        return "Heartbeat refused ($why); retrying in ${retrySeconds}s"
    }

    /**
     * Whether the heartbeat loop has stopped turning.
     *
     * Measured from whichever is later, the last attempt or when the next was
     * due, so a five-minute back-off is a wait and not a stall.
     */
    fun stalled(started: Boolean, lastAttemptAt: Long, nextDueAt: Long, now: Long): Boolean =
        started && now - maxOf(lastAttemptAt, nextDueAt) > STALL_MS
}

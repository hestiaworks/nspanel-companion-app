package dev.hacompanion.panel

/**
 * What state the WiFi link is in, as far as reconnecting is concerned.
 *
 * Lost and poor are different problems. A poor link works, slowly, and is
 * worth disturbing only after a while and only a few times. A lost link does
 * not work at all, and the panel cannot tell anyone about it, so it is worth
 * trying again promptly and for as long as it lasts.
 */
enum class LinkCondition {
    /** The radio is switched off. Nobody lost anything. */
    OFF,

    /** The radio is on but not associated with any network. */
    LOST,

    /** Connected, below the threshold this panel was given. */
    POOR,

    /** Connected and good enough, or the poor-signal reconnect is off. */
    GOOD,
}

/** What to do about a lost link on a given attempt. */
enum class LostAction {
    /** Ask the supplicant to connect again. Cheap, and usually enough. */
    RECONNECT,

    /** Switch WiFi off and on again, which is the only way to clear a parked network. */
    TOGGLE,
}

/**
 * Whether to make the panel look for a better access point.
 *
 * Phones and laptops roam by themselves. This hardware often will not: after
 * a power cut it joins whichever router was already awake and stays there,
 * because Android weights holding a link it considers good enough. One panel
 * sat upstairs on a downstairs access point at -70 dBm with one at -44 in
 * range, and its own scoring preferred the near one — 100 against 44. It
 * simply never looked again.
 *
 * Reconnecting makes it choose afresh, which is the whole mechanism. The
 * judgement here is about not doing it for ever, because the app cannot tell
 * a panel that is on the wrong router from one that is merely far from the
 * only router there is: seeing what else is in range needs a location
 * permission a wall panel has no business asking for. So it tries a few
 * times, then stops and says what it found.
 */
object LinkPolicy {

    /**
     * How long a poor signal must persist before it is worth a disconnection.
     *
     * Reconnecting costs a few seconds offline, so a dip while someone walks
     * past the router is not worth acting on.
     */
    const val POOR_FOR_MS = 5L * 60 * 1000

    /**
     * Between attempts, so a panel with nothing better in range is not thrashed.
     *
     * The panel's own setting, because what counts as thrashing depends on
     * the house: ten minutes is fine where a better router usually exists,
     * an hour where it usually does not.
     */
    fun cooldownMs(layout: DashboardLayout): Long = layout.wifiReconnectEveryMinutes * 60_000L

    /** After this many, stop and report rather than reconnecting indefinitely. */
    const val MAX_ATTEMPTS = 5

    /**
     * Whether the link is worse than this panel was told to accept.
     *
     * A threshold rather than a fixed number: a healthy panel in one house
     * reads -64 and in another -75, and the point is to fire only on a link
     * worse than whatever normal is here.
     */
    fun isPoor(layout: DashboardLayout, rssiDbm: Int): Boolean =
        layout.wifiReconnectEnabled && rssiDbm < layout.wifiReconnectBelowDbm

    /**
     * Whether to force a fresh access-point selection now.
     *
     * [sinceLastAttemptMs] is simply large when nothing has been tried yet.
     */
    fun shouldReassociate(
        poorForMs: Long,
        sinceLastAttemptMs: Long,
        attempts: Int,
        cooldownMs: Long,
    ): Boolean = attempts < MAX_ATTEMPTS &&
        poorForMs >= POOR_FOR_MS &&
        sinceLastAttemptMs >= cooldownMs

    /** Whether it is time to hand the problem to a person, having tried enough. */
    fun shouldReport(attempts: Int, alreadyReported: Boolean): Boolean =
        attempts >= MAX_ATTEMPTS && !alreadyReported

    /**
     * What to tell Home Assistant when reconnecting has not helped.
     *
     * It names the reading, because "weak signal" alone gives nobody
     * anything to act on, and it says how to ask for another round without
     * needing a button of its own: saving the panel's settings republishes
     * the layout, which is what resets the count.
     */
    fun report(rssiDbm: Int, attempts: Int): String =
        "Weak WiFi signal ($rssiDbm dBm). Reconnected $attempts times without " +
            "improvement, so the panel may be out of range of a better access " +
            "point. Save this panel's settings to try again."

    /**
     * Android's reading when there is no link at all.
     *
     * It is not a signal strength. Treating it as one made a lost link look
     * like the worst possible poor one, and wait as long as a poor one does.
     */
    const val NO_SIGNAL_DBM = -127

    /**
     * How long a link must have been lost before the first attempt.
     *
     * Long enough for Android to reconnect by itself after an ordinary drop,
     * which it usually does within seconds; short enough that a panel stuck
     * after a power cut is not left alone for long.
     */
    const val LOST_FIRST_ATTEMPT_MS = 60_000L

    /**
     * Classify the link from what the radio reports.
     *
     * [supplicantCompleted] is whether the supplicant finished associating;
     * [networkId] is -1 when no saved network is in use. Any one of those, or
     * the no-signal reading, means there is no link to judge the strength of.
     */
    fun condition(
        layout: DashboardLayout,
        radioOn: Boolean,
        supplicantCompleted: Boolean,
        networkId: Int,
        rssiDbm: Int,
    ): LinkCondition = when {
        !radioOn -> LinkCondition.OFF
        !supplicantCompleted || networkId == -1 || rssiDbm <= NO_SIGNAL_DBM -> LinkCondition.LOST
        isPoor(layout, rssiDbm) -> LinkCondition.POOR
        else -> LinkCondition.GOOD
    }

    /**
     * Whether an attempt on a lost link is due.
     *
     * The first comes [LOST_FIRST_ATTEMPT_MS] after the link went; the rest
     * at the panel's interval. There is no cap, unlike the poor-signal path:
     * giving up there means telling someone, and here there is nobody to tell.
     */
    fun lostAttemptDue(
        layout: DashboardLayout,
        lostForMs: Long,
        sinceLastAttemptMs: Long,
        attempts: Int,
    ): Boolean = layout.wifiLostReconnect && when (attempts) {
        0 -> lostForMs >= LOST_FIRST_ATTEMPT_MS
        else -> sinceLastAttemptMs >= layout.wifiLostEveryMinutes * 60_000L
    }

    /**
     * Reconnect, or switch the radio off and on.
     *
     * After a few failed handshakes Android parks a saved network as
     * temporarily disabled and will not try it again for minutes, however
     * often it is asked to reconnect; an app that did not create the network
     * cannot re-enable it either. Toggling the radio is what is left. It is
     * done when the network reads as parked, on every second attempt in case
     * that could not be read, and whenever the radio is found off mid-spell.
     * The tracker only lets a spell run on with the radio off when this app
     * switched it off, so that last case is a toggle of ours that did not
     * finish, never a person's choice.
     *
     * [attempt] counts from one. [temporarilyDisabled] is null when Android
     * would not say.
     */
    fun lostAction(attempt: Int, temporarilyDisabled: Boolean?, radioOn: Boolean): LostAction =
        if (!radioOn || temporarilyDisabled == true || attempt % 2 == 0) LostAction.TOGGLE
        else LostAction.RECONNECT

    /**
     * Whether an attempt goes into the health journal.
     *
     * The journal keeps 120 entries, and an attempt every two minutes that
     * lists every saved network would push out everything else in a long
     * outage. The first five say what the outage looked like; every tenth
     * after that says it is still going on.
     */
    fun journalAttempt(attempt: Int): Boolean = attempt <= 5 || attempt % 10 == 0

    /**
     * Whether Android has parked the network that matters, or null if unknown.
     *
     * [statuses] maps each saved network's id to whether it is temporarily
     * disabled, null where that could not be read. The network that matters
     * is the one the panel was last connected to: an old one out of range
     * may be parked too, and toggling the radio over it achieves nothing.
     * When the last network is not known, or not among those saved, any
     * parked network counts, which is the best guess left.
     */
    fun parked(statuses: Map<Int, Boolean?>, lastNetworkId: Int?): Boolean? {
        if (lastNetworkId != null && statuses.containsKey(lastNetworkId)) return statuses[lastNetworkId]
        val readable = statuses.values.filterNotNull()
        return if (readable.isEmpty()) null else readable.any { it }
    }

    /** What to record when a lost link comes back. */
    fun backAfterLost(lostForMs: Long, attempts: Int): String {
        val minutes = ((lostForMs + 30_000) / 60_000).coerceAtLeast(1)
        val tries = if (attempts == 1) "1 attempt" else "$attempts attempts"
        return "WiFi back after $minutes min ($tries)"
    }
}

/**
 * Keeps count through one spell of having no link.
 *
 * Pure, so the timings can be tested without a radio: [LinkWatch] feeds it
 * what it sees and does what it is told.
 */
class LostLinkTracker {

    sealed class Step {
        object None : Step()

        /** Act now; [number] counts from one within this spell. */
        data class Attempt(val number: Int) : Step()

        /** The link is back after [lostForMs], having tried [attempts] times. */
        data class Back(val lostForMs: Long, val attempts: Int) : Step()
    }

    private var lostSince = 0L
    private var lost = false
    private var lastAttempt = 0L
    private var attempts = 0

    /** Whether a spell of having no link is under way. */
    val isLost: Boolean get() = lost

    /**
     * [ourToggle] is whether this app is the one that switched the radio
     * off, which decides what a radio found off means.
     */
    fun observe(
        condition: LinkCondition,
        now: Long,
        layout: DashboardLayout,
        ourToggle: Boolean = false,
    ): Step {
        when (condition) {
            LinkCondition.LOST -> if (!lost) {
                lost = true
                lostSince = now
                lastAttempt = 0L
                attempts = 0
                return Step.None
            }
            // The radio is off for a few seconds in the middle of our own
            // toggle, and a spell carries on through that, so a look landing
            // there neither ends it nor starts the count again. Off for any
            // other reason, a person turned WiFi off: that ends the spell, and
            // the panel does not quietly switch it back on.
            LinkCondition.OFF -> {
                if (!lost) return Step.None
                if (!ourToggle) {
                    lost = false
                    attempts = 0
                    lastAttempt = 0L
                    return Step.None
                }
            }
            LinkCondition.POOR, LinkCondition.GOOD -> {
                if (!lost) return Step.None
                lost = false
                val lostFor = now - lostSince
                val tried = attempts
                attempts = 0
                lastAttempt = 0L
                // A drop shorter than the first attempt, with nothing tried,
                // is Android reconnecting by itself. Not news.
                return if (tried > 0 || lostFor >= LinkPolicy.LOST_FIRST_ATTEMPT_MS) Step.Back(lostFor, tried)
                else Step.None
            }
        }
        val sinceLast = if (attempts == 0) Long.MAX_VALUE / 2 else now - lastAttempt
        if (!LinkPolicy.lostAttemptDue(layout, now - lostSince, sinceLast, attempts)) return Step.None
        attempts += 1
        lastAttempt = now
        return Step.Attempt(attempts)
    }
}

package dev.hacompanion.panel

import dev.hacompanion.panel.ui.notify.NotificationActions

/** Which notification screen is open over the page, if any. */
sealed interface NotificationScreen {
    object List : NotificationScreen
    data class Detail(val id: String) : NotificationScreen
}

/** Ids this panel made up itself — missed rings — which no other panel can know. */
const val LOCAL_NOTIFICATION_PREFIX = "local-"

/** How long a tapped answer may wait for Home Assistant's reply before it can be tried again. */
const val SEND_TIMEOUT_MS = 10_000L
/** How long an answered or cleared question shows its result line before it leaves the screen. */
const val RESULT_MS = 3_000L
/** How long a question stays on screen, as "Time's up", after its countdown ends. */
const val TIMES_UP_MS = 60_000L

/**
 * The store, the queue and the screen, kept in step.
 *
 * Every arrival lands in the store whatever its treatment — a suppressed one
 * goes straight to the list, which is the point of suppressing rather than
 * dropping. Only what is shown goes through the queue, and only what rings
 * makes a sound. [publish] is told after every change so the UI can redraw.
 *
 * A question — a notification with buttons — is shown until it is answered,
 * here or anywhere, cleared, or a minute past its countdown; never closed by
 * the idle countdown. Its phase travels with the sheet, and in [publish]'s
 * map for the list: an unanswered question absent from the map is open.
 */
class NotificationCenter(
    private val store: NotificationStore,
    private val publish: (
        items: List<PanelNotification>,
        showing: Showing?,
        screen: NotificationScreen?,
        phases: Map<String, QuestionPhase>,
    ) -> Unit,
    private val play: (PanelNotification) -> Unit = {},
    /** How an important notification repeats, from its own fields and the panel's settings. */
    private val repeatPlan: (PanelNotification) -> RepeatPlan? = { null },
    /** Run something later; returns how to cancel it. A Handler on the panel, a list in tests. */
    private val schedule: (Long, () -> Unit) -> (() -> Unit) = { _, _ -> {} },
    /** What a regular notification's repeat does at this hour: quiet hours apply to each one. */
    private val treat: (PanelNotification) -> Treatment = { Treatment.RING },
    /** How long a notification screen may stay untouched; null when it never closes by itself. */
    private val idleCloseMs: () -> Long? = { null },
    /** Whether this panel shares read, unread and deleted with the others. */
    private val sharing: () -> Boolean = { false },
    /** Tell the other panels; Home Assistant passes it on. */
    private val share: (action: String, ids: List<String>) -> Unit = { _, _ -> },
    /** The panel's clock, the one its countdowns are shown against. */
    private val now: () -> Long = { 0L },
    /** Send a question's answer to Home Assistant; false when there is no connection to carry it. */
    private val send: (id: String, tag: String?, action: String) -> Boolean = { _, _, _ -> false },
) : NotificationActions {

    private val queue = NotificationQueue()
    private var screen: NotificationScreen? = null

    /** The sheet whose sound is repeating, how many times it has, and how to stop it. */
    private var repeating: String? = null
    private var repeatsDone = 0
    private var cancelRepeat: (() -> Unit)? = null

    /** Unread regular notifications that will come back, by id, and how to stop each. */
    private val comingBack = mutableMapOf<String, () -> Unit>()

    /** How to stop the countdown that closes an untouched notification screen. */
    private var cancelIdle: (() -> Unit)? = null
    /** What the running countdown is for: the open screen and the sheet on top. */
    private var idleFor: Pair<NotificationScreen?, String?>? = null
    /** The time the running countdown was given; a touch reuses it rather than reading settings again. */
    private var idleMs: Long? = null

    /** Questions not open: sending, failed, or closing. */
    private val phases = mutableMapOf<String, QuestionPhase>()
    /** How to stop each question's wait for a reply to its answer. */
    private val replyWait = mutableMapOf<String, () -> Unit>()
    /** How to stop each question's leaving: its result shown, or its time up. */
    private val leaving = mutableMapOf<String, () -> Unit>()

    fun items(): List<PanelNotification> = store.items()

    fun receive(item: PanelNotification, treatment: Treatment) {
        // A tag names one question: the one it replaces is gone, timers and all.
        item.tag?.let { tag -> store.idsWithTag(tag).filter { it != item.id }.forEach { forgetQuestion(it); queue.forget(it) } }
        forgetQuestion(item.id)
        store.add(item)
        // Delivered after its time ran out: it is for the list, not the room.
        if (item.isQuestion && timeOver(item)) {
            queue.forget(item.id)
            changed()
            return
        }
        if (treatment != Treatment.SUPPRESS) queue.arrive(item)
        if (item.isQuestion && treatment != Treatment.SUPPRESS) leaveWhenTimeIsUp(item)
        if (treatment == Treatment.RING) play(item)
        changed()
        // Another important one arriving with a sound restarts the count for the
        // sheet on screen: the room has just been told again that something waits.
        if (item.important && treatment == Treatment.RING) syncRepeats(restart = true)
        // One that arrived straight to the list stays there: it was not shown,
        // so there is nothing to show again.
        if (!item.important && treatment != Treatment.SUPPRESS) comeBackLater(item, done = 0)
    }

    /** Bring an unread regular notification's banner back, as its plan says. */
    private fun comeBackLater(item: PanelNotification, done: Int) {
        val plan = repeatPlan(item) ?: return
        if (plan.everyMs <= 0) return
        comingBack.remove(item.id)?.invoke()
        comingBack[item.id] = schedule(plan.everyMs) {
            comingBack.remove(item.id)
            if (store.find(item.id)?.read != false) return@schedule
            // Quiet hours are judged at each return, not at arrival.
            when (treat(item)) {
                Treatment.RING -> { queue.arrive(item); play(item) }
                Treatment.SILENT -> queue.arrive(item)
                Treatment.SUPPRESS -> Unit
            }
            changed()
            if (plan.times == 0 || done + 1 < plan.times) comeBackLater(item, done + 1)
        }
    }

    private fun stopComingBack(id: String? = null) {
        if (id == null) {
            comingBack.values.forEach { it() }
            comingBack.clear()
        } else {
            comingBack.remove(id)?.invoke()
        }
    }

    /** Its countdown has run out: the buttons are off, and it rings no more. */
    private fun timeUp(item: PanelNotification): Boolean =
        item.countdownUntilMs?.let { now() >= it } ?: false

    /** A minute past its countdown; never for a question without one. */
    private fun timeOver(item: PanelNotification): Boolean =
        item.countdownUntilMs?.let { now() >= it + TIMES_UP_MS } ?: false

    /** Off the screen a minute after "Time's up", into the list unanswered. */
    private fun leaveWhenTimeIsUp(item: PanelNotification) {
        val until = item.countdownUntilMs ?: return
        leaving[item.id] = schedule((until + TIMES_UP_MS - now()).coerceAtLeast(0L)) {
            leaving.remove(item.id)
            replyWait.remove(item.id)?.invoke()
            phases.remove(item.id)
            offScreen(item.id)
            changed()
        }
    }

    /** As if it were answered on the sheet: the next one counts on from it. */
    private fun offScreen(id: String) {
        if ((queue.showing() as? Showing.Sheet)?.item?.id == id) queue.answerSheet() else queue.forget(id)
    }

    /** Everything kept for a question: its phase and every timer it has running. */
    private fun forgetQuestion(id: String) {
        replyWait.remove(id)?.invoke()
        leaving.remove(id)?.invoke()
        phases.remove(id)
    }

    /**
     * A button tapped on a question, on its sheet or its screen. Sent once:
     * a tap while one is on its way, or after it is answered or out of time,
     * does nothing.
     */
    override fun answerAction(id: String, action: String) {
        val item = store.find(id) ?: return
        if (!item.isQuestion || item.result != null || item.buttons.none { it.action == action }) return
        if (timeUp(item)) return
        val phase = phases[id] ?: QuestionPhase.Open
        if (phase != QuestionPhase.Open && phase != QuestionPhase.Failed) return
        if (send(id, item.tag, action)) {
            phases[id] = QuestionPhase.Sending(action)
            replyWait[id] = schedule(SEND_TIMEOUT_MS) {
                replyWait.remove(id)
                if (phases[id] is QuestionPhase.Sending) {
                    phases[id] = QuestionPhase.Failed
                    changed()
                }
            }
        } else {
            phases[id] = QuestionPhase.Failed
        }
        changed()
    }

    /** Home Assistant took an answer, from this panel or another: every panel closes it. */
    fun applyAnswered(answered: Answered) {
        val item = store.find(answered.id) ?: return
        // The first result stands; a later word about the same question changes nothing.
        if (item.result != null) return
        close(item.id, answered.line(), showFor = true)
        changed()
    }

    /** A question went away without this panel answering it. */
    fun applyCleared(cleared: Cleared) {
        val open = store.idsWithTag(cleared.tag).filter { store.find(it)?.result == null }
        if (open.isEmpty()) return
        open.forEach { close(it, cleared.result ?: "Answered elsewhere", showFor = cleared.result != null) }
        changed()
    }

    /** Answered in the list; on screen, [line] for [RESULT_MS] when [showFor], else gone at once. */
    private fun close(id: String, line: String, showFor: Boolean) {
        forgetQuestion(id)
        store.markAnswered(id, line)
        stopComingBack(id)
        if (showFor && queue.holds(id)) {
            phases[id] = QuestionPhase.Closing(line)
            leaving[id] = schedule(RESULT_MS) {
                leaving.remove(id)
                phases.remove(id)
                offScreen(id)
                changed()
            }
        } else {
            offScreen(id)
        }
    }

    /** A person did this here: the other panels that share do the same. */
    private fun tell(action: String, ids: List<String>) {
        val known = ids.filterNot { it.startsWith(LOCAL_NOTIFICATION_PREFIX) }
        if (known.isNotEmpty() && sharing()) share(action, known)
    }

    /**
     * Another panel did this. Applied to the ids this panel has, and never
     * told back: an action that echoed would bounce between panels forever.
     */
    fun applyShared(action: String, ids: List<String>) {
        if (!sharing()) return
        val here = ids.filter { store.find(it) != null }
        if (here.isEmpty()) return
        when (action) {
            // Read is not answered: a question waiting for its answer stays on screen.
            "read" -> here.forEach {
                store.markRead(it); stopComingBack(it)
                if (store.find(it)?.let { item -> item.isQuestion && item.result == null } != true) queue.forget(it)
            }
            // Back in the list and on the badge; not shown or rung again.
            "unread" -> here.forEach { store.markUnread(it) }
            "delete" -> here.forEach { store.delete(it); stopComingBack(it); forgetQuestion(it); queue.forget(it) }
            else -> return
        }
        changed()
    }

    /**
     * Redraw from what is stored, after a restart: a question still waiting
     * goes back on screen, oldest first, without ringing — one within its
     * countdown, or one without a countdown that nobody has read. It would
     * otherwise sit in the list while its time ran out.
     */
    fun restore() {
        store.items().asReversed()
            // One that quiet hours keep in the list stays there: a restart is not a reason to show it.
            .filter { it.isQuestion && it.result == null && waiting(it) && treat(it) != Treatment.SUPPRESS }
            .forEach { queue.arrive(it); leaveWhenTimeIsUp(it) }
        changed()
    }

    private fun waiting(item: PanelNotification): Boolean =
        if (item.countdownUntilMs != null) !timeUp(item) else !item.read

    override fun openNotifications() {
        queue.clearBanners()
        screen = NotificationScreen.List
        changed()
    }

    override fun closeNotifications() {
        screen = null
        changed()
    }

    override fun openNotification(id: String) {
        store.markRead(id)
        stopComingBack(id)
        queue.forget(id)
        screen = NotificationScreen.Detail(id)
        changed()
        tell("read", listOf(id))
    }

    override fun backToList() {
        screen = NotificationScreen.List
        changed()
    }

    /** Closed either way, a banner's notification stays unread. */
    override fun closeBanner(id: String) {
        queue.forget(id)
        changed()
    }

    override fun answerSheet(id: String, read: Boolean) {
        if (read) store.markRead(id)
        if ((queue.showing() as? Showing.Sheet)?.item?.id == id) queue.answerSheet() else queue.forget(id)
        changed()
        if (read) tell("read", listOf(id))
    }

    override fun markAllRead() {
        val unread = store.items().filterNot { it.read }.map { it.id }
        store.markAllRead()
        stopComingBack()
        changed()
        tell("read", unread)
    }

    override fun clearAll() {
        val all = store.items().map { it.id }
        store.clearAll()
        stopComingBack()
        all.forEach(::forgetQuestion)
        queue.forgetAll()
        changed()
        tell("delete", all)
    }

    override fun markUnread(id: String) {
        store.markUnread(id)
        screen = NotificationScreen.List
        changed()
        tell("unread", listOf(id))
    }

    override fun deleteNotification(id: String) {
        store.delete(id)
        stopComingBack(id)
        forgetQuestion(id)
        queue.forget(id)
        screen = NotificationScreen.List
        changed()
        tell("delete", listOf(id))
    }

    private fun changed() {
        // A detail screen whose notification has gone falls back to the list.
        val open = screen
        if (open is NotificationScreen.Detail && store.find(open.id) == null) screen = NotificationScreen.List
        publish(store.items(), showing(), screen, phases.toMap())
        syncRepeats()
        syncIdle()
    }

    /** What the queue shows, with a question's phase on its sheet. */
    private fun showing(): Showing? {
        val showing = queue.showing()
        if (showing !is Showing.Sheet || !showing.item.isQuestion) return showing
        return showing.copy(phase = phases[showing.item.id] ?: QuestionPhase.Open)
    }

    /** The sheet on screen, unless it is a question: those wait for an answer, not a touch. */
    private fun idleSheet(): String? =
        (queue.showing() as? Showing.Sheet)?.item?.takeUnless { it.isQuestion }?.id

    /** Someone touched the panel: whatever is open gets its full time again. */
    fun touched() {
        if (cancelIdle != null) syncIdle(restart = true)
    }

    /**
     * Keep a countdown running while the list, an opened notification or an
     * important sheet is on screen, and none while nothing is. A banner has
     * its own timer and is left to it.
     *
     * Whatever newly comes on screen gets the full time: a sheet that rang
     * into a list left open must not be closed, as LATER, seconds later.
     * A question sheet does not count: it is never closed for want of a touch.
     */
    private fun syncIdle(restart: Boolean = false) {
        val sheet = idleSheet()
        if (screen == null && sheet == null) {
            cancelIdle?.invoke(); cancelIdle = null; idleFor = null
            return
        }
        val showingNow = screen to sheet
        if (cancelIdle != null && !restart && showingNow == idleFor) return
        val sameScreen = cancelIdle != null && showingNow == idleFor
        idleFor = showingNow
        cancelIdle?.invoke(); cancelIdle = null
        // Settings are read when something comes on screen; every tap on an
        // open list would otherwise parse the whole layout again.
        val ms = (if (sameScreen) idleMs else null) ?: idleCloseMs() ?: return
        idleMs = ms
        cancelIdle = schedule(ms) {
            cancelIdle = null
            closeWhenIdle()
        }
    }

    /** As if X were tapped on the screen, and LATER on the sheet — unless the sheet is a question. */
    private fun closeWhenIdle() {
        screen = null
        if (idleSheet() != null) queue.answerSheet()
        changed()
    }

    /**
     * Keep the repeat cycle on whichever sheet is showing.
     *
     * A sheet that leaves the screen — GOT IT, LATER, deleted — takes its
     * cycle with it; the next sheet starts its own. So does a question once
     * it is answered, though its result is still on screen, or once its time
     * is up, though "Time's up" is.
     */
    private fun syncRepeats(restart: Boolean = false) {
        val sheet = (queue.showing() as? Showing.Sheet)
            ?.takeUnless { phases[it.item.id] is QuestionPhase.Closing || timeUp(it.item) }
        val id = sheet?.item?.id
        if (!restart && id == repeating) return
        cancelRepeat?.invoke()
        cancelRepeat = null
        repeating = id
        repeatsDone = 0
        val item = sheet?.item ?: return
        val plan = repeatPlan(item) ?: return
        if (plan.everyMs > 0) repeatLater(item, plan)
    }

    private fun repeatLater(item: PanelNotification, plan: RepeatPlan) {
        cancelRepeat = schedule(plan.everyMs) {
            cancelRepeat = null
            if (repeating != item.id || timeUp(item)) return@schedule
            // Quiet hours are judged at each repeat: a question shown silently at night stays silent.
            if (treat(item) == Treatment.RING) play(item)
            repeatsDone += 1
            if (plan.times == 0 || repeatsDone < plan.times) repeatLater(item, plan)
        }
    }
}

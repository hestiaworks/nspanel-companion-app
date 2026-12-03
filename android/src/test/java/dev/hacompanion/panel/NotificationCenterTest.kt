package dev.hacompanion.panel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The store, the queue and the screen moving together. */
class NotificationCenterTest {

    private class Memory : NotificationStorage {
        var text: String? = null
        override fun read(): String? = text
        override fun write(text: String) { this.text = text }
    }

    private var showing: Showing? = null
    private var screen: NotificationScreen? = null
    private var phases: Map<String, QuestionPhase> = emptyMap()
    private val played = mutableListOf<String>()
    private val sent = mutableListOf<String>()
    /** Whether the socket takes what is sent. */
    private var connected = true
    private val store = NotificationStore(Memory())
    private val clock = Clock()
    private var now: Long
        get() = clock.now
        set(value) { clock.now = value }
    private fun runScheduled(ms: Long) = clock.advance(ms)

    private fun center(idleCloseMs: Long? = null, repeat: RepeatPlan? = null) = NotificationCenter(
        store, { _, s, sc, ph -> showing = s; screen = sc; phases = ph }, { played += it.id },
        repeatPlan = { if (it.important) repeat else null },
        schedule = clock::schedule, idleCloseMs = { idleCloseMs },
        now = { clock.now }, send = { _, _, action -> sent += action; connected },
    )
    private val center = center()

    private fun note(id: String, important: Boolean = false) =
        PanelNotification(id = id, title = id, message = "m", important = important, at = 0L)

    private fun question(id: String, until: Long? = null, tag: String = "t") = PanelNotification(
        id = id, title = id, message = "m", important = true, at = 0L, tag = tag,
        buttons = listOf(NotificationButton("KEEP", "Keep on", "primary"), NotificationButton("OFF", "Turn off", "destructive")),
        countdownUntilMs = until, countdownLabel = until?.let { "Turns off in" },
    )

    @Test fun `a question is not closed by the idle countdown`() {
        center(idleCloseMs = 60_000).receive(question("q"), Treatment.RING); runScheduled(60_000)
        assertEquals("q", (showing as Showing.Sheet).item.id)
    }

    @Test fun `an open list over a question closes when idle, the question stays`() {
        val center = center(idleCloseMs = 60_000)
        center.openNotifications(); center.receive(question("q"), Treatment.RING); runScheduled(60_000)
        assertNull(screen); assertEquals("q", (showing as Showing.Sheet).item.id)
    }

    @Test fun `a question on screen starts open`() {
        center.receive(question("q"), Treatment.RING)
        assertEquals(QuestionPhase.Open, (showing as Showing.Sheet).phase)
        assertEquals(listOf("q"), played)
    }

    @Test fun `an ordinary sheet has no phase`() {
        center.receive(note("x", important = true), Treatment.RING)
        assertNull((showing as Showing.Sheet).phase)
    }

    @Test fun `a tap sends the action and shows it sending`() {
        center.receive(question("q"), Treatment.RING); center.answerAction("q", "KEEP")
        assertEquals(listOf("KEEP"), sent)
        assertEquals(QuestionPhase.Sending("KEEP"), (showing as Showing.Sheet).phase)
    }

    @Test fun `a second tap while sending sends nothing`() {
        center.receive(question("q"), Treatment.RING); center.answerAction("q", "KEEP"); center.answerAction("q", "OFF")
        assertEquals(listOf("KEEP"), sent)
    }

    @Test fun `no reply in ten seconds lets it be tried again`() {
        center.receive(question("q"), Treatment.RING); center.answerAction("q", "KEEP"); runScheduled(10_000)
        assertEquals(QuestionPhase.Failed, phases["q"]); center.answerAction("q", "OFF"); assertEquals(listOf("KEEP", "OFF"), sent)
    }

    @Test fun `no connection fails at once`() {
        connected = false
        center.receive(question("q"), Treatment.RING); center.answerAction("q", "KEEP")
        assertEquals(QuestionPhase.Failed, phases["q"])
    }

    @Test fun `a reply before the timeout is never turned into a failure`() {
        center.receive(question("q"), Treatment.RING); center.answerAction("q", "KEEP")
        center.applyAnswered(Answered("q", "t", "KEEP", "Keep on", "Kitchen panel", false, null))
        runScheduled(10_000)
        assertNull(showing); assertTrue(phases.isEmpty())
        assertEquals("Keep on · answered on Kitchen panel", store.find("q")!!.result)
    }

    @Test fun `an action the question does not offer is not sent`() {
        center.receive(question("q"), Treatment.RING); center.answerAction("q", "SELF_DESTRUCT")
        assertTrue(sent.isEmpty())
    }

    @Test fun `once time is up a tap sends nothing`() {
        now = 0; center.receive(question("q", until = 5_000), Treatment.RING); runScheduled(5_000)
        center.answerAction("q", "KEEP")
        assertTrue(sent.isEmpty())
    }

    @Test fun `an answer shows its line for three seconds then the list has it`() {
        center.receive(question("q"), Treatment.RING)
        center.applyAnswered(Answered("q", "t", "KEEP", "Keep on", "Kitchen panel", false, null))
        assertEquals(QuestionPhase.Closing("Keep on · answered on Kitchen panel"), (showing as Showing.Sheet).phase)
        runScheduled(3_000); assertNull(showing); assertEquals("Keep on · answered on Kitchen panel", store.find("q")!!.result)
    }

    @Test fun `an answered question takes no more taps`() {
        center.receive(question("q"), Treatment.RING)
        center.applyAnswered(Answered("q", "t", "KEEP", "Keep on", "Kitchen panel", false, null))
        center.answerAction("q", "OFF")
        assertTrue(sent.isEmpty())
    }

    @Test fun `an answer for a question this panel does not hold changes nothing`() {
        center.receive(question("q"), Treatment.RING)
        center.applyAnswered(Answered("other", "t", "KEEP", "Keep on", "Kitchen panel", false, null))
        assertEquals(QuestionPhase.Open, (showing as Showing.Sheet).phase)
        assertNull(store.find("q")!!.result)
    }

    @Test fun `a clear after an answer keeps the first result`() {
        center.receive(question("q"), Treatment.RING)
        center.applyAnswered(Answered("q", "t", "KEEP", "Keep on", "Kitchen panel", false, null))
        center.applyCleared(Cleared("t", "Kept on — answered on iPhone"))
        assertEquals("Keep on · answered on Kitchen panel", store.find("q")!!.result)
        assertEquals(QuestionPhase.Closing("Keep on · answered on Kitchen panel"), (showing as Showing.Sheet).phase)
    }

    @Test fun `a clear with a result shows it for three seconds`() {
        center.receive(question("q"), Treatment.RING)
        center.applyCleared(Cleared("t", "Kept on — answered on iPhone"))
        assertEquals(QuestionPhase.Closing("Kept on — answered on iPhone"), (showing as Showing.Sheet).phase)
        runScheduled(3_000); assertNull(showing)
        assertEquals("Kept on — answered on iPhone", store.find("q")!!.result)
    }

    @Test fun `a clear without a result closes it at once`() {
        center.receive(question("q"), Treatment.RING)
        center.applyCleared(Cleared("t", null))
        assertNull(showing); assertEquals("Answered elsewhere", store.find("q")!!.result)
    }

    @Test fun `a clear for a tag this panel does not hold changes nothing`() {
        center.receive(question("q"), Treatment.RING)
        center.applyCleared(Cleared("other", null))
        assertEquals("q", (showing as Showing.Sheet).item.id); assertNull(store.find("q")!!.result)
    }

    @Test fun `times up then a minute later it moves to the list`() {
        now = 0; center.receive(question("q", until = 5_000), Treatment.RING); runScheduled(65_000)
        assertNull(showing); assertNull(store.find("q")!!.result)
    }

    @Test fun `a question quiet hours keep in the list stays there after a restart`() {
        now = 0
        store.add(question("q", until = 60_000))
        NotificationCenter(
            store, { _, s, sc, ph -> showing = s; screen = sc; phases = ph }, { played += it.id },
            repeatPlan = { null }, schedule = clock::schedule, idleCloseMs = { null },
            treat = { Treatment.SUPPRESS },
            now = { clock.now }, send = { _, _, _ -> true },
        ).restore()
        assertNull(showing)
        assertTrue(played.isEmpty())
        assertEquals("q", store.find("q")!!.id)
    }

    @Test fun `a question shown silently at night does not ring again`() {
        now = 0
        NotificationCenter(
            store, { _, s, sc, ph -> showing = s; screen = sc; phases = ph }, { played += it.id },
            repeatPlan = { RepeatPlan(everyMs = 2_000, times = 0) },
            schedule = clock::schedule, idleCloseMs = { null },
            treat = { Treatment.SILENT },
            now = { clock.now }, send = { _, _, _ -> true },
        ).receive(question("q", until = 60_000), Treatment.SILENT)
        repeat(5) { runScheduled(2_000) }
        assertTrue(played.isEmpty())
        assertEquals("q", (showing as Showing.Sheet).item.id)
    }

    @Test fun `still on screen until the minute after time is up has passed`() {
        now = 0; center.receive(question("q", until = 5_000), Treatment.RING); runScheduled(64_999)
        assertEquals("q", (showing as Showing.Sheet).item.id)
    }

    @Test fun `a question stops ringing again once its time is up`() {
        now = 0
        center(repeat = RepeatPlan(everyMs = 2_000, times = 0)).receive(question("q", until = 5_000), Treatment.RING)
        repeat(2) { runScheduled(2_000) }; assertEquals(listOf("q", "q", "q"), played)
        repeat(10) { runScheduled(2_000) }; assertEquals(listOf("q", "q", "q"), played)
        assertEquals("q", (showing as Showing.Sheet).item.id)
    }

    @Test fun `a newer sheet with the same tag takes the older one's place in the queue`() {
        center.receive(note("a", important = true).copy(tag = "door"), Treatment.RING)
        center.receive(note("b", important = true).copy(tag = "door"), Treatment.RING)
        assertEquals(Showing.Sheet(note("b", important = true).copy(tag = "door"), 1, 1), showing)
        center.answerSheet("b", read = true)
        assertNull(showing)
    }

    // A restart is a new center over what the store kept.
    @Test fun `after a restart an open question within its countdown is back on screen, silently`() {
        store.add(question("q", until = 30_000)); now = 10_000; center().restore()
        assertEquals(Showing.Sheet(question("q", until = 30_000), 1, 1, QuestionPhase.Open), showing)
        assertTrue(played.isEmpty())
    }

    @Test fun `after a restart a restored question still leaves a minute after its time is up`() {
        store.add(question("q", until = 30_000)); now = 10_000; center().restore(); runScheduled(79_999)
        assertEquals("q", (showing as Showing.Sheet).item.id)
        runScheduled(1); assertNull(showing)
    }

    @Test fun `after a restart a question within its countdown is back even when it was read`() {
        store.add(question("q", until = 30_000)); store.markRead("q"); now = 10_000; center().restore()
        assertEquals("q", (showing as Showing.Sheet).item.id)
    }

    @Test fun `after a restart a question past its countdown stays in the list`() {
        store.add(question("q", until = 30_000)); now = 30_000; center().restore()
        assertNull(showing)
    }

    @Test fun `after a restart an unread question without a countdown is back, a read one is not`() {
        store.add(question("a", tag = "a")); store.add(question("b", tag = "b")); store.markRead("b")
        center().restore()
        assertEquals(Showing.Sheet(question("a", tag = "a"), 1, 1, QuestionPhase.Open), showing)
        assertTrue(played.isEmpty())
    }

    @Test fun `after a restart answered questions and plain notifications are not shown again`() {
        store.add(question("q")); store.markAnswered("q", "Keep on"); store.markUnread("q")
        store.add(note("x", important = true)); store.add(note("y"))
        center().restore()
        assertNull(showing)
    }

    @Test fun `after a restart questions come back oldest first`() {
        store.add(question("a", tag = "a")); store.add(question("b", tag = "b"))
        center().restore()
        assertEquals(Showing.Sheet(question("a", tag = "a"), 1, 2, QuestionPhase.Open), showing)
    }

    @Test fun `a question delivered after its time went by goes straight to the list`() {
        now = 70_000; center.receive(question("q", until = 5_000), Treatment.RING)
        assertNull(showing); assertTrue(played.isEmpty()); assertNull(store.find("q")!!.result)
    }

    @Test fun `answered before time is up, it is not removed twice`() {
        now = 0
        center.receive(question("q", until = 5_000), Treatment.RING)
        center.receive(question("r", until = 5_000, tag = "u"), Treatment.RING)
        center.applyAnswered(Answered("q", "t", "KEEP", "Keep on", "Kitchen panel", false, null))
        runScheduled(3_000)
        assertEquals(Showing.Sheet(question("r", until = 5_000, tag = "u"), 2, 2, QuestionPhase.Open), showing)
        runScheduled(62_000); assertNull(showing)
    }

    @Test fun `a new question with the same tag takes the old one's place`() {
        center.receive(question("q1"), Treatment.RING); center.answerAction("q1", "KEEP")
        center.receive(question("q2"), Treatment.RING); runScheduled(10_000)
        assertEquals(listOf("q2"), store.items().map { it.id })
        assertEquals(QuestionPhase.Open, (showing as Showing.Sheet).phase)
        assertEquals("q2", (showing as Showing.Sheet).item.id)
        assertEquals(setOf<String>(), phases.keys)
    }

    @Test
    fun `a suppressed notification goes straight to the list`() {
        center.receive(note("a"), Treatment.SUPPRESS)
        assertNull(showing)
        assertEquals(1, store.unreadCount())
        assertTrue(played.isEmpty())
    }

    @Test
    fun `a silent notification shows without a sound`() {
        center.receive(note("a"), Treatment.SILENT)
        assertTrue(showing is Showing.Banner)
        assertTrue(played.isEmpty())
    }

    @Test
    fun `a ringing notification plays`() {
        center.receive(note("a"), Treatment.RING)
        assertEquals(listOf("a"), played)
    }

    @Test
    fun `a closed banner stays unread`() {
        center.receive(note("a"), Treatment.RING)
        center.closeBanner("a")
        assertNull(showing)
        assertEquals(1, store.unreadCount())
    }

    @Test
    fun `tapping a banner opens it and marks it read`() {
        center.receive(note("a"), Treatment.RING)
        center.openNotification("a")
        assertEquals(NotificationScreen.Detail("a"), screen)
        assertEquals(0, store.unreadCount())
        assertNull(showing)
    }

    @Test
    fun `later leaves it unread, got it marks it read`() {
        center.receive(note("x", important = true), Treatment.RING)
        center.receive(note("y", important = true), Treatment.RING)
        center.answerSheet("x", read = false)
        assertEquals(Showing.Sheet(note("y", important = true), position = 2, of = 2), showing)
        center.answerSheet("y", read = true)
        assertNull(showing)
        assertEquals(1, store.unreadCount())
    }

    @Test
    fun `deleting the open one returns to the list`() {
        center.receive(note("a"), Treatment.RING)
        center.openNotification("a")
        center.deleteNotification("a")
        assertEquals(NotificationScreen.List, screen)
        assertEquals(0, store.items().size)
    }
}

/** An unanswered important notification ringing again, and stopping. */
class NotificationRepeatTest {

    private class Memory : NotificationStorage {
        var text: String? = null
        override fun read(): String? = text
        override fun write(text: String) { this.text = text }
    }

    /** A clock that runs only when told to: each step fires the next scheduled call. */
    private val timers = mutableListOf<Pair<Long, () -> Unit>>()
    private fun tick() { timers.removeAt(0).second() }

    private val played = mutableListOf<String>()
    private fun center(plan: RepeatPlan?) = NotificationCenter(
        NotificationStore(Memory()), { _, _, _, _ -> }, { played += it.id },
        repeatPlan = { if (it.important) plan else null },
        schedule = { delay, run ->
            val entry = delay to run
            timers += entry
            ({ timers.remove(entry) })
        },
    )

    private fun important(id: String) =
        PanelNotification(id = id, title = id, message = "m", important = true, at = 0L)

    @Test
    fun `it rings again the set number of times, then stops`() {
        val center = center(RepeatPlan(everyMs = 30_000, times = 2))
        center.receive(important("x"), Treatment.RING)
        assertEquals(30_000L, timers.single().first)
        tick(); tick()
        assertEquals(listOf("x", "x", "x"), played)
        assertTrue(timers.isEmpty())
    }

    @Test
    fun `until answered keeps going`() {
        val center = center(RepeatPlan(everyMs = 60_000, times = 0))
        center.receive(important("x"), Treatment.RING)
        repeat(12) { tick() }
        assertEquals(13, played.size)
        assertEquals(1, timers.size)
    }

    @Test
    fun `got it stops the repeats`() {
        val center = center(RepeatPlan(everyMs = 30_000, times = 0))
        center.receive(important("x"), Treatment.RING)
        center.answerSheet("x", read = true)
        assertTrue(timers.isEmpty())
    }

    @Test
    fun `later stops them too`() {
        val center = center(RepeatPlan(everyMs = 30_000, times = 0))
        center.receive(important("x"), Treatment.RING)
        center.answerSheet("x", read = false)
        assertTrue(timers.isEmpty())
    }

    @Test
    fun `the next sheet starts its own cycle`() {
        val center = center(RepeatPlan(everyMs = 30_000, times = 1))
        center.receive(important("x"), Treatment.RING)
        center.receive(important("y"), Treatment.RING)
        center.answerSheet("x", read = true)
        tick()
        assertEquals(listOf("x", "y", "y"), played)
    }

    @Test
    fun `a new important arrival restarts the count for the one showing`() {
        val center = center(RepeatPlan(everyMs = 30_000, times = 1))
        center.receive(important("x"), Treatment.RING)
        center.receive(important("y"), Treatment.RING)
        assertEquals(1, timers.size)
        tick()
        assertEquals(listOf("x", "y", "x"), played)
    }

    @Test
    fun `no plan, no repeats`() {
        val center = center(null)
        center.receive(important("x"), Treatment.RING)
        assertTrue(timers.isEmpty())
    }
}

/** A regular notification coming back, banner and all, while it is unread. */
class NormalRepeatTest {

    private class Memory : NotificationStorage {
        var text: String? = null
        override fun read(): String? = text
        override fun write(text: String) { this.text = text }
    }

    private val timers = mutableListOf<Pair<Long, () -> Unit>>()
    private fun tick() { timers.removeAt(0).second() }
    private val played = mutableListOf<String>()
    private var showing: Showing? = null
    private var quiet = Treatment.RING
    private val store = NotificationStore(Memory())

    private fun center(plan: RepeatPlan?) = NotificationCenter(
        store, { _, s, _, _ -> showing = s }, { played += it.id },
        repeatPlan = { if (!it.important) plan else null },
        schedule = { delay, run ->
            val entry = delay to run
            timers += entry
            ({ timers.remove(entry) })
        },
        treat = { quiet },
    )

    private fun normal(id: String) = PanelNotification(id = id, title = id, message = "m", important = false, at = 0L)

    @Test
    fun `an unread banner comes back with its sound`() {
        val center = center(RepeatPlan(everyMs = 60_000, times = 2))
        center.receive(normal("a"), Treatment.RING)
        center.closeBanner("a")
        tick()
        assertEquals(Showing.Banner(normal("a"), more = 0), showing)
        assertEquals(listOf("a", "a"), played)
        center.closeBanner("a")
        tick()
        assertEquals(listOf("a", "a", "a"), played)
        assertTrue(timers.isEmpty())
    }

    @Test
    fun `reading it stops the repeats`() {
        val center = center(RepeatPlan(everyMs = 60_000, times = 0))
        center.receive(normal("a"), Treatment.RING)
        center.openNotification("a")
        assertTrue(timers.isEmpty())
    }

    @Test
    fun `deleting or clearing stops them too`() {
        val center = center(RepeatPlan(everyMs = 60_000, times = 0))
        center.receive(normal("a"), Treatment.RING)
        center.receive(normal("b"), Treatment.RING)
        center.deleteNotification("a")
        assertEquals(1, timers.size)
        center.clearAll()
        assertTrue(timers.isEmpty())
    }

    @Test
    fun `in quiet hours a repeat shows without sound, or not at all`() {
        val center = center(RepeatPlan(everyMs = 60_000, times = 0))
        center.receive(normal("a"), Treatment.RING)
        center.closeBanner("a")
        quiet = Treatment.SILENT
        tick()
        assertEquals(Showing.Banner(normal("a"), more = 0), showing)
        assertEquals(listOf("a"), played)
        center.closeBanner("a")
        quiet = Treatment.SUPPRESS
        tick()
        assertNull(showing)
        assertEquals(listOf("a"), played)
        assertEquals(1, timers.size)
    }

    @Test
    fun `one that arrived suppressed does not start repeating`() {
        val center = center(RepeatPlan(everyMs = 60_000, times = 0))
        center.receive(normal("a"), Treatment.SUPPRESS)
        assertTrue(timers.isEmpty())
    }
}


/** A clock a test turns by hand: what is due runs, in order. */
private class Clock {
    var now = 0L
    private val due = mutableListOf<Pair<Long, () -> Unit>>()
    fun schedule(delay: Long, run: () -> Unit): () -> Unit {
        val entry = now + delay to run
        due += entry
        return { due.remove(entry) }
    }
    fun advance(ms: Long) {
        now += ms
        while (true) {
            val next = due.filter { it.first <= now }.minByOrNull { it.first } ?: return
            due.remove(next); next.second()
        }
    }
}

/** Notification screens that close when nobody touches them. */
class NotificationIdleCloseTest {

    private class Memory : NotificationStorage {
        var text: String? = null
        override fun read(): String? = text
        override fun write(text: String) { this.text = text }
    }

    private var showing: Showing? = null
    private var screen: NotificationScreen? = null
    private val played = mutableListOf<String>()
    private val store = NotificationStore(Memory())

    private fun note(id: String, important: Boolean = false) =
        PanelNotification(id = id, title = id, message = "m", important = important, at = 0L)

    private fun idleCenter(clock: Clock, ms: Long? = 60_000L) = NotificationCenter(
        store, { _, s, sc, _ -> showing = s; screen = sc }, { played += it.id },
        schedule = clock::schedule, idleCloseMs = { ms },
    )

    @Test
    fun `the list closes itself when left alone`() {
        val clock = Clock(); val center = idleCenter(clock)
        center.openNotifications()
        clock.advance(59_999); assertEquals(NotificationScreen.List, screen)
        clock.advance(1); assertNull(screen)
    }

    @Test
    fun `a touch restarts the countdown`() {
        val clock = Clock(); val center = idleCenter(clock)
        center.openNotifications()
        clock.advance(50_000); center.touched()
        clock.advance(50_000); assertEquals(NotificationScreen.List, screen)
        clock.advance(10_000); assertNull(screen)
    }

    @Test
    fun `an opened notification closes and stays read`() {
        val clock = Clock(); val center = idleCenter(clock)
        center.receive(note("a"), Treatment.SILENT)
        center.openNotification("a")
        clock.advance(60_000)
        assertNull(screen)
        assertEquals(0, store.unreadCount())
    }

    @Test
    fun `an important sheet is answered as LATER`() {
        val clock = Clock(); val center = idleCenter(clock)
        center.receive(note("x", important = true), Treatment.RING)
        clock.advance(60_000)
        assertNull(showing)
        assertEquals(1, store.unreadCount())
    }

    @Test
    fun `the next waiting sheet gets its own full countdown`() {
        val clock = Clock(); val center = idleCenter(clock)
        center.receive(note("x", important = true), Treatment.RING)
        center.receive(note("y", important = true), Treatment.RING)
        clock.advance(60_000)
        assertEquals("y", (showing as Showing.Sheet).item.id)
        clock.advance(59_999); assertEquals("y", (showing as Showing.Sheet).item.id)
        clock.advance(1); assertNull(showing)
    }

    @Test
    fun `a sheet arriving while the list is open gets a full countdown`() {
        val clock = Clock(); val center = idleCenter(clock)
        center.openNotifications()
        clock.advance(50_000)
        center.receive(note("x", important = true), Treatment.RING)
        clock.advance(59_999)
        assertEquals("x", (showing as Showing.Sheet).item.id)
        clock.advance(1)
        assertNull(showing)
    }

    @Test
    fun `a sheet revealed by another panel's read gets a full countdown`() {
        val clock = Clock()
        val center = NotificationCenter(
            store, { _, s, sc, _ -> showing = s; screen = sc }, { played += it.id },
            schedule = clock::schedule, idleCloseMs = { 60_000L }, sharing = { true },
        )
        center.receive(note("x", important = true), Treatment.RING)
        center.receive(note("y", important = true), Treatment.RING)
        clock.advance(50_000)
        center.applyShared("read", listOf("x"))
        clock.advance(59_999)
        assertEquals("y", (showing as Showing.Sheet).item.id)
        clock.advance(1)
        assertNull(showing)
    }

    @Test
    fun `a touch does not read the settings again`() {
        val clock = Clock()
        var reads = 0
        val center = NotificationCenter(
            store, { _, s, sc, _ -> showing = s; screen = sc }, { played += it.id },
            schedule = clock::schedule, idleCloseMs = { reads++; 60_000L },
        )
        center.openNotifications()
        repeat(5) { center.touched() }
        assertEquals(1, reads)
        clock.advance(59_999); assertEquals(NotificationScreen.List, screen)
        clock.advance(1); assertNull(screen)
    }

    @Test
    fun `closing by hand leaves no stray close behind`() {
        val clock = Clock(); val center = idleCenter(clock)
        center.openNotifications()
        clock.advance(30_000); center.closeNotifications()
        clock.advance(20_000); center.openNotifications()
        clock.advance(40_000); assertEquals(NotificationScreen.List, screen)
        clock.advance(20_000); assertNull(screen)
    }

    @Test
    fun `nothing closes when idle close is off`() {
        val clock = Clock(); val center = idleCenter(clock, ms = null)
        center.openNotifications()
        clock.advance(3_600_000)
        assertEquals(NotificationScreen.List, screen)
    }

    @Test
    fun `a banner alone is left to its own timer`() {
        val clock = Clock(); val center = idleCenter(clock)
        center.receive(note("a"), Treatment.SILENT)
        clock.advance(60_000)
        assertTrue(showing is Showing.Banner)
    }
}


/** Read, unread and deleted, shared with the other panels and applied from them. */
class NotificationSyncCenterTest {

    private class Memory : NotificationStorage {
        var text: String? = null
        override fun read(): String? = text
        override fun write(text: String) { this.text = text }
    }

    private var showing: Showing? = null
    private var screen: NotificationScreen? = null
    private val played = mutableListOf<String>()
    private val store = NotificationStore(Memory())
    private val shared = mutableListOf<Pair<String, List<String>>>()

    private fun note(id: String, important: Boolean = false) =
        PanelNotification(id = id, title = id, message = "m", important = important, at = 0L)

    private fun question(id: String) = note(id, important = true).copy(
        tag = "t", buttons = listOf(NotificationButton("KEEP", "Keep on", "primary")),
    )

    private fun syncCenter(on: Boolean = true, clock: Clock = Clock(), every: Long = 0L) = NotificationCenter(
        store, { _, s, sc, _ -> showing = s; screen = sc }, { played += it.id },
        repeatPlan = { if (every > 0) RepeatPlan(every, 0) else null },
        schedule = clock::schedule,
        sharing = { on }, share = { action, ids -> shared += action to ids },
    )

    @Test
    fun `opening a notification tells the other panels it was read`() {
        val center = syncCenter()
        center.receive(note("a"), Treatment.SILENT)
        center.openNotification("a")
        assertEquals(listOf("read" to listOf("a")), shared)
    }

    @Test
    fun `GOT IT, mark unread and delete are each told`() {
        val center = syncCenter()
        center.receive(note("x", important = true), Treatment.RING)
        center.answerSheet("x", read = true)
        center.markUnread("x")
        center.deleteNotification("x")
        assertEquals(listOf("read" to listOf("x"), "unread" to listOf("x"), "delete" to listOf("x")), shared)
    }

    @Test
    fun `LATER is not told`() {
        val center = syncCenter()
        center.receive(note("x", important = true), Treatment.RING)
        center.answerSheet("x", read = false)
        assertTrue(shared.isEmpty())
    }

    @Test
    fun `mark all read names only what was unread, clear all names everything`() {
        val center = syncCenter()
        center.receive(note("a"), Treatment.SUPPRESS)
        center.receive(note("b"), Treatment.SUPPRESS)
        center.openNotification("a"); shared.clear()
        center.markAllRead()
        center.clearAll()
        assertEquals(listOf("read" to listOf("b"), "delete" to listOf("b", "a")), shared)
    }

    @Test
    fun `a missed ring is never shared`() {
        val center = syncCenter()
        center.receive(note("${LOCAL_NOTIFICATION_PREFIX}1"), Treatment.SUPPRESS)
        center.openNotification("${LOCAL_NOTIFICATION_PREFIX}1")
        center.clearAll()
        assertTrue(shared.isEmpty())
    }

    @Test
    fun `nothing is told while sync is off`() {
        val center = syncCenter(on = false)
        center.receive(note("a"), Treatment.SILENT)
        center.openNotification("a")
        assertTrue(shared.isEmpty())
    }

    @Test
    fun `read elsewhere marks it read, drops its banner and stops it coming back`() {
        val clock = Clock()
        val center = syncCenter(clock = clock, every = 30_000L)
        center.receive(note("a"), Treatment.RING)
        center.applyShared("read", listOf("a"))
        assertNull(showing)
        assertEquals(0, store.unreadCount())
        played.clear(); clock.advance(120_000)
        assertTrue(played.isEmpty())
        assertTrue(shared.isEmpty())
    }

    @Test
    fun `read elsewhere takes a repeating sheet off the screen and silences it`() {
        val clock = Clock()
        val center = syncCenter(clock = clock, every = 30_000L)
        center.receive(note("x", important = true), Treatment.RING)
        center.applyShared("read", listOf("x"))
        assertNull(showing)
        played.clear(); clock.advance(120_000)
        assertTrue(played.isEmpty())
    }

    @Test
    fun `read elsewhere leaves an unanswered question on the screen`() {
        val center = syncCenter()
        center.receive(question("q"), Treatment.RING)
        center.applyShared("read", listOf("q"))
        assertEquals("q", (showing as Showing.Sheet).item.id)
        assertTrue(store.find("q")!!.read)
    }

    @Test
    fun `unread elsewhere marks it unread without showing it again`() {
        val center = syncCenter()
        center.receive(note("a"), Treatment.SUPPRESS)
        center.openNotification("a"); center.closeNotifications(); shared.clear()
        center.applyShared("unread", listOf("a"))
        assertEquals(1, store.unreadCount())
        assertNull(showing)
        assertTrue(shared.isEmpty())
    }

    @Test
    fun `deleted elsewhere goes, and an open detail falls back to the list`() {
        val center = syncCenter()
        center.receive(note("a"), Treatment.SILENT)
        center.openNotification("a"); shared.clear()
        center.applyShared("delete", listOf("a"))
        assertNull(store.find("a"))
        assertEquals(NotificationScreen.List, screen)
        assertTrue(shared.isEmpty())
    }

    @Test
    fun `ids this panel does not have are ignored`() {
        val center = syncCenter()
        center.receive(note("a"), Treatment.SUPPRESS)
        center.applyShared("delete", listOf("gone", "never"))
        center.applyShared("archive", listOf("a"))
        assertEquals(1, store.items().size)
        assertEquals(1, store.unreadCount())
    }

    @Test
    fun `a panel with sync off ignores what it is sent`() {
        val center = syncCenter(on = false)
        center.receive(note("a"), Treatment.SUPPRESS)
        center.applyShared("delete", listOf("a"))
        assertEquals(1, store.items().size)
    }
}

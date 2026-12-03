package dev.hacompanion.panel

import org.json.JSONObject

/** The three things that can make this panel make a sound. */
enum class Kind { DOORBELL, INTERCOM, NOTIFICATION, QUESTION }

/** What happens to one alert: as usual, shown without a sound, or not shown. */
enum class Treatment { RING, SILENT, SUPPRESS }

/**
 * Quiet hours, as minutes past midnight.
 *
 * The layout carries "HH:MM"; the comparison is easier on integers, and it
 * is the same shape [DisplayPolicy] uses for the screen schedule.
 */
data class DndWindow(val enabled: Boolean, val fromMinute: Int, val toMinute: Int)

/**
 * The layout's notifications block, as far as the panel needs it.
 *
 * The doorbell's and the intercom's own sounds still arrive with each ring,
 * from the fields Home Assistant writes back from this block; only their
 * quiet-hours behaviour is read from here.
 */
data class NotificationSettings(
    val dnd: DndWindow,
    val doorbellDnd: String,
    val intercomDnd: String,
    val normalDnd: String,
    val normalSound: String = "notify_soft",
    val normalVolume: Int = 60,
    val importantSound: String = "notify_alert",
    val importantVolume: Int = 80,
    /** How long a normal notification's banner stays: 3–30 s, the design's 6 by default. */
    val bannerSeconds: Int = 6,
    /** How often an unanswered important notification rings again; 0 is never. */
    val repeatEverySeconds: Int = 0,
    /** How many times it rings again; 0 is until it is answered. */
    val repeatTimes: Int = 3,
    /** How often an unread regular notification's banner comes back; 0 is never. */
    val normalRepeatEverySeconds: Int = 0,
    /** How many times it comes back; 0 is until it is read. */
    val normalRepeatTimes: Int = 3,
    /** Whether the list, an opened notification and an important sheet close when left alone. */
    val idleClose: Boolean = true,
    /** After how long: 15–300 s, a minute by default. */
    val idleCloseSeconds: Int = 60,
    /** Whether read, unread and deleted are shared with the other panels. */
    val sync: Boolean = true,
    /**
     * A notification with buttons. Until the layout has a block of its own,
     * the important settings, ringing in quiet hours: as before there was one.
     */
    val questionSound: String = importantSound,
    val questionVolume: Int = importantVolume,
    val questionRepeatEverySeconds: Int = repeatEverySeconds,
    val questionRepeatTimes: Int = repeatTimes,
    val questionDnd: String = "ring",
) {
    fun toJson(): JSONObject = JSONObject()
        .put("doorbell", JSONObject().put("dnd", doorbellDnd))
        .put("intercom", JSONObject().put("dnd", intercomDnd))
        .put("normal", JSONObject().put("sound", normalSound).put("volume", normalVolume).put("dnd", normalDnd)
            .put("duration", bannerSeconds)
            .put("repeat_every", normalRepeatEverySeconds).put("repeat_times", normalRepeatTimes))
        .put("important", JSONObject().put("sound", importantSound).put("volume", importantVolume)
            .put("repeat_every", repeatEverySeconds).put("repeat_times", repeatTimes))
        .put("dnd", JSONObject().put("enabled", dnd.enabled)
            .put("from", clock(dnd.fromMinute)).put("to", clock(dnd.toMinute)))
        .put("question", JSONObject().put("sound", questionSound).put("volume", questionVolume)
            .put("repeat_every", questionRepeatEverySeconds).put("repeat_times", questionRepeatTimes).put("dnd", questionDnd))
        .put("idle_close", idleClose).put("idle_close_seconds", idleCloseSeconds).put("sync", sync)

    companion object {
        val DEFAULT = NotificationSettings(
            dnd = DndWindow(enabled = false, fromMinute = 22 * 60, toMinute = 7 * 60),
            doorbellDnd = "ring",
            intercomDnd = "ring",
            normalDnd = "silent",
        )

        fun parse(json: JSONObject?): NotificationSettings {
            json ?: return DEFAULT
            val window = json.optJSONObject("dnd")
            val from = DisplayPolicy.minuteOfDay(window?.optString("from").orEmpty())
            val to = DisplayPolicy.minuteOfDay(window?.optString("to").orEmpty())
            val normal = json.optJSONObject("normal")
            val important = json.optJSONObject("important")
            val read = NotificationSettings(
                // A time this build cannot read switches quiet hours off:
                // guessing a window could silence a doorbell nobody meant to.
                dnd = if (from == null || to == null) DEFAULT.dnd
                else DndWindow(window?.optBoolean("enabled", false) == true, from, to),
                doorbellDnd = json.optJSONObject("doorbell")?.optString("dnd", "ring") ?: "ring",
                intercomDnd = json.optJSONObject("intercom")?.optString("dnd", "ring") ?: "ring",
                normalDnd = normal?.optString("dnd", "silent") ?: "silent",
                normalSound = normal?.optString("sound", DEFAULT.normalSound) ?: DEFAULT.normalSound,
                normalVolume = (normal?.optInt("volume", DEFAULT.normalVolume) ?: DEFAULT.normalVolume).coerceIn(0, 100),
                importantSound = important?.optString("sound", DEFAULT.importantSound) ?: DEFAULT.importantSound,
                importantVolume = (important?.optInt("volume", DEFAULT.importantVolume) ?: DEFAULT.importantVolume).coerceIn(0, 100),
                // Clamped as well as validated in Home Assistant: a layout from
                // a newer editor must not hold a banner up for a minute.
                bannerSeconds = (normal?.optInt("duration", DEFAULT.bannerSeconds) ?: DEFAULT.bannerSeconds).coerceIn(3, 30),
                repeatEverySeconds = (important?.optInt("repeat_every", 0) ?: 0).coerceAtLeast(0),
                repeatTimes = (important?.optInt("repeat_times", DEFAULT.repeatTimes) ?: DEFAULT.repeatTimes).coerceAtLeast(0),
                normalRepeatEverySeconds = (normal?.optInt("repeat_every", 0) ?: 0).coerceAtLeast(0),
                normalRepeatTimes = (normal?.optInt("repeat_times", DEFAULT.normalRepeatTimes) ?: DEFAULT.normalRepeatTimes).coerceAtLeast(0),
                idleClose = json.optBoolean("idle_close", true),
                idleCloseSeconds = json.optInt("idle_close_seconds", 60).coerceIn(15, 300),
                sync = json.optBoolean("sync", true),
            )
            // Without its own block a question keeps the important settings it was built with.
            val question = json.optJSONObject("question") ?: return read
            return read.copy(
                questionSound = question.optString("sound", read.importantSound),
                questionVolume = question.optInt("volume", read.importantVolume).coerceIn(0, 100),
                questionRepeatEverySeconds = question.optInt("repeat_every", read.repeatEverySeconds).coerceAtLeast(0),
                questionRepeatTimes = question.optInt("repeat_times", read.repeatTimes).coerceAtLeast(0),
                questionDnd = question.optString("dnd", "ring"),
            )
        }

        private fun clock(minute: Int): String = "%02d:%02d".format(minute / 60, minute % 60)
    }
}

/**
 * What the panel does with an alert, given the hour.
 *
 * Pure, so the whole table is tested away from any sound or screen.
 */
/** How an unanswered important notification rings again: every [everyMs], [times] times (0 is until answered). */
data class RepeatPlan(val everyMs: Long, val times: Int)

object NotificationPolicy {

    /** How long a notification screen may stay untouched; null when it never closes by itself. */
    fun idleCloseMs(settings: NotificationSettings): Long? =
        if (settings.idleClose) settings.idleCloseSeconds.coerceIn(15, 300) * 1000L else null

    /** How long this notification's banner stays: its own duration, or the panel's. */
    fun bannerMs(item: PanelNotification, settings: NotificationSettings): Long =
        (item.durationSeconds ?: settings.bannerSeconds).coerceIn(3, 30) * 1000L

    /**
     * Whether, and how, this notification comes back: an important one rings
     * again while unanswered, a regular one shows its banner again while
     * unread. Each by its own settings, unless the sender gave its own.
     */
    fun repeatPlan(item: PanelNotification, settings: NotificationSettings): RepeatPlan? {
        val every = item.repeatEverySeconds ?: when {
            item.isQuestion -> settings.questionRepeatEverySeconds
            item.important -> settings.repeatEverySeconds
            else -> settings.normalRepeatEverySeconds
        }
        if (every <= 0) return null
        val times = item.repeatTimes ?: when {
            item.isQuestion -> settings.questionRepeatTimes
            item.important -> settings.repeatTimes
            else -> settings.normalRepeatTimes
        }
        return RepeatPlan(everyMs = every * 1000L, times = times.coerceAtLeast(0))
    }

    /** Which of the panel's kinds a notification is: one with buttons is a question, whatever its importance. */
    fun kindOf(item: PanelNotification): Kind = if (item.isQuestion) Kind.QUESTION else Kind.NOTIFICATION

    /** The sound and volume a notification plays: the sender's sound if it named one, at its kind's volume. */
    fun sound(item: PanelNotification, settings: NotificationSettings): Pair<String, Int> = when {
        item.isQuestion -> (item.sound ?: settings.questionSound) to settings.questionVolume
        item.important -> (item.sound ?: settings.importantSound) to settings.importantVolume
        else -> (item.sound ?: settings.normalSound) to settings.normalVolume
    }

    fun treatment(kind: Kind, important: Boolean, settings: NotificationSettings, minuteOfDay: Int): Treatment {
        // The one rule above the table: otherwise "quiet at night" eventually
        // means "missed the thing that mattered".
        if (kind == Kind.NOTIFICATION && important) return Treatment.RING
        if (!inQuietHours(settings.dnd, minuteOfDay)) return Treatment.RING
        val behaviour = when (kind) {
            Kind.DOORBELL -> settings.doorbellDnd
            Kind.INTERCOM -> settings.intercomDnd
            Kind.NOTIFICATION -> settings.normalDnd
            Kind.QUESTION -> settings.questionDnd
        }
        return when (behaviour) {
            "silent" -> Treatment.SILENT
            "suppress" -> Treatment.SUPPRESS
            // Including a behaviour this build does not know: nothing it has
            // not been told about may silence a doorbell.
            else -> Treatment.RING
        }
    }

    /**
     * Whether [minuteOfDay] is inside the window.
     *
     * Equal ends mean no window at all. [DisplayPolicy.within] reads them as
     * every minute, which is right for keeping a screen on and wrong here:
     * the reading that cannot silence a doorbell by accident is the one to
     * take.
     */
    fun inQuietHours(window: DndWindow, minuteOfDay: Int): Boolean =
        window.enabled && window.fromMinute != window.toMinute &&
            DisplayPolicy.within(window.fromMinute, window.toMinute, minuteOfDay)
}

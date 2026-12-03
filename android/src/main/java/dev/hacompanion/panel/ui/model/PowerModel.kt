package dev.hacompanion.panel.ui.model

import dev.hacompanion.panel.EntityState
import org.json.JSONArray
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt

/** One 24 h bar: planned windows and real cuts, as fractions of the local day. */
data class DayBar(
    val planned: List<ClosedFloatingPointRange<Float>>,
    val actual: List<ClosedFloatingPointRange<Float>>,
)

/** The band's fill: the pill's two colours, or the page's own ground when there is no pill. */
enum class OutageTone { Orange, Red, Plain }

/**
 * The outage band: a two-line label, the reading, and a note on the right
 * (lines separated by `\n`, either may be empty).
 */
data class OutageBand(val label: String, val value: String, val note: String, val tone: OutageTone)

/**
 * Everything the Power screen draws, worked out from Backup power's entities.
 *
 * [grid] is `present`, `lost` or `unknown`; only `lost` is [onBattery], for
 * the same reason the pill treats unknown as not off. [now] places the white
 * marker on the today bar.
 */
data class PowerModel(
    val problems: Int,
    val onBattery: Boolean,
    val grid: String,
    val acOn: Boolean?,
    val level: Int?,
    val charging: Boolean?,
    val runtimeMin: Int?,
    val outage: OutagePill?,
    val today: DayBar,
    val tomorrow: DayBar,
    val now: Float,
    val gridNote: String,
    val band: OutageBand,
)

private const val MINUTE_MS = 60_000L

/**
 * Null when Backup power is not installed — no roles. Installed with nothing
 * arrived yet is a page of dashes rather than the not-installed message: the
 * states follow the roles over the same connection a moment later.
 */
fun powerModel(roles: Map<String, String>, entities: Map<String, EntityState>, nowMs: Long, zone: TimeZone): PowerModel? {
    if (roles.isEmpty()) return null
    val state = entities[roles["state"]]
    val queue = entities[roles["queue"]]
    val attributes = state?.attributes

    val todayStart = Calendar.getInstance(zone).apply {
        timeInMillis = nowMs
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }
    val dayStart = todayStart.timeInMillis
    val midnight = (todayStart.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 1) }.timeInMillis
    val dayAfter = (todayStart.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 2) }.timeInMillis

    val planned = windows(queue?.attributes?.optJSONArray("today")) + windows(queue?.attributes?.optJSONArray("tomorrow"))
    // A cut still running has no end yet: it is drawn up to now.
    val actual = windows(attributes?.optJSONArray("actual_today"), openEnd = nowMs)

    val grid = attributes?.optString("grid")?.takeIf { it in setOf("present", "lost", "unknown") } ?: "unknown"
    val onBattery = grid == "lost"
    val acOn = attributes?.opt("ac_on") as? Boolean
    val pill = outagePill(state, queue, nowMs, zone)
    val offSince = attributes?.let { instant(it, "off_since") }

    val clock = SimpleDateFormat("HH:mm", Locale.US).apply { timeZone = zone }
    fun at(ms: Long) = clock.format(Date(ms))

    return PowerModel(
        problems = attributes?.optInt("problems", 0) ?: 0,
        onBattery = onBattery,
        grid = grid,
        acOn = acOn,
        level = state?.numberAttribute("battery_level")?.roundToInt(),
        charging = attributes?.opt("charging") as? Boolean,
        runtimeMin = state?.numberAttribute("runtime_min")?.roundToInt(),
        outage = pill,
        today = DayBar(clip(planned.map { it.span }, dayStart, midnight), clip(actual.map { it.span }, dayStart, midnight)),
        tomorrow = DayBar(clip(planned.map { it.span }, midnight, dayAfter), emptyList()),
        now = ((nowMs - dayStart).toFloat() / (midnight - dayStart)).coerceIn(0f, 1f),
        gridNote = if (onBattery && offSince != null) "since ${at(offSince)}" else "",
        band = band(pill, attributes, offSince, acOn, planned, nowMs, midnight, dayAfter, ::at),
    )
}

/** The battery's line beside the figure: what it is doing, and while on battery, how long it lasts. */
fun batteryNote(model: PowerModel): String {
    val doing = when (model.charging) {
        true -> "Charging"
        false -> if (model.onBattery) "Discharging" else "Idle"
        null -> null
    }
    val left = model.runtimeMin?.takeIf { model.onBattery && model.charging != true }?.let { "about ${duration(it)} left" }
    return listOfNotNull(doing, left).joinToString("\n")
}

/** `8 min`, `1 h 07 min` — the canvas pads the minutes once there are hours. */
fun duration(minutes: Int): String =
    if (minutes < 60) "$minutes min" else "${minutes / 60} h ${"%02d".format(minutes % 60)} min"

private class Window(val start: Long, val end: Long, val queues: List<String>) {
    val span get() = start to end
}

private fun windows(array: JSONArray?, openEnd: Long? = null): List<Window> {
    array ?: return emptyList()
    return (0 until array.length()).mapNotNull { index ->
        val window = array.optJSONObject(index) ?: return@mapNotNull null
        val start = instant(window, "start") ?: return@mapNotNull null
        val end = instant(window, "end") ?: openEnd ?: return@mapNotNull null
        val queues = window.optJSONArray("queues")?.let { list -> (0 until list.length()).map { list.optString(it) } }.orEmpty()
        if (end > start) Window(start, end, queues.filter(String::isNotBlank)) else null
    }
}

/** The parts of each span inside [from, to), as fractions of that day. */
private fun clip(spans: List<Pair<Long, Long>>, from: Long, to: Long): List<ClosedFloatingPointRange<Float>> {
    val length = (to - from).toFloat()
    return spans.mapNotNull { (start, end) ->
        val s = maxOf(start, from)
        val e = minOf(end, to)
        if (e > s) ((s - from) / length)..((e - from) / length) else null
    }.sortedBy { it.start }
}

/**
 * The band says what the pill says, at more length. The pill decides the
 * colour; with no pill the band is plain and points at tomorrow.
 */
private fun band(
    pill: OutagePill?,
    attributes: org.json.JSONObject?,
    offSince: Long?,
    acOn: Boolean?,
    planned: List<Window>,
    nowMs: Long,
    midnight: Long,
    dayAfter: Long,
    at: (Long) -> String,
): OutageBand {
    val minuteNow = nowMs - Math.floorMod(nowMs, MINUTE_MS)
    fun minutesUntil(ms: Long) = ((ms - minuteNow) / MINUTE_MS).toInt().coerceAtLeast(0)
    fun lines(vararg parts: String?) = parts.filterNot { it.isNullOrEmpty() }.joinToString("\n")

    if (pill == null) {
        val first = planned.map { it.start }.filter { it in midnight until dayAfter }.minOrNull()
        return OutageBand("NEXT\nOUTAGE", if (first != null) "Tomorrow ${at(first)}" else "None planned", "", OutageTone.Plain)
    }
    val tone = if (pill.urgent) OutageTone.Red else OutageTone.Orange

    if (attributes?.optString("grid") == "lost") {
        val plannedEnd = attributes.optJSONObject("planned_window")?.let { instant(it, "end") }
        // Whole minutes between the two clock readings, as the canvas counts 16:03 to 17:10.
        val soFar = offSince?.let { "${duration(((minuteNow - (it - Math.floorMod(it, MINUTE_MS))) / MINUTE_MS).toInt().coerceAtLeast(0))} so far" }
        if (plannedEnd != null && nowMs < plannedEnd) {
            return OutageBand("POWER\nOFF", "Back ~${at(plannedEnd)}", lines(offSince?.let { "off since ${at(it)}" }, soFar), tone)
        }
        val until = plannedEnd?.let { "planned until ${at(it)}" }
        return if (offSince != null) OutageBand("OFF\nSINCE", at(offSince), lines(until, soFar), tone)
        else OutageBand("POWER\nOFF", "Off", lines(until), tone)
    }

    // The same window the pill chose: the first today that has not ended.
    val next = planned.filter { it.end > nowMs && it.start < midnight }.minByOrNull { it.start }
        ?: return OutageBand("NEXT\nOUTAGE", pill.text, "", tone)
    val queueLine = next.queues.takeIf { it.isNotEmpty() }?.let { "queue ${it.joinToString(", ")}" }
    return when {
        next.start <= nowMs -> OutageBand("OUTAGE\nNOW", pill.text, lines("grid still on", queueLine), tone)
        pill.urgent -> OutageBand(
            "OUTAGE\nIN ${minutesUntil(next.start)} MIN", pill.text,
            lines(acOn?.let { if (it) "AC is on" else "AC is off" }, queueLine), tone,
        )
        else -> OutageBand("NEXT\nOUTAGE", pill.text, lines("in ${duration(minutesUntil(next.start))}", queueLine), tone)
    }
}

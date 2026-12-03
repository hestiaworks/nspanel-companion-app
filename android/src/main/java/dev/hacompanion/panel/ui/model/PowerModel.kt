package dev.hacompanion.panel.ui.model

import dev.hacompanion.panel.EntityState
import java.text.SimpleDateFormat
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
    /** What the battery is putting out, when Backup power reports it. */
    val powerOutW: Int?,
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

    val dayStart = localMidnight(nowMs, zone, days = 0)
    val midnight = localMidnight(nowMs, zone)
    val dayAfter = localMidnight(nowMs, zone, days = 2)

    val planned = outageWindows(queue?.attributes?.optJSONArray("today")) + outageWindows(queue?.attributes?.optJSONArray("tomorrow"))
    // A cut still running has no end yet: it is drawn up to now.
    val actual = outageWindows(attributes?.optJSONArray("actual_today"), openEnd = nowMs)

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
        // Out of range is a reading to tidy, not a reason to show nothing.
        level = state?.numberAttribute("battery_level")?.roundToInt()?.coerceIn(0, 100),
        charging = attributes?.opt("charging") as? Boolean,
        // A negative time left is not a time left.
        runtimeMin = state?.numberAttribute("runtime_min")?.roundToInt()?.takeIf { it >= 0 },
        powerOutW = state?.numberAttribute("power_out_w")?.roundToInt(),
        outage = pill,
        today = DayBar(clip(planned, dayStart, midnight), clip(actual, dayStart, midnight)),
        tomorrow = DayBar(clip(planned, midnight, dayAfter), emptyList()),
        now = ((nowMs - dayStart).toFloat() / (midnight - dayStart)).coerceIn(0f, 1f),
        gridNote = if (onBattery && offSince != null) "since ${at(offSince)}" else "",
        band = band(pill, attributes, offSince, acOn, planned, nowMs, midnight, dayAfter, ::at),
    )
}

/**
 * The battery's line beside the figure: what it is doing — the watts going
 * out when reported, as the canvas draws it — and while on battery, how long
 * it lasts.
 */
fun batteryNote(model: PowerModel): String {
    val doing = when {
        model.charging == true -> "Charging"
        model.powerOutW != null -> "${model.powerOutW} W out"
        model.charging == false -> if (model.onBattery) "Discharging" else "Idle"
        else -> null
    }
    val left = model.runtimeMin?.takeIf { model.onBattery && model.charging != true }?.let { "about ${duration(it)} left" }
    return listOfNotNull(doing, left).joinToString("\n")
}

/** `8 min`, `1 h 07 min` — the canvas pads the minutes once there are hours. */
fun duration(minutes: Int): String =
    if (minutes < 60) "$minutes min" else "${minutes / 60} h ${"%02d".format(minutes % 60)} min"

/** The parts of each span inside [from, to), as fractions of that day. */
private fun clip(spans: List<OutageWindow>, from: Long, to: Long): List<ClosedFloatingPointRange<Float>> {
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
    planned: List<OutageWindow>,
    nowMs: Long,
    midnight: Long,
    dayAfter: Long,
    at: (Long) -> String,
): OutageBand {
    val minuteNow = nowMs - Math.floorMod(nowMs, MINUTE_MS)
    fun minutesUntil(ms: Long) = ((ms - minuteNow) / MINUTE_MS).toInt().coerceAtLeast(0)
    fun lines(vararg parts: String?) = parts.filterNot { it.isNullOrEmpty() }.joinToString("\n")

    if (pill == null) {
        val first = nearestWindow(planned.filter { it.start >= midnight }, nowMs, before = dayAfter)
        return OutageBand("NEXT\nOUTAGE", if (first != null) "Tomorrow ${at(first.start)}" else "None planned", "", OutageTone.Plain)
    }
    val tone = if (pill.urgent) OutageTone.Red else OutageTone.Orange

    if (attributes?.optString("grid") == "lost") {
        val plannedEnd = attributes.optJSONObject("planned_window")?.let { instant(it, "end") }
        // Whole minutes between the two clock readings, as the canvas counts 16:03 to 17:10.
        val soFar = offSince?.let { "${duration(((minuteNow - (it - Math.floorMod(it, MINUTE_MS))) / MINUTE_MS).toInt().coerceAtLeast(0))} so far" }
        // As the canvas draws it. "Off · back ~" is the strip pill's wording
        // only; the band has room to say since when and until when.
        val until = plannedEnd?.takeIf { nowMs < it }?.let { "planned until ${at(it)}" }
        return if (offSince != null) OutageBand("OFF\nSINCE", at(offSince), lines(until, soFar), tone)
        else OutageBand("POWER\nOFF", "Off", lines(until), tone)
    }

    // The window the pill chose, by the same rule and the same today scope.
    val next = nearestWindow(planned, nowMs, before = midnight)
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

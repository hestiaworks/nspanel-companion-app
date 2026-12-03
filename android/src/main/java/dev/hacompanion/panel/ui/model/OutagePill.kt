package dev.hacompanion.panel.ui.model

import dev.hacompanion.panel.EntityState
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.time.OffsetDateTime
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * What the status strip says about the grid. The bolt is drawn by the strip;
 * [text] is only the words. [urgent] is the red pill, otherwise orange.
 */
data class OutagePill(val text: String, val urgent: Boolean)

private const val HOUR_MS = 60 * 60 * 1000L

/**
 * The nearest outage, from Backup power's `state` and `queue` entities.
 *
 * Nearest means the one in progress, else the first window today — one that
 * starts before the next local midnight, whether or not it ends after it.
 * Tomorrow's windows belong to the Power screen, not the strip. A grid that is
 * `unknown` counts as not off: guessing an outage is worse than saying nothing.
 */
fun outagePill(state: EntityState?, queue: EntityState?, nowMs: Long, zone: TimeZone): OutagePill? {
    val clock = SimpleDateFormat("HH:mm", Locale.US).apply { timeZone = zone }
    fun at(ms: Long) = clock.format(Date(ms))

    if (state?.attributes?.optString("grid") == "lost") {
        val plannedEnd = state.attributes.optJSONObject("planned_window")?.let { instant(it, "end") }
        if (plannedEnd != null && nowMs < plannedEnd) return OutagePill("Off · back ~${at(plannedEnd)}", true)
        val since = instant(state.attributes, "off_since")
        return OutagePill(if (since != null) "Off since ${at(since)}" else "Off", true)
    }

    val today = queue?.attributes?.optJSONArray("today") ?: return null
    val (start, end) = nearestWindow(outageWindows(today), nowMs, before = localMidnight(nowMs, zone)) ?: return null
    return OutagePill("${at(start)}–${at(end)}", urgent = start - nowMs <= HOUR_MS)
}

/** A window from Backup power's queue or its record of real cuts. */
data class OutageWindow(val start: Long, val end: Long, val queues: List<String> = emptyList())

/**
 * The one rule for "the nearest window", shared by the strip's pill and the
 * Power screen's band so the two cannot disagree: the earliest window that
 * has not ended and starts before [before]. The pill passes the next local
 * midnight (today only); the Power screen passes what its scope needs.
 */
fun nearestWindow(windows: List<OutageWindow>, nowMs: Long, before: Long): OutageWindow? =
    windows.filter { it.end > nowMs && it.start < before }.minByOrNull { it.start }

/** Parses `[{start, end, queues}]`; a null [end] becomes [openEnd], or the window is skipped. */
internal fun outageWindows(array: JSONArray?, openEnd: Long? = null): List<OutageWindow> {
    array ?: return emptyList()
    return (0 until array.length()).mapNotNull { index ->
        val window = array.optJSONObject(index) ?: return@mapNotNull null
        val start = instant(window, "start") ?: return@mapNotNull null
        val end = instant(window, "end") ?: openEnd ?: return@mapNotNull null
        val queues = window.optJSONArray("queues")?.let { list -> (0 until list.length()).map { list.optString(it) } }.orEmpty()
        if (end > start) OutageWindow(start, end, queues.filter(String::isNotBlank)) else null
    }
}

/** The local midnight that starts today, moved [days] days on (1, the default, is the next one). */
internal fun localMidnight(nowMs: Long, zone: TimeZone, days: Int = 1): Long = Calendar.getInstance(zone).apply {
    timeInMillis = nowMs
    set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    add(Calendar.DAY_OF_YEAR, days)
}.timeInMillis

internal fun instant(json: JSONObject, key: String): Long? =
    json.optString(key).takeIf { it.isNotBlank() && it != "null" }?.let {
        runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull()
    }

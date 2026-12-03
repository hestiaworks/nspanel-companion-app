package dev.hacompanion.panel.ui.model

import dev.hacompanion.panel.EntityState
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

    val midnight = Calendar.getInstance(zone).apply {
        timeInMillis = nowMs
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        add(Calendar.DAY_OF_YEAR, 1)
    }.timeInMillis
    val today = queue?.attributes?.optJSONArray("today") ?: return null
    val windows = (0 until today.length()).mapNotNull { index ->
        val window = today.optJSONObject(index) ?: return@mapNotNull null
        val start = instant(window, "start") ?: return@mapNotNull null
        val end = instant(window, "end") ?: return@mapNotNull null
        if (end > nowMs && start < midnight) start to end else null
    }.sortedBy { it.first }
    val (start, end) = windows.firstOrNull() ?: return null
    return OutagePill("${at(start)}–${at(end)}", urgent = start - nowMs <= HOUR_MS)
}

internal fun instant(json: JSONObject, key: String): Long? =
    json.optString(key).takeIf { it.isNotBlank() && it != "null" }?.let {
        runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull()
    }

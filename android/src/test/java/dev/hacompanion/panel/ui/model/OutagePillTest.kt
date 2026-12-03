package dev.hacompanion.panel.ui.model

import dev.hacompanion.panel.EntityState
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

class OutagePillTest {
    private val zone = TimeZone.getTimeZone("Europe/Kyiv")
    private val day = "2026-12-03"
    private val nextDay = "2026-12-04"

    private fun ms(date: String, hm: String): Long =
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).apply { timeZone = zone }.parse("$date $hm")!!.time

    /** ISO with the zone's offset; "+02:00" means 02:00 the next day. */
    private fun iso(hm: String): String {
        val (date, time) = if (hm.startsWith("+")) nextDay to hm.drop(1) else day to hm
        return SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).apply { timeZone = zone }
            .format(java.util.Date(ms(date, time)))
    }

    private fun windows(list: List<Pair<String, String>>) = JSONArray().also { array ->
        list.forEach { (s, e) -> array.put(JSONObject().put("start", iso(s)).put("end", iso(e)).put("queues", JSONArray())) }
    }

    private fun pill(
        at: String,
        grid: String = "present",
        offSince: String? = null,
        plannedEnd: String? = null,
        today: List<Pair<String, String>> = emptyList(),
        tomorrow: List<Pair<String, String>> = emptyList(),
    ): OutagePill? {
        val state = EntityState("sensor.backup_power", "ok", JSONObject()
            .put("grid", grid)
            .put("off_since", offSince?.let { iso(it) } ?: JSONObject.NULL)
            .put("planned_window", plannedEnd?.let { JSONObject().put("start", iso("16:00")).put("end", iso(it)) } ?: JSONObject.NULL))
        val queue = EntityState("sensor.backup_queue", "x", JSONObject()
            .put("today", windows(today)).put("tomorrow", windows(tomorrow)))
        return outagePill(state, queue, ms(day, at), zone)
    }

    @Test fun `later today is orange`() = assertEquals(OutagePill("16:00–19:30", false), pill(at = "12:00", today = listOf("16:00" to "19:30")))
    @Test fun `within the hour is red`() = assertEquals(true, pill(at = "15:10", today = listOf("16:00" to "19:30"))!!.urgent)
    @Test fun `exactly an hour out is red`() = assertEquals(true, pill(at = "15:00", today = listOf("16:00" to "19:30"))!!.urgent)
    @Test fun `a window in progress with the grid present is red`() = assertEquals(OutagePill("16:00–19:30", true), pill(at = "16:20", grid = "present", today = listOf("16:00" to "19:30")))
    @Test fun `planned cut in progress`() = assertEquals(OutagePill("Off · back ~19:30", true), pill(at = "16:20", grid = "lost", plannedEnd = "19:30"))
    @Test fun `past the planned end or unplanned`() = assertEquals(OutagePill("Off since 16:03", true), pill(at = "19:45", grid = "lost", offSince = "16:03", plannedEnd = "19:30"))
    @Test fun `unplanned cut without a start`() = assertEquals(OutagePill("Off", true), pill(at = "19:45", grid = "lost"))
    @Test fun `an unknown grid is not an outage`() = assertEquals(OutagePill("16:00–19:30", false), pill(at = "12:00", grid = "unknown", today = listOf("16:00" to "19:30")))
    @Test fun `a window crossing midnight is today's`() = assertEquals("22:00–02:00", pill(at = "21:00", today = listOf("22:00" to "+02:00"))!!.text)
    @Test fun `nothing left today and tomorrow is not shown`() = assertNull(pill(at = "20:00", today = listOf("16:00" to "19:30"), tomorrow = listOf("08:00" to "12:00")))
    @Test fun `after a window ends the next one shows`() = assertEquals("20:00–23:00", pill(at = "19:31", today = listOf("16:00" to "19:30", "20:00" to "23:00"))!!.text)
    @Test fun `no state and no queue is nothing`() = assertNull(outagePill(null, null, ms(day, "12:00"), zone))

    @Test fun `the nearest window is the earliest not yet ended that starts before the cut-off`() {
        val windows = listOf(OutageWindow(30, 40), OutageWindow(10, 20), OutageWindow(50, 60))
        assertEquals(OutageWindow(30, 40), nearestWindow(windows, nowMs = 20, before = 100))
        assertEquals(OutageWindow(10, 20), nearestWindow(windows, nowMs = 15, before = 100))
        assertNull(nearestWindow(windows, nowMs = 45, before = 50))
    }
}

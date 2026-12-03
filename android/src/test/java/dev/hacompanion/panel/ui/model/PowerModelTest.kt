package dev.hacompanion.panel.ui.model

import dev.hacompanion.panel.EntityState
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

class PowerModelTest {
    private val KYIV = TimeZone.getTimeZone("Europe/Kyiv")
    private val day = "2026-12-03"
    private val nextDay = "2026-12-04"
    private val NOON = ms(day, "12:00")
    private val roles = mapOf("state" to "sensor.backup_power", "queue" to "sensor.backup_queue")

    private fun ms(date: String, hm: String): Long =
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).apply { timeZone = KYIV }.parse("$date $hm")!!.time

    /** ISO with the zone's offset; "+02:00" means 02:00 the next day. */
    private fun iso(hm: String): String {
        val (date, time) = if (hm.startsWith("+")) nextDay to hm.drop(1) else day to hm
        return SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).apply { timeZone = KYIV }
            .format(java.util.Date(ms(date, time)))
    }

    private fun windows(list: List<Pair<String, String?>>, queues: List<String> = emptyList()) = JSONArray().also { array ->
        list.forEach { (s, e) ->
            array.put(JSONObject().put("start", iso(s)).put("end", e?.let { iso(it) } ?: JSONObject.NULL)
                .put("queues", JSONArray(queues)))
        }
    }

    private fun states(
        grid: String = "present",
        offSince: String? = null,
        planned: Pair<String, String>? = null,
        level: Number? = 78,
        charging: Boolean? = false,
        runtime: Number? = null,
        powerOut: Number? = null,
        problems: Int = 0,
        acOn: Boolean? = false,
        actual: List<Pair<String, String?>> = emptyList(),
        today: List<Pair<String, String>> = emptyList(),
        tomorrow: List<Pair<String, String>> = emptyList(),
        queues: List<String> = emptyList(),
    ): Map<String, EntityState> {
        val state = EntityState("sensor.backup_power", "ok", JSONObject()
            .put("grid", grid)
            .put("off_since", offSince?.let { iso(it) } ?: JSONObject.NULL)
            .put("planned_window", planned?.let { JSONObject().put("start", iso(it.first)).put("end", iso(it.second)) } ?: JSONObject.NULL)
            .put("battery_level", level ?: JSONObject.NULL)
            .put("charging", charging ?: JSONObject.NULL)
            .put("runtime_min", runtime ?: JSONObject.NULL)
            .put("power_out_w", powerOut ?: JSONObject.NULL)
            .put("problems", problems)
            .put("ac_on", acOn ?: JSONObject.NULL)
            .put("actual_today", windows(actual)))
        val queue = EntityState("sensor.backup_queue", "x", JSONObject()
            .put("today", windows(today, queues)).put("tomorrow", windows(tomorrow, queues)))
        return mapOf(state.entityId to state, queue.entityId to queue)
    }

    // The brief's four.

    @Test fun `not installed`() = assertNull(powerModel(emptyMap(), emptyMap(), NOON, KYIV))

    @Test fun `a window across midnight is split over the two bars`() {
        val m = powerModel(roles, states(today = listOf("22:00" to "+02:00")), NOON, KYIV)!!
        assertEquals(22f / 24f, m.today.planned.single().start, 1e-4f)
        assertEquals(2f / 24f, m.tomorrow.planned.single().endInclusive, 1e-4f)
    }

    @Test fun `a running outage is drawn up to now`() =
        assertEquals(12f / 24f, powerModel(roles, states(actual = listOf("10:00" to null)), NOON, KYIV)!!.today.actual.single().endInclusive, 1e-4f)

    @Test fun `on battery follows a lost grid`() = assertTrue(powerModel(roles, states(grid = "lost"), NOON, KYIV)!!.onBattery)

    // What the bands say.

    @Test fun `installed but nothing has arrived yet is a page of dashes, not the not-installed page`() {
        val m = powerModel(roles, emptyMap(), NOON, KYIV)!!
        assertEquals(null, m.level)
        assertEquals("unknown", m.grid)
        assertFalse(m.onBattery)
    }

    @Test fun `an unknown grid is not on battery`() = assertFalse(powerModel(roles, states(grid = "unknown"), NOON, KYIV)!!.onBattery)

    @Test fun `the readings come through`() {
        val m = powerModel(roles, states(level = 77.6, charging = true, runtime = 320, problems = 2, acOn = true), NOON, KYIV)!!
        assertEquals(78, m.level)
        assertEquals(true, m.charging)
        assertEquals(320, m.runtimeMin)
        assertEquals(2, m.problems)
        assertEquals(true, m.acOn)
    }

    @Test fun `the now marker sits at the time of day`() = assertEquals(0.5f, powerModel(roles, states(), NOON, KYIV)!!.now, 1e-4f)

    @Test fun `tomorrow's windows land on the tomorrow bar`() {
        val m = powerModel(roles, states(tomorrow = listOf("+02:00" to "+05:30")), NOON, KYIV)!!
        assertTrue(m.today.planned.isEmpty())
        assertEquals(2f / 24f, m.tomorrow.planned.single().start, 1e-4f)
        assertEquals(5.5f / 24f, m.tomorrow.planned.single().endInclusive, 1e-4f)
    }

    @Test fun `later today the band is the pill's window, orange, with how long and which queue`() {
        val m = powerModel(roles, states(today = listOf("16:00" to "19:30"), queues = listOf("2.1")), ms(day, "14:32"), KYIV)!!
        assertEquals(OutagePill("16:00–19:30", false), m.outage)
        assertEquals(OutageBand("NEXT\nOUTAGE", "16:00–19:30", "in 1 h 28 min\nqueue 2.1", OutageTone.Orange), m.band)
    }

    @Test fun `within the hour the band counts down in red and says what AC is doing`() {
        val m = powerModel(roles, states(acOn = true, today = listOf("16:00" to "19:30"), queues = listOf("2.1")), ms(day, "15:52"), KYIV)!!
        assertEquals(OutageBand("OUTAGE\nIN 8 MIN", "16:00–19:30", "AC is on\nqueue 2.1", OutageTone.Red), m.band)
    }

    @Test fun `a window in progress with the grid still on says so`() {
        val m = powerModel(roles, states(today = listOf("16:00" to "19:30")), ms(day, "16:20"), KYIV)!!
        assertEquals(OutageBand("OUTAGE\nNOW", "16:00–19:30", "grid still on", OutageTone.Red), m.band)
    }

    @Test fun `a planned cut in progress reads as the canvas draws it, not as the pill words it`() {
        val m = powerModel(roles, states(grid = "lost", offSince = "16:03", planned = "16:00" to "19:30"), ms(day, "17:10"), KYIV)!!
        assertEquals(OutagePill("Off · back ~19:30", true), m.outage)
        assertEquals(OutageBand("OFF\nSINCE", "16:03", "planned until 19:30\n1 h 07 min so far", OutageTone.Red), m.band)
    }

    @Test fun `past the planned end the band says since when and for how long`() {
        val m = powerModel(roles, states(grid = "lost", offSince = "16:03", planned = "16:00" to "19:30"), ms(day, "19:45"), KYIV)!!
        assertEquals(OutageBand("OFF\nSINCE", "16:03", "3 h 42 min so far", OutageTone.Red), m.band)
    }

    @Test fun `an unplanned cut says since when and for how long`() {
        val m = powerModel(roles, states(grid = "lost", offSince = "16:03"), ms(day, "16:10"), KYIV)!!
        assertEquals(OutageBand("OFF\nSINCE", "16:03", "7 min so far", OutageTone.Red), m.band)
    }

    @Test fun `an unplanned cut with no start still reads as off`() {
        val m = powerModel(roles, states(grid = "lost"), NOON, KYIV)!!
        assertEquals(OutageBand("POWER\nOFF", "Off", "", OutageTone.Red), m.band)
    }

    @Test fun `nothing today the band is plain and names tomorrow's first`() {
        val m = powerModel(roles, states(tomorrow = listOf("+02:00" to "+05:30", "+13:00" to "+16:30")), ms(day, "20:05"), KYIV)!!
        assertNull(m.outage)
        assertEquals(OutageBand("NEXT\nOUTAGE", "Tomorrow 02:00", "", OutageTone.Plain), m.band)
    }

    @Test fun `nothing today or tomorrow says so`() {
        val m = powerModel(roles, states(), NOON, KYIV)!!
        assertEquals(OutageBand("NEXT\nOUTAGE", "None planned", "", OutageTone.Plain), m.band)
    }

    @Test fun `the grid cell says since when it went`() {
        assertEquals("since 16:03", powerModel(roles, states(grid = "lost", offSince = "16:03"), ms(day, "17:00"), KYIV)!!.gridNote)
        assertEquals("", powerModel(roles, states(), NOON, KYIV)!!.gridNote)
    }

    @Test fun `the battery line follows charging and time left`() {
        assertEquals("Charging", batteryNote(powerModel(roles, states(charging = true), NOON, KYIV)!!))
        assertEquals("Idle", batteryNote(powerModel(roles, states(charging = false), NOON, KYIV)!!))
        assertEquals("Discharging\nabout 5 h 20 min left", batteryNote(powerModel(roles, states(grid = "lost", charging = false, runtime = 320), NOON, KYIV)!!))
        assertEquals("", batteryNote(powerModel(roles, states(charging = null), NOON, KYIV)!!))
    }

    @Test fun `the watts going out lead the battery line when reported`() {
        val m = powerModel(roles, states(grid = "lost", charging = false, runtime = 320, powerOut = 310.4), NOON, KYIV)!!
        assertEquals(310, m.powerOutW)
        assertEquals("310 W out\nabout 5 h 20 min left", batteryNote(m))
        assertNull(powerModel(roles, states(), NOON, KYIV)!!.powerOutW)
    }

    @Test fun `a negative time left is unknown and a level out of range is clamped`() {
        assertNull(powerModel(roles, states(grid = "lost", runtime = -5), NOON, KYIV)!!.runtimeMin)
        assertEquals("Discharging", batteryNote(powerModel(roles, states(grid = "lost", runtime = -5), NOON, KYIV)!!))
        assertEquals(100, powerModel(roles, states(level = 104), NOON, KYIV)!!.level)
        assertEquals(0, powerModel(roles, states(level = -3), NOON, KYIV)!!.level)
    }

    @Test fun `the band and the pill pick the same window`() {
        val m = powerModel(roles, states(today = listOf("20:00" to "23:00", "16:00" to "19:30"), queues = listOf("2.1")), ms(day, "19:31"), KYIV)!!
        assertEquals("20:00–23:00", m.outage!!.text)
        assertEquals("20:00–23:00", m.band.value)
    }

    @Test fun `durations read the way the canvas writes them`() {
        assertEquals("8 min", duration(8))
        assertEquals("1 h 07 min", duration(67))
        assertEquals("2 h 00 min", duration(120))
    }
}

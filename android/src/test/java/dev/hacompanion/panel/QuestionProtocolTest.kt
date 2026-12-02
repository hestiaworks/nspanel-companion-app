package dev.hacompanion.panel

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The shapes a question takes on the wire. */
class QuestionProtocolTest {

    @Test
    fun `the answer message`() {
        // Compared as data: the test JSON library does not keep key order.
        val sent = QuestionProtocol.answer("n1", "t", "KEEP")
        assertEquals(mapOf("type" to "notification_action", "id" to "n1", "tag" to "t", "action" to "KEEP"),
            sent.keySet().associateWith { sent.getString(it) })
    }

    @Test
    fun `countdown reads an offset time`() = assertEquals(
        1796220480000L to "AC turns off in",
        QuestionProtocol.countdown(JSONObject("""{"countdown":{"until":"2026-12-02T16:08:00+02:00","label":"AC turns off in"}}""")))

    @Test
    fun `countdown without a usable time is none`() {
        assertNull(QuestionProtocol.countdown(JSONObject("""{}""")))
        assertNull(QuestionProtocol.countdown(JSONObject("""{"countdown":{"label":"x"}}""")))
        assertNull(QuestionProtocol.countdown(JSONObject("""{"countdown":{"until":"soon"}}""")))
        assertNull(QuestionProtocol.countdown(JSONObject("""{"countdown":{"until":"2026-12-02T16:08:00"}}""")))
        assertEquals(1796220480000L to "",
            QuestionProtocol.countdown(JSONObject("""{"countdown":{"until":"2026-12-02T14:08:00Z"}}""")))
    }

    @Test
    fun `an answered line`() {
        val a = QuestionProtocol.answered(JSONObject("""{"type":"notification_answered","id":"n1","tag":"t","action":"KEEP","action_title":"Keep on","by":"Kitchen panel"}"""))!!
        assertEquals("Keep on · answered on Kitchen panel", a.line())
        assertEquals("Already answered", QuestionProtocol.answered(JSONObject("""{"type":"notification_answered","id":"n1","already":true}"""))!!.line())
        assertEquals("Done", QuestionProtocol.answered(JSONObject("""{"type":"notification_answered","id":"n1","result":"Done"}"""))!!.line())
    }

    @Test
    fun `cleared treats an empty result as none`() {
        assertEquals(Cleared("t", null), QuestionProtocol.cleared(JSONObject("""{"type":"notification_cleared","tag":"t","result":""}""")))
        assertEquals(Cleared("t", "Kept"), QuestionProtocol.cleared(JSONObject("""{"type":"notification_cleared","tag":"t","result":"Kept"}""")))
        assertNull(QuestionProtocol.cleared(JSONObject("""{"type":"notification_cleared"}""")))
    }

    @Test
    fun `a style this build does not know is normal and a fourth button is dropped`() {
        val data = JSONObject("""{"actions":[
            {"action":"A","title":"One","style":"loud"},
            {"action":"B","title":"Two","style":"destructive"},
            {"action":"C","title":"Three"},
            {"action":"D","title":"Four","style":"primary"}]}""")
        val buttons = QuestionProtocol.buttons(data)
        assertEquals(listOf("A", "B", "C"), buttons.map { it.action })
        assertEquals(listOf("normal", "destructive", "normal"), buttons.map { it.style })
    }

    @Test
    fun `danger is not a style the integration sends, so it is normal`() {
        val data = JSONObject("""{"actions":[{"action":"A","title":"One","style":"danger"}]}""")
        assertEquals(listOf("normal"), QuestionProtocol.buttons(data).map { it.style })
    }

    @Test
    fun `roles of an empty map mean not installed`() = assertEquals(emptyMap<String, String>(),
        QuestionProtocol.roles(JSONObject("""{"type":"backup_power","entities":{}}""")))

    @Test
    fun `roles map each role to its entity`() = assertEquals(mapOf("ac" to "switch.ac"),
        QuestionProtocol.roles(JSONObject("""{"type":"backup_power","entities":{"ac":"switch.ac"}}""")))

    @Test
    fun `an answered message of nulls is the already answered line`() {
        val a = QuestionProtocol.answered(JSONObject("""{"type":"notification_answered","id":"n1","tag":null,"action":null,"action_title":null,"by":null,"result":null,"already":true}"""))!!
        assertNull(a.tag); assertNull(a.actionTitle); assertNull(a.by); assertNull(a.result)
        assertEquals("Already answered", a.line())
    }

    @Test
    fun `a cleared message with a null result has none`() =
        assertEquals(Cleared("t", null), QuestionProtocol.cleared(JSONObject("""{"type":"notification_cleared","tag":"t","result":null}""")))

    @Test
    fun `null button and countdown text is absent`() {
        val data = JSONObject("""{"actions":[{"action":"A","title":null},{"action":"B","title":"Two","style":null}],"countdown":{"until":"2026-12-02T14:08:00Z","label":null}}""")
        assertEquals(listOf("B" to "normal"), QuestionProtocol.buttons(data).map { it.action to it.style })
        assertEquals(1796220480000L to "", QuestionProtocol.countdown(data))
    }
}

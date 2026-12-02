package dev.hacompanion.panel

import org.json.JSONObject
import java.time.OffsetDateTime

/** A string that is present and not blank; a JSON null is absent, not the text "null". */
internal fun JSONObject.text(key: String): String? =
    if (isNull(key)) null else optString(key).takeIf(String::isNotBlank)

/** The word Home Assistant gave for an answer already given elsewhere. */
data class Answered(
    val id: String,
    val tag: String?,
    val action: String?,
    val actionTitle: String?,
    val by: String?,
    val already: Boolean,
    val result: String?,
) {
    /** What the question shows in place of its buttons. */
    fun line(): String = when {
        actionTitle != null && by != null -> "$actionTitle · answered on $by"
        result != null -> result
        else -> "Already answered"
    }
}

/** A question that went away without this panel answering it. */
data class Cleared(val tag: String, val result: String?)

/**
 * What a question looks like on the wire, in both directions. Pure, so the
 * shapes are tested away from a socket.
 */
object QuestionProtocol {
    private const val MAX_BUTTONS = 3
    private val STYLES = setOf("normal", "primary", "destructive")

    fun buttons(data: JSONObject): List<NotificationButton> {
        val array = data.optJSONArray("actions") ?: return emptyList()
        return (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            val action = item.text("action") ?: return@mapNotNull null
            val title = item.text("title") ?: return@mapNotNull null
            NotificationButton(action, title, item.text("style")?.takeIf { it in STYLES } ?: "normal")
        }.take(MAX_BUTTONS)
    }

    /** The moment it ends, in epoch milliseconds, and what to call it; none without an offset time. */
    fun countdown(data: JSONObject): Pair<Long, String>? {
        val value = data.optJSONObject("countdown") ?: return null
        val until = runCatching { OffsetDateTime.parse(value.text("until")).toInstant().toEpochMilli() }
            .getOrNull() ?: return null
        return until to value.text("label").orEmpty()
    }

    fun answer(id: String, tag: String?, action: String): JSONObject =
        JSONObject().put("type", "notification_action").put("id", id)
            .apply { tag?.let { put("tag", it) } }.put("action", action)

    fun answered(message: JSONObject): Answered? {
        val id = message.text("id") ?: return null
        return Answered(id, message.text("tag"), message.text("action"), message.text("action_title"), message.text("by"),
            message.optBoolean("already"), message.text("result"))
    }

    fun cleared(message: JSONObject): Cleared? {
        val tag = message.text("tag") ?: return null
        return Cleared(tag, message.text("result"))
    }

    /** Role to entity id; empty when Backup power is not installed. */
    fun roles(message: JSONObject): Map<String, String> {
        val entities = message.optJSONObject("entities") ?: return emptyMap()
        return entities.keys().asSequence()
            .mapNotNull { role -> entities.text(role)?.let { role to it } }.toMap()
    }
}

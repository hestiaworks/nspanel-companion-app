package dev.hacompanion.panel

import org.json.JSONObject
import java.time.OffsetDateTime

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
    private val STYLES = setOf("normal", "primary", "danger")

    fun buttons(data: JSONObject): List<NotificationButton> {
        val array = data.optJSONArray("actions") ?: return emptyList()
        return (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            val action = item.optString("action").takeIf(String::isNotBlank) ?: return@mapNotNull null
            val title = item.optString("title").takeIf(String::isNotBlank) ?: return@mapNotNull null
            NotificationButton(action, title, item.optString("style").takeIf { it in STYLES } ?: "normal")
        }.take(MAX_BUTTONS)
    }

    /** The moment it ends, in epoch milliseconds, and what to call it; none without an offset time. */
    fun countdown(data: JSONObject): Pair<Long, String>? {
        val value = data.optJSONObject("countdown") ?: return null
        val until = runCatching { OffsetDateTime.parse(value.optString("until")).toInstant().toEpochMilli() }
            .getOrNull() ?: return null
        return until to value.optString("label")
    }

    fun answer(id: String, tag: String?, action: String): JSONObject =
        JSONObject().put("type", "notification_action").put("id", id)
            .apply { tag?.let { put("tag", it) } }.put("action", action)

    fun answered(message: JSONObject): Answered? {
        val id = message.optString("id").takeIf(String::isNotBlank) ?: return null
        fun text(key: String) = message.optString(key).takeIf(String::isNotBlank)
        return Answered(id, text("tag"), text("action"), text("action_title"), text("by"),
            message.optBoolean("already"), text("result"))
    }

    fun cleared(message: JSONObject): Cleared? {
        val tag = message.optString("tag").takeIf(String::isNotBlank) ?: return null
        return Cleared(tag, message.optString("result").takeIf(String::isNotBlank))
    }

    /** Role to entity id; empty when Backup power is not installed. */
    fun roles(message: JSONObject): Map<String, String> {
        val entities = message.optJSONObject("entities") ?: return emptyMap()
        return entities.keys().asSequence()
            .mapNotNull { role -> entities.optString(role).takeIf(String::isNotBlank)?.let { role to it } }.toMap()
    }
}

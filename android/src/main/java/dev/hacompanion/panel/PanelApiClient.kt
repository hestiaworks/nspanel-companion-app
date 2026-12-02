package dev.hacompanion.panel

import android.os.Handler
import android.os.Looper
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import dev.hacompanion.panel.ui.model.HistorySeries
import dev.hacompanion.panel.ui.model.IntercomPeer
import dev.hacompanion.panel.ui.model.parseRoster
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.TimeZone

class PanelApiClient(
    private val credentials: PanelCredentials,
    private val onStatus: (ConnectionStatus) -> Unit,
    private val onInitialStates: (List<EntityState>) -> Unit,
    private val onEntityChanged: (EntityState) -> Unit,
    private val onDoorbellEvent: (DoorbellEvent) -> Unit,
    private val onRestart: () -> Unit = {},
    private val onCommand: (String, JSONObject) -> Unit = { _, _ -> },
    private val onNotification: (JSONObject) -> Unit = {},
    private val onNotificationSync: (List<Pair<String, List<String>>>, Boolean) -> Unit = { _, _ -> },
    private val onNotificationAnswered: (Answered) -> Unit = {},
    private val onNotificationCleared: (Cleared) -> Unit = {},
    /** Role to entity id; empty when Backup power is not installed. */
    private val onBackupPower: (Map<String, String>) -> Unit = {},
    private val onRevoked: () -> Unit = {},
    private val onHistory: (HistorySeries) -> Unit = {},
    private val onRoster: (List<IntercomPeer>) -> Unit = {},
    /** Call id, caller's name, ring, volume, and whether it is the test call. */
    private val onRing: (String, String, String, Int, Boolean) -> Unit = { _, _, _, _, _ -> },
    private val onCalling: (String) -> Unit = {},
    private val onCallAnswered: (String) -> Unit = {},
    private val onCallSignal: (String, String) -> Unit = { _, _ -> },
    private val onCallEnded: (String) -> Unit = {},
    /** Who was already in a call, so the panel can say so rather than close. */
    private val onCallBusy: (String) -> Unit = {},
    private val onWeatherForecast: (String, String, org.json.JSONArray) -> Unit = { _, _, _ -> },
    private val onSchedules: (List<ControlSchedule>) -> Unit = {},
    private val onServerTime: (Long, String) -> Unit = { _, _ -> },
) {
    private val handler = Handler(Looper.getMainLooper())
    private val client = OkHttpClient.Builder().pingInterval(20, TimeUnit.SECONDS).connectTimeout(10, TimeUnit.SECONDS).build()
    private val ids = AtomicInteger(1)
    private var socket: WebSocket? = null
    private var stopped = true
    private var retrySeconds = 1

    fun start() { stopped = false; connect() }
    fun stop() {
        stopped = true
        handler.removeCallbacksAndMessages(null)
        socket?.close(1000, "Panel client stopped")
        socket = null
        client.dispatcher.executorService.shutdown()
    }

    fun callService(domain: String, service: String, entityId: String, data: JSONObject): Boolean =
        socket?.send(JSONObject().put("type", "call_service").put("id", ids.getAndIncrement())
            .put("domain", domain).put("service", service).put("entity_id", entityId)
            .put("service_data", data).toString()) == true

    fun upsertSchedule(schedule: ControlSchedule): Boolean =
        socket?.send(JSONObject().put("type", "schedule_upsert").put("id", ids.getAndIncrement())
            .put("schedule", schedule.toJson()).toString()) == true

    /**
     * Tell Home Assistant something is wrong with this panel.
     *
     * Its own health journal only arrives inside the diagnostics blob, which
     * nobody reads. This lands in the panel's event list, which the interface
     * already shows.
     */
    /** Everything the panel can say about itself, for its entities. */
    fun reportState(fields: Map<String, Any>): Boolean {
        val body = JSONObject().put("type", "panel_state")
        fields.forEach { (key, value) -> body.put(key, value) }
        return socket?.send(body.toString()) ?: false
    }

    /** What this panel's radio currently sees. Shown in the admin list. */
    fun reportLink(reading: Map<String, Any>): Boolean {
        val body = JSONObject().put("type", "panel_link")
        reading.forEach { (key, value) -> body.put(key, value) }
        return socket?.send(body.toString()) ?: false
    }

    fun reportEvent(message: String, level: String = "warn"): Boolean =
        socket?.send(JSONObject().put("type", "panel_event")
            .put("message", message).put("level", level).toString()) ?: false

    /** Tell the other panels, through Home Assistant, what was done here. */
    fun shareNotifications(action: String, ids: List<String>): Boolean =
        socket?.send(NotificationSync.message(action, ids).toString()) == true

    /** Answer a question; false when there is no connection to carry it. */
    fun answerNotification(id: String, tag: String?, action: String): Boolean =
        socket?.send(QuestionProtocol.answer(id, tag, action).toString()) == true

    fun callPanel(panelId: String) = sendIntercom("intercom_call", JSONObject().put("panel_id", panelId))
    fun answerCall(callId: String) = sendIntercom("intercom_answer", JSONObject().put("call_id", callId))
    fun declineCall(callId: String) = sendIntercom("intercom_decline", JSONObject().put("call_id", callId))
    fun endCall(callId: String) = sendIntercom("intercom_end", JSONObject().put("call_id", callId))

    /** SDP or ICE, passed through Home Assistant without being read. */
    fun sendCallSignal(callId: String, signal: String) =
        sendIntercom("intercom_signal", JSONObject().put("call_id", callId).put("signal", signal))

    private fun sendIntercom(type: String, body: JSONObject) {
        socket?.send(body.put("type", type).toString())
    }

    /** Ask for a span. What comes back is bucketed and ready to draw. */
    fun requestHistory(entityId: String, range: String) {
        socket?.send(
            JSONObject().put("type", "history_request")
                .put("entity_id", entityId).put("range", range).toString(),
        )
    }

    fun deleteSchedule(scheduleId: String): Boolean =
        socket?.send(JSONObject().put("type", "schedule_delete").put("id", ids.getAndIncrement())
            .put("schedule_id", scheduleId).toString()) == true

    private fun connect() {
        if (stopped) return
        onStatus(ConnectionStatus(ConnectionPhase.CONNECTING, "Connecting with paired panel credentials"))
        val http = credentials.baseUrl.toHttpUrl().newBuilder()
            .addPathSegments("api/nspanel_companion/panel/ws")
            .addQueryParameter("panel_id", credentials.panelId).build()
        socket = client.newWebSocket(Request.Builder().url(http)
            .header("Authorization", "Bearer ${credentials.token}").build(), Listener())
    }

    private fun retry(reason: String) {
        if (stopped) return
        val delay = retrySeconds
        retrySeconds = (retrySeconds * 2).coerceAtMost(30)
        onStatus(ConnectionStatus(ConnectionPhase.RETRYING, "$reason. Retrying in ${delay}s"))
        handler.postDelayed(::connect, delay * 1_000L)
    }

    private inner class Listener : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            retrySeconds = 1
            handler.post { onStatus(ConnectionStatus(ConnectionPhase.ONLINE, "Connected with panel-scoped authorization")) }
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            val message = runCatching { JSONObject(text) }.getOrNull() ?: return
            when (message.optString("type")) {
                "initial_states" -> {
                    val values = message.optJSONArray("states") ?: return
                    val states = buildList { for (index in 0 until values.length()) parseState(values.optJSONObject(index))?.let(::add) }
                    val serverTime = message.optLong("server_time_ms", System.currentTimeMillis())
                    val serverTimezone = message.optString("server_timezone", TimeZone.getDefault().id)
                    handler.post { onServerTime(serverTime, serverTimezone); onInitialStates(states) }
                }
                "state_changed" -> parseState(message.optJSONObject("state"))?.let { handler.post { onEntityChanged(it) } }
                "weather_forecast" -> {
                    val entityId = message.optString("entity_id")
                    val forecastType = message.optString("forecast_type")
                    val forecast = message.optJSONArray("forecast") ?: return
                    if (entityId.startsWith("weather.") && forecastType in setOf("daily", "hourly")) {
                        handler.post { onWeatherForecast(entityId, forecastType, forecast) }
                    }
                }
                "schedules" -> {
                    val values = message.optJSONArray("schedules") ?: return
                    val schedules = buildList { for (index in 0 until values.length()) runCatching { ControlSchedule.parse(values.getJSONObject(index)) }.getOrNull()?.let(::add) }
                    handler.post { onSchedules(schedules) }
                }
                "doorbell" -> message.optJSONObject("data")?.let { data -> handler.post { onDoorbellEvent(DoorbellEvent(
                    streamBaseUrl = data.optString("stream_base_url").takeIf(String::isNotBlank),
                    streamName = data.optString("stream_name").takeIf(String::isNotBlank),
                    talkbackUrl = data.optString("talkback_url").takeIf(String::isNotBlank),
                    talkbackKey = data.optString("talkback_key").takeIf(String::isNotBlank),
                    talkUrl = data.optString("talk_url").takeIf(String::isNotBlank),
                    talkKey = data.optString("talk_key").takeIf(String::isNotBlank),
                    quietMode = data.optBoolean("quiet_mode"),
                    chime = data.optString("chime", "off"),
                    chimeVolume = data.optInt("chime_volume", 70),
                    talkbackGain = data.optInt("talkback_gain", 100),
                    autoCloseMs = data.optLong("auto_close_ms").takeIf { it > 0 },
                    talkExtendMs = data.optLong("talk_extend_ms", 15_000L).coerceIn(0L, 60_000L),
                    talkbackTestUrl = data.optString("talkback_test_url").takeIf(String::isNotBlank),
                )) } }
                // Home Assistant asking the panel to restart itself. It only
                // arrives while the socket is being read, which is exactly
                // the case the add-on's ADB path exists to cover.
                "history" -> HistorySeries.parse(message)?.let { series ->
                    handler.post { onHistory(series) }
                }
                "intercom_roster" -> handler.post { onRoster(parseRoster(message)) }
                "intercom_ring" -> handler.post {
                    onRing(
                        message.optString("call_id"),
                        message.optString("name").ifBlank { message.optString("panel_id") },
                        message.optString("ring", "off"),
                        message.optInt("ring_volume", 70),
                        IntercomPolicy.testRing(message),
                    )
                }
                "intercom_calling" -> handler.post { onCalling(message.optString("call_id")) }
                "intercom_answer" -> handler.post { onCallAnswered(message.optString("call_id")) }
                "intercom_signal" -> handler.post {
                    onCallSignal(message.optString("call_id"), message.optString("signal"))
                }
                "intercom_end" -> handler.post { onCallEnded(message.optString("call_id")) }
                "intercom_busy" -> handler.post {
                    onCallBusy(message.optString("name").ifBlank { message.optString("panel_id") })
                }
                "restart" -> handler.post { onRestart() }
                // What the panel's device entities in Home Assistant ask of
                // it: the screen, a restart, a fresh layout, a page.
                // From the notify action: shown, heard, or only listed,
                // as this panel's quiet hours decide.
                "notification" -> message.optJSONObject("data")?.let { data -> handler.post { onNotification(data) } }
                // Read, unread or deleted on another panel, or what was
                // missed while this one was offline. The replay is passed on
                // even when empty: it is what releases what this panel did
                // while it was offline.
                "notification_sync", "notification_sync_replay" -> {
                    val actions = NotificationSync.actions(message)
                    val replay = NotificationSync.isReplay(message)
                    if (actions.isNotEmpty() || replay) handler.post { onNotificationSync(actions, replay) }
                }
                "notification_answered" -> QuestionProtocol.answered(message)?.let { handler.post { onNotificationAnswered(it) } }
                "notification_cleared" -> QuestionProtocol.cleared(message)?.let { handler.post { onNotificationCleared(it) } }
                "backup_power" -> QuestionProtocol.roles(message).let { handler.post { onBackupPower(it) } }
                "command" -> message.optString("command").takeIf(String::isNotBlank)?.let { name ->
                    handler.post { onCommand(name, message) }
                }
                // Unpaired from Home Assistant, said while the panel is
                // still listening. Without this it carries on showing a
                // dashboard it is no longer entitled to until something
                // makes it reconnect and be refused.
                "revoked" -> handler.post { onRevoked() }
            }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            socket = null
            // A 401 here is not proof the pairing is gone. Home Assistant
            // answers 401 for a few moments while it starts, before the
            // integration has loaded its panels, and treating that as a
            // revocation unpaired panels after a power cut. So it is retried
            // like any other failure. The pairing is cleared only by a
            // "revoked" message on a live socket, or by the heartbeat being
            // told in so many words that this panel is revoked or unknown.
            val reason = when (response?.code) {
                401 -> "Home Assistant refused the panel (401), possibly still starting"
                null -> t.message?.take(80) ?: "Connection failed"
                else -> "Home Assistant answered ${response.code}"
            }
            handler.post { retry(reason) }
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            socket = null
            handler.post { retry("Connection closed") }
        }
    }

    private fun parseState(value: JSONObject?): EntityState? {
        value ?: return null
        val entityId = value.optString("entity_id")
        if (!entityId.contains('.')) return null
        return EntityState(entityId, value.optString("state"), value.optJSONObject("attributes") ?: JSONObject())
    }
}

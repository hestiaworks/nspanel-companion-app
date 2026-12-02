package dev.hacompanion.panel

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

class PanelSyncClient(
    private val credentials: PanelCredentials,
    private val currentRevision: () -> String,
    private val diagnostics: () -> String = { "" },
    private val onLayout: (DashboardLayout) -> Unit,
    private val onPanelIdentity: (String) -> Unit = {},
    private val onAuthenticationFailed: () -> Unit = {},
    private val onHealth: (String) -> Unit = {},
) {
    private val handler = Handler(Looper.getMainLooper())
    // The call timeout is the ceiling on the whole exchange. Without it a
    // connection that opened and then went quiet could hold the one call
    // this loop waits on for as long as the socket lasted, and nothing
    // would schedule the next heartbeat in the meantime.
    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .build()
    @Volatile private var stopped = true
    private val sync = Runnable { synchronize() }

    /** Refusals in a row, for the back-off; cleared by any success. */
    private var failures = 0

    /** Elapsed-realtime of the last attempt begun, and of the last success. */
    @Volatile var lastAttemptAt = 0L
        private set
    @Volatile var lastSuccessAt = 0L
        private set

    /** When the next attempt is scheduled to begin, for telling a wait from a stall. */
    @Volatile private var nextDueAt = 0L

    fun start() {
        stopped = false
        failures = 0
        lastAttemptAt = SystemClock.elapsedRealtime()
        nextDueAt = lastAttemptAt
        handler.post(sync)
    }
    fun stop() { stopped = true; handler.removeCallbacks(sync); client.dispatcher.cancelAll() }

    /**
     * Whether the loop has stopped turning while it was meant to be running.
     *
     * One panel's heartbeat went quiet for eleven hours while its websocket
     * stayed connected, for a reason never found. This lets whoever owns the
     * client notice and start a new one rather than wait to find out why.
     */
    fun stalled(nowElapsed: Long): Boolean =
        HeartbeatPolicy.stalled(!stopped, lastAttemptAt, nextDueAt, nowElapsed)

    private fun synchronize() {
        if (stopped) return
        lastAttemptAt = SystemClock.elapsedRealtime()
        val body = JSONObject().put("panel_id", credentials.panelId)
            .put("app_version", BuildConfig.VERSION_NAME)
            .put("layout_revision", currentRevision())
            .put("diagnostics", diagnostics().take(16_384))
            // Sent as its own field, not only inside the report: choosing
            // the thresholds means watching this number move, and a figure
            // buried in a text blob updated on the same beat is not
            // something anyone can watch.
            .put("ambient_light", LightReading.latest ?: JSONObject.NULL)
        val request = Request.Builder()
            .url("${credentials.baseUrl}/api/nspanel_companion/panel/sync")
            .header("Authorization", "Bearer ${credentials.token}")
            .post(body.toString().toRequestBody(JSON)).build()
        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                handler.post {
                    if (stopped) return@post
                    onHealth("Heartbeat failed: ${e.javaClass.simpleName}")
                    schedule(15)
                }
            }
            override fun onResponse(call: Call, response: Response) {
                val status = response.code
                val result = response.use { runCatching { JSONObject(it.body?.string().orEmpty()) }.getOrNull() }
                val reason = result?.optString("reason")?.takeIf(String::isNotBlank)
                handler.post {
                    if (stopped) return@post
                    when (HeartbeatPolicy.verdict(status, reason)) {
                        HeartbeatPolicy.Verdict.UNPAIR -> {
                            stopped = true
                            onAuthenticationFailed()
                            return@post
                        }
                        HeartbeatPolicy.Verdict.BACK_OFF -> {
                            // Not unpaired, only not answered properly: most
                            // often Home Assistant still starting. The layout
                            // and identity in an error body mean nothing.
                            failures += 1
                            val wait = HeartbeatPolicy.backoffSeconds(failures)
                            onHealth(HeartbeatPolicy.describe(status, reason, wait))
                            scheduleExactly(wait)
                            return@post
                        }
                        HeartbeatPolicy.Verdict.OK -> {
                            failures = 0
                            lastSuccessAt = SystemClock.elapsedRealtime()
                            onHealth("Heartbeat online")
                        }
                    }
                    result?.optString("panel_name")?.takeIf(String::isNotBlank)?.let(onPanelIdentity)
                    result?.optJSONObject("layout")?.let { layout ->
                        runCatching { DashboardLayout.parse(layout) }.onSuccess(onLayout)
                    }
                    schedule(result?.optInt("heartbeat_seconds", 15) ?: 15)
                }
            }
        })
    }

    /** The next ordinary heartbeat, at the pace Home Assistant asked for within sane bounds. */
    private fun schedule(seconds: Int) = scheduleExactly(seconds.coerceIn(10, 60))

    private fun scheduleExactly(seconds: Int) {
        handler.post {
            if (stopped) return@post
            handler.removeCallbacks(sync)
            nextDueAt = SystemClock.elapsedRealtime() + seconds * 1_000L
            handler.postDelayed(sync, seconds * 1_000L)
        }
    }

    companion object { private val JSON = "application/json".toMediaType() }
}

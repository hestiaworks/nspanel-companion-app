package dev.hacompanion.panel

import android.content.Context
import android.net.wifi.SupplicantState
import android.net.wifi.WifiConfiguration
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log

/**
 * Keeps an eye on the WiFi link and, when it stays poor, makes the panel
 * choose an access point again.
 *
 * The decisions live in [LinkPolicy] and are tested there. What is here is
 * the Android part: reading the signal, asking the supplicant to reconnect,
 * and remembering how many times that has been tried.
 *
 * Reconnecting rather than toggling the radio: `disconnect()` followed by
 * `reconnect()` re-runs Android's own network selection and takes seconds,
 * where turning WiFi off and on again took three and a half minutes when it
 * was done by hand. A lost link is the exception: when Android has parked
 * the saved network after failed handshakes, reconnecting does nothing, and
 * switching the radio off and on is the only lever an ordinary app has left.
 */
class LinkWatch(context: Context) {

    private val wifi = context.applicationContext
        .getSystemService(Context.WIFI_SERVICE) as? WifiManager

    /** When the signal first went poor, or zero while it is healthy. */
    private var poorSince = 0L
    private var lastAttempt = 0L
    private var attempts = 0
    private var reported = false
    private val lost = LostLinkTracker()
    private val handler = Handler(Looper.getMainLooper())

    /**
     * Where a toggle in progress is written down.
     *
     * A process that dies in the seconds between switching the radio off
     * and on again — a crash, or the updater installing a new APK — would
     * otherwise leave WiFi off for good: the next process sees a radio that
     * is off and no outage it knows of, which is exactly what a person
     * switching WiFi off looks like. So the intent is committed before the
     * radio goes off, and whoever finds it still there finishes the job.
     */
    private val store = context.applicationContext.getSharedPreferences(STORE, Context.MODE_PRIVATE)

    /** True only during this process's own off-and-on, between the two calls. */
    private var toggling = false

    /**
     * The saved network the panel was last connected to, if known.
     *
     * Kept across restarts because the moment it is needed — a lost link —
     * is when it can no longer be read from the radio.
     */
    private var lastNetworkId: Int? = store.getInt(LAST_NETWORK, -1).takeIf { it != -1 }

    /** The signal as it reads now, or null if it cannot be read. */
    val rssi: Int? get() = runCatching { wifi?.connectionInfo?.rssi }.getOrNull()

    /**
     * Everything worth reporting about the link, for the admin list.
     *
     * A weak link does not present as a weak link. It presents as video that
     * takes sixteen seconds, talkback that arrives four seconds late, and
     * timeouts against a service that is plainly running — three faults that
     * look unrelated until someone reads the signal. The access point matters
     * as much as the strength: a panel holding a distant one while a nearer
     * one sits unused is only visible by comparing panels.
     */
    fun reading(): Map<String, Any>? = runCatching {
        val info = wifi?.connectionInfo ?: return@runCatching null
        mapOf(
            "rssi" to info.rssi,
            "bssid" to (info.bssid ?: ""),
            "ssid" to info.ssid.orEmpty().trim('"'),
            "link_speed_mbps" to info.linkSpeed,
            "frequency_mhz" to runCatching { info.frequency }.getOrDefault(0),
        )
    }.getOrNull()

    /**
     * Look once, and act if the link has been bad for long enough.
     *
     * [onGivingUp] is called with a message the moment reconnecting has been
     * tried enough times without improvement — once, not on every look.
     * [onRecord] receives what is worth keeping in the health journal: each
     * attempt on a lost link and what was seen when it was made. [onBack] is
     * called once when a link that was lost long enough to matter returns.
     */
    fun check(
        layout: DashboardLayout,
        onGivingUp: (String) -> Unit,
        onRecord: (String) -> Unit = {},
        onBack: (String) -> Unit = {},
    ) {
        val manager = wifi ?: return
        val recovered = recoverInterruptedToggle()?.also(onRecord) != null
        val info = runCatching { manager.connectionInfo }.getOrNull()
        val radioOn = runCatching { manager.isWifiEnabled }.getOrDefault(true)
        val now = SystemClock.elapsedRealtime()
        val condition = LinkPolicy.condition(
            layout,
            radioOn = radioOn,
            supplicantCompleted = info?.supplicantState == SupplicantState.COMPLETED,
            networkId = info?.networkId ?: -1,
            rssiDbm = info?.rssi ?: LinkPolicy.NO_SIGNAL_DBM,
        )

        if (condition == LinkCondition.GOOD || condition == LinkCondition.POOR) rememberNetwork(info?.networkId)

        // A radio found off is ours only during our own toggle, or when an
        // interrupted one was just finished; otherwise a person switched it.
        when (val step = lost.observe(condition, now, layout, ourToggle = toggling || recovered)) {
            is LostLinkTracker.Step.Attempt -> attemptLost(step.number, radioOn, info?.supplicantState, onRecord)
            is LostLinkTracker.Step.Back -> {
                val message = LinkPolicy.backAfterLost(step.lostForMs, step.attempts)
                Log.i(TAG, message)
                onBack(message)
            }
            LostLinkTracker.Step.None -> Unit
        }

        // A link that is not there is not a weak one. While it is lost, the
        // poor-signal path neither acts nor keeps its clock running, so the
        // five-minute wait starts afresh from a real reading once it returns.
        if (lost.isLost || condition == LinkCondition.OFF) {
            poorSince = 0L
            return
        }
        val reading = info?.rssi ?: return

        if (condition != LinkCondition.POOR) {
            // Recovered, or never poor. Forget everything: the next bad spell
            // is a fresh problem and deserves its own five attempts.
            if (poorSince != 0L) Log.i(TAG, "Signal recovered at $reading dBm")
            poorSince = 0L
            attempts = 0
            reported = false
            return
        }

        if (poorSince == 0L) {
            poorSince = now
            return
        }
        if (LinkPolicy.shouldReport(attempts, reported)) {
            reported = true
            onGivingUp(LinkPolicy.report(reading, attempts))
            return
        }
        val sinceLastAttempt = if (lastAttempt == 0L) Long.MAX_VALUE / 2 else now - lastAttempt
        if (!LinkPolicy.shouldReassociate(now - poorSince, sinceLastAttempt, attempts, LinkPolicy.cooldownMs(layout))) return

        lastAttempt = now
        attempts += 1
        Log.w(TAG, "Signal $reading dBm; reconnecting to choose again (attempt $attempts)")
        runCatching {
            wifi?.disconnect()
            wifi?.reconnect()
        }.onFailure { Log.w(TAG, "Could not reconnect", it) }
    }

    /**
     * One attempt at getting a lost link back, and a record of what was seen.
     *
     * The observation matters as much as the action: whether toggling the
     * radio really clears a parked network on this hardware is not yet
     * known, and the journal is where that will be learned.
     */
    private fun attemptLost(number: Int, radioOn: Boolean, state: SupplicantState?, onRecord: (String) -> Unit) {
        val saved = savedNetworkStatus()
        // Unknown unless at least one network's status could actually be
        // read: a list of failed reflections says nothing either way.
        val parked = saved?.let { networks ->
            LinkPolicy.parked(networks.associate { it.networkId to it.selection?.temporarilyDisabled }, lastNetworkId)
        }
        val action = LinkPolicy.lostAction(number, parked, radioOn)
        val seen = saved?.takeIf { it.isNotEmpty() }?.joinToString("; ") { it.describe() }
            ?: if (saved == null) "saved network status unreadable" else "no saved networks"
        val message = "WiFi lost: attempt $number, ${action.name.lowercase()}; " +
            "radio ${if (radioOn) "on" else "off"}, supplicant ${state ?: "unknown"}; $seen"
        Log.w(TAG, message)
        if (LinkPolicy.journalAttempt(number)) onRecord(message)
        when (action) {
            LostAction.RECONNECT -> runCatching { wifi?.reconnect() }
                .onFailure { onRecord("WiFi reconnect failed: ${it.javaClass.simpleName}") }
            LostAction.TOGGLE -> {
                // Committed, not applied: it has to be on disk before the
                // radio goes off, or a death in between leaves nothing behind.
                store.edit().putBoolean(TOGGLE_PENDING, true).commit()
                toggling = true
                val off = runCatching { wifi?.setWifiEnabled(false) }.getOrNull()
                // Three seconds lets the supplicant actually go down; turning
                // it straight back on can be folded into a no-op.
                handler.postDelayed({
                    val on = runCatching { wifi?.setWifiEnabled(true) }.getOrNull()
                    store.edit().putBoolean(TOGGLE_PENDING, false).commit()
                    toggling = false
                    if (off != true || on != true) onRecord("WiFi toggle: off=$off on=$on")
                }, TOGGLE_OFF_MS)
            }
        }
    }

    /**
     * Finish a toggle that an earlier process started and did not live to end.
     *
     * Called when the app starts and on every look. Returns what to journal
     * when it did something, or null. Never during this process's own toggle,
     * whose radio is meant to be off for those few seconds.
     */
    fun recoverInterruptedToggle(): String? {
        if (toggling || !store.getBoolean(TOGGLE_PENDING, false)) return null
        val on = runCatching { wifi?.setWifiEnabled(true) }.getOrNull()
        store.edit().putBoolean(TOGGLE_PENDING, false).commit()
        val message = "WiFi turned back on after an interrupted toggle" + if (on == true) "" else " (setWifiEnabled=$on)"
        Log.w(TAG, message)
        return message
    }

    private fun rememberNetwork(networkId: Int?) {
        if (networkId == null || networkId == -1 || networkId == lastNetworkId) return
        lastNetworkId = networkId
        store.edit().putInt(LAST_NETWORK, networkId).apply()
    }

    /**
     * What Android thinks of each saved network, or null if it will not say.
     *
     * The selection status is a hidden API, so it is read by reflection and
     * any failure means "unknown". On this panel's Android 8.1 hidden APIs
     * are not yet restricted; on a later release this may simply return null,
     * and the every-second-attempt toggle still covers that case.
     */
    private fun savedNetworkStatus(): List<SavedNetwork>? = runCatching {
        val configs = wifi?.configuredNetworks ?: return@runCatching null
        configs.map { config ->
            SavedNetwork(config.networkId, config.SSID.orEmpty().trim('"'), selectionStatus(config))
        }
    }.getOrNull()

    private fun selectionStatus(config: WifiConfiguration): Selection? = runCatching {
        val status = WifiConfiguration::class.java.getMethod("getNetworkSelectionStatus").invoke(config)
            ?: return@runCatching null
        val type = status.javaClass
        val temporarily = type.getMethod("isNetworkTemporaryDisabled").invoke(status) as Boolean
        val text = runCatching { type.getMethod("getNetworkStatusString").invoke(status) as String? }.getOrNull()
        val reason = runCatching { type.getMethod("getNetworkDisableReasonString").invoke(status) as String? }.getOrNull()
        Selection(temporarily, text, reason)
    }.getOrNull()

    private data class Selection(val temporarilyDisabled: Boolean, val status: String?, val reason: String?)

    private data class SavedNetwork(val networkId: Int, val ssid: String, val selection: Selection?) {
        fun describe(): String = when (selection) {
            null -> "$ssid: status unknown"
            else -> "$ssid: ${selection.status ?: "?"} (${selection.reason ?: "?"})"
        }
    }

    /**
     * Start the five attempts over.
     *
     * Called when a new layout arrives, which is what saving the panel's
     * settings in Home Assistant produces — so the message this sends can
     * tell someone how to ask for another round without needing a control of
     * its own.
     */
    fun reset() {
        poorSince = 0L
        lastAttempt = 0L
        attempts = 0
        reported = false
    }

    private companion object {
        const val TAG = "NSPanelLink"
        const val TOGGLE_OFF_MS = 3_000L
        const val STORE = "link_watch"
        const val TOGGLE_PENDING = "toggle_pending"
        const val LAST_NETWORK = "last_network_id"
    }
}

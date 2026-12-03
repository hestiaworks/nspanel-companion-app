package dev.hacompanion.panel

import org.json.JSONArray
import org.json.JSONObject

data class DashboardLayout(
    val schemaVersion: Int,
    val revision: String,
    val defaultPageId: String,
    val pages: List<DashboardPage>,
    val defaultPageReturnSeconds: Int = 60,
    val weatherCacheMaxAgeMinutes: Int = 360,
    val keepScreenOn: Boolean = false,
    val showClock: Boolean = true,
    val showMicIndicator: Boolean = true,
    val showOutagePill: Boolean = true,
    val micIndicatorLingerSeconds: Int = 15,
    val themeMode: String = "light",
    val themeDark: Boolean = false,
    val navBarMode: NavBarMode = NavBarMode.LISTENER,
    val hideAccessibilityButton: Boolean = false,
    /**
     * The hours the screen is held on, when it is held on at all.
     *
     * A window around [keepScreenOn] rather than a second mechanism:
     * outside it the panel simply stops holding the screen, and the display
     * timeout and the proximity sensor take it from there.
     */
    val screenScheduleEnabled: Boolean = false,
    val screenOnFrom: String = "07:00",
    val screenOnTo: String = "22:00",
    /**
     * Whether the panel sets its own brightness.
     *
     * Off by default, and off means Android's automatic brightness is left
     * alone — a panel that has never been told otherwise must behave on the
     * next update exactly as it did before it.
     */
    val brightnessEnabled: Boolean = false,
    /** Per cent, while the room reads as bright. */
    val brightness: Int = 60,
    /** Per cent, while it reads as dark: a lit panel need not light the room. */
    val darkBrightness: Int = 15,
    /**
     * The readings that count as dark and as bright.
     *
     * Two thresholds rather than one, so there is a band between them where
     * nothing changes. A single line with a sensor that jitters by a few
     * counts would have the screen stepping between two levels all evening.
     *
     * In this hardware's own units, which are not lux: it reads about 8900
     * in a lit room and about 4300 as the evening comes in. The panel
     * reports what it sees so the numbers can be chosen by looking.
     */
    val darkBelow: Int = 3000,
    val brightAbove: Int = 6000,
    /** How long the room must read past a line before the level changes; 0 is at once. */
    val lightSettleSeconds: Int = 10,
    /** Light the screen when the proximity sensor sees someone. */
    val wakeOnApproach: Boolean = false,
    /** How far above the ambient reading counts as someone arriving. */
    val wakeSensitivity: String = "medium",
    /**
     * How long the display stays lit once the panel stops holding it on.
     *
     * Android's own timeout would do this, except that here it is not ours:
     * the vendor's app rests it at two and a quarter hours, so a panel that
     * is not holding its screen on does not really sleep.
     */
    val screenOffAfterSeconds: Int = 30,
    /** Reconnect WiFi when the signal stays poor, for a panel that will not roam. */
    val wifiReconnectEnabled: Boolean = false,
    val wifiReconnectBelowDbm: Int = -70,
    /** Minutes between reconnections while the signal stays poor. */
    val wifiReconnectEveryMinutes: Int = 30,
    /**
     * Keep trying to get back onto a network the panel has lost altogether.
     *
     * On by default, unlike the poor-signal reconnect: a panel that is off
     * the network cannot tell anyone, so it has to look after itself.
     */
    val wifiLostReconnect: Boolean = true,
    /** Minutes between attempts while the link is lost, after the first. */
    val wifiLostEveryMinutes: Int = 2,
    /**
     * WebRTC's own software processing for a call.
     *
     * Both default on, which is what libwebrtc does when asked for nothing.
     * They are software because this panel registers no platform audio
     * effects at all — the hardware AEC and NS the session asks for find
     * nothing to attach to.
     */
    val intercomNoiseSuppression: Boolean = true,
    val intercomAutoGain: Boolean = true,
    /** Answer intercom calls by themselves, microphone muted; see AutoAnswerSettings. */
    val intercomAutoAnswer: Boolean = false,
    val intercomAutoAnswerLingerSeconds: Int = 10,
    val intercomAutoAnswerMaxSeconds: Int = 60,
    /** Quiet hours and notification sounds; see [NotificationSettings]. */
    val notifications: NotificationSettings = NotificationSettings.DEFAULT,

) {
    fun toJson(): JSONObject = JSONObject()
        .put("schema_version", schemaVersion)
        .put("revision", revision)
        .put("default_page_id", defaultPageId)
        .put("default_page_return_seconds", defaultPageReturnSeconds)
        .put("weather_cache_max_age_minutes", weatherCacheMaxAgeMinutes)
        .put("keep_screen_on", keepScreenOn)
        .put("screen_schedule_enabled", screenScheduleEnabled)
        .put("screen_on_from", screenOnFrom)
        .put("screen_on_to", screenOnTo)
        .put("brightness_enabled", brightnessEnabled)
        .put("brightness", brightness)
        .put("dark_brightness", darkBrightness)
        .put("dark_below", darkBelow)
        .put("bright_above", brightAbove)
        .put("light_settle_seconds", lightSettleSeconds)
        .put("intercom", JSONObject()
            .put("noise_suppression", intercomNoiseSuppression)
            .put("auto_gain", intercomAutoGain)
            .put("auto_answer", intercomAutoAnswer)
            .put("auto_answer_linger_seconds", intercomAutoAnswerLingerSeconds)
            .put("auto_answer_max_seconds", intercomAutoAnswerMaxSeconds))
        .put("notifications", notifications.toJson())
        .put("show_clock", showClock)
        .put("show_mic_indicator", showMicIndicator)
        .put("show_outage_pill", showOutagePill)
        .put("mic_indicator_linger_seconds", micIndicatorLingerSeconds)
        .put("theme_mode", themeMode)
        .put("theme_dark", themeDark)
        .put("nav_bar_mode", navBarMode.name.lowercase())
        .put("hide_accessibility_button", hideAccessibilityButton)
        .put("wake_on_approach", wakeOnApproach)
        .put("wake_sensitivity", wakeSensitivity)
        .put("screen_off_after_seconds", screenOffAfterSeconds)
        .put("wifi_reconnect_enabled", wifiReconnectEnabled)
        .put("wifi_reconnect_below_dbm", wifiReconnectBelowDbm)
        .put("wifi_reconnect_every_minutes", wifiReconnectEveryMinutes)
        .put("wifi_lost_reconnect", wifiLostReconnect)
        .put("wifi_lost_every_minutes", wifiLostEveryMinutes)
        .put("pages", JSONArray().apply { pages.forEach { put(it.toJson()) } })

    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
        const val MAX_PAGES = 8
        const val MAX_WIDGETS_PER_PAGE = 12
        /** What Home Assistant offers for spacing poor-signal reconnections. */
        val RECONNECT_EVERY_MINUTES = setOf(10, 15, 30, 60)
        /** What Home Assistant offers for spacing attempts on a lost link. */
        val LOST_EVERY_MINUTES = setOf(2, 5, 10, 15)

        fun parse(text: String): DashboardLayout = parse(JSONObject(text))

        fun parse(json: JSONObject): DashboardLayout {
            val version = json.optInt("schema_version", -1)
            require(version == CURRENT_SCHEMA_VERSION) { "Unsupported layout schema: $version" }
            val revision = json.optString("revision").trim()
            require(revision.isNotEmpty() && revision.length <= 64) { "Invalid layout revision" }
            val values = json.optJSONArray("pages") ?: error("Layout pages are required")
            require(values.length() in 1..MAX_PAGES) { "Layout must contain 1–$MAX_PAGES pages" }
            // A page emptied by widgets this build does not know is dropped:
            // a blank page in the strip is worse than one page fewer.
            val pages = buildList {
                for (index in 0 until values.length()) {
                    val source = values.getJSONObject(index)
                    val page = DashboardPage.parse(source)
                    val declared = source.optJSONArray("widgets")?.length() ?: 0
                    if (declared > 0 && page.widgets.isEmpty()) continue
                    add(page)
                }
            }
            require(pages.map(DashboardPage::id).distinct().size == pages.size) { "Page IDs must be unique" }
            val defaultPageId = json.optString("default_page_id")
                .ifBlank { pages.firstOrNull()?.id.orEmpty() }
            require(pages.isEmpty() || pages.any { it.id == defaultPageId }) { "Default page does not exist" }
            val returnSeconds = json.optInt("default_page_return_seconds", 60)
            require(returnSeconds in 0..3_600) { "Default-page return must be 0–3600 seconds" }
            val cacheMinutes = json.optInt("weather_cache_max_age_minutes", 360)
            require(cacheMinutes in 0..10_080) { "Weather cache age must be 0–10080 minutes" }
            val keepScreenOn = json.optBoolean("keep_screen_on", false)
            val screenScheduleEnabled = json.optBoolean("screen_schedule_enabled", false)
            val screenOnFrom = json.optString("screen_on_from", "07:00")
            val screenOnTo = json.optString("screen_on_to", "22:00")
            val brightnessEnabled = json.optBoolean("brightness_enabled", false)
            val brightness = json.optInt("brightness", 60)
            // night_brightness is what this was called when the level
            // followed the clock; a panel that has not been republished
            // since still carries it.
            val darkBrightness = json.optInt("dark_brightness", json.optInt("night_brightness", 15))
            val darkBelow = json.optInt("dark_below", 3000)
            val brightAbove = json.optInt("bright_above", 6000)
            val lightSettleSeconds = json.optInt("light_settle_seconds", 10).coerceIn(0, 120)
            val intercom = json.optJSONObject("intercom")
            val noiseSuppression = intercom?.optBoolean("noise_suppression", true) ?: true
            val autoGain = intercom?.optBoolean("auto_gain", true) ?: true
            val autoAnswer = intercom?.optBoolean("auto_answer", false) ?: false
            val autoAnswerLinger = (intercom?.optInt("auto_answer_linger_seconds", 10) ?: 10).coerceIn(0, 60)
            val autoAnswerMax = (intercom?.optInt("auto_answer_max_seconds", 60) ?: 60)
                .takeIf { it in setOf(30, 60, 120, 300) } ?: 60
            val showClock = json.optBoolean("show_clock", true)
            val showMicIndicator = json.optBoolean("show_mic_indicator", true)
            val showOutagePill = json.optBoolean("show_outage_pill", true)
            val micIndicatorLingerSeconds = json.optInt("mic_indicator_linger_seconds", 15)
            require(micIndicatorLingerSeconds in 0..60) { "Microphone indicator duration must be 0–60 seconds" }
            val themeMode = json.optString("theme_mode", "light")
            require(themeMode in setOf("light", "dark", "inherit")) { "Invalid panel theme" }
            val themeDark = json.optBoolean("theme_dark", false)
            val navBarMode = NavBarMode.from(json.optString("nav_bar_mode", "listener"))
            val hideAccessibilityButton = json.optBoolean("hide_accessibility_button", false)
            val wakeOnApproach = json.optBoolean("wake_on_approach", false)
            val wakeSensitivity = json.optString("wake_sensitivity", "medium")
                .takeIf { it in setOf("low", "medium", "high") } ?: "medium"
            // Clamped here as well as in Home Assistant: a layout can arrive
            // from a store written by an older version, and a zero here would
            // mean a display that sleeps the instant it is woken.
            val screenOffAfterSeconds = json.optInt("screen_off_after_seconds", 30).coerceIn(10, 600)
            val wifiReconnectEnabled = json.optBoolean("wifi_reconnect_enabled", false)
            val wifiReconnectBelowDbm = json.optInt("wifi_reconnect_below_dbm", -70).coerceIn(-90, -40)
            // Only the choices Home Assistant offers. Anything else is a
            // mistake rather than a request, and the nearest choice to a
            // mistake is still a guess, so it gets the default.
            val wifiReconnectEveryMinutes = json.optInt("wifi_reconnect_every_minutes", 30)
                .takeIf { it in RECONNECT_EVERY_MINUTES } ?: 30
            val wifiLostReconnect = json.optBoolean("wifi_lost_reconnect", true)
            val wifiLostEveryMinutes = json.optInt("wifi_lost_every_minutes", 2)
                .takeIf { it in LOST_EVERY_MINUTES } ?: 2
            // Named, not positional: a field added in the middle of the
            // data class silently re-aims every argument after it that
            // happens to share a type.
            return DashboardLayout(
                schemaVersion = version,
                revision = revision,
                defaultPageId = defaultPageId,
                pages = pages,
                defaultPageReturnSeconds = returnSeconds,
                weatherCacheMaxAgeMinutes = cacheMinutes,
                keepScreenOn = keepScreenOn,
                showClock = showClock,
                showMicIndicator = showMicIndicator,
                showOutagePill = showOutagePill,
                micIndicatorLingerSeconds = micIndicatorLingerSeconds,
                themeMode = themeMode,
                themeDark = themeDark,
                navBarMode = navBarMode,
                hideAccessibilityButton = hideAccessibilityButton,
                screenScheduleEnabled = screenScheduleEnabled,
                screenOnFrom = screenOnFrom,
                screenOnTo = screenOnTo,
                brightnessEnabled = brightnessEnabled,
                brightness = brightness,
                darkBrightness = darkBrightness,
                darkBelow = darkBelow,
                brightAbove = brightAbove,
                lightSettleSeconds = lightSettleSeconds,
                wakeOnApproach = wakeOnApproach,
                wakeSensitivity = wakeSensitivity,
                screenOffAfterSeconds = screenOffAfterSeconds,
                wifiReconnectEnabled = wifiReconnectEnabled,
                wifiReconnectBelowDbm = wifiReconnectBelowDbm,
                wifiReconnectEveryMinutes = wifiReconnectEveryMinutes,
                wifiLostReconnect = wifiLostReconnect,
                wifiLostEveryMinutes = wifiLostEveryMinutes,
                intercomNoiseSuppression = noiseSuppression,
                intercomAutoGain = autoGain,
                intercomAutoAnswer = autoAnswer,
                intercomAutoAnswerLingerSeconds = autoAnswerLinger,
                intercomAutoAnswerMaxSeconds = autoAnswerMax,
                notifications = NotificationSettings.parse(json.optJSONObject("notifications")),
            )
        }

        /**
         * The revision the built-in layout carries.
         *
         * A panel showing this has never been given pages: it is paired and
         * waiting, not misconfigured, and the difference is worth saying.
         */
        const val BUILTIN_REVISION = "builtin-1"

        fun default(): DashboardLayout = DashboardLayout(
            schemaVersion = CURRENT_SCHEMA_VERSION,
            revision = BUILTIN_REVISION,
            defaultPageId = "awaiting",
            // One page, because a panel with no dashboard has one thing to
            // say. Three placeholders put three segments in the strip and
            // let someone swipe between three copies of the same message.
            pages = listOf(DashboardPage("awaiting", "Waiting", emptyList())),
            defaultPageReturnSeconds = 60,
            weatherCacheMaxAgeMinutes = 360,
            keepScreenOn = false,
        )
    }
}

data class DashboardPage(
    val id: String,
    val title: String,
    val widgets: List<DashboardWidget>,
) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("title", title)
        .put("widgets", JSONArray().apply { widgets.forEach { put(it.toJson()) } })

    companion object {
        fun parse(json: JSONObject): DashboardPage {
            val id = json.optString("id").trim()
            require(id.matches(Regex("[A-Za-z0-9_-]{1,32}"))) { "Invalid page ID" }
            val title = json.optString("title").trim().takeIf(String::isNotEmpty) ?: id
            require(title.length <= 48) { "Page title is too long" }
            val values = json.optJSONArray("widgets") ?: JSONArray()
            require(values.length() <= DashboardLayout.MAX_WIDGETS_PER_PAGE) { "Too many widgets" }
            // A widget this build has never heard of is skipped, not fatal.
            // A newer Home Assistant will send types this app does not know,
            // and refusing the whole layout over one of them takes every
            // page with it — which is exactly what an intercom page did to a
            // panel that predated intercom.
            val widgets = buildList {
                for (index in 0 until values.length()) {
                    val widget = values.getJSONObject(index)
                    if (widget.optString("type").trim() !in DashboardWidget.SUPPORTED_TYPES) continue
                    add(DashboardWidget.parse(widget))
                }
            }
            require(widgets.none { it.type in setOf("controls", "entity_button") } || widgets.size <= 4) {
                "A controls page supports at most four controls"
            }
            return DashboardPage(id, title, widgets)
        }
    }
}

data class DashboardWidget(
    val type: String,
    val entityId: String? = null,
    val label: String? = null,
    val forecastDays: Int = 5,
    val showHourly: Boolean = true,
    val icon: String = "auto",
    val showTimer: Boolean = true,
    val timerPresets: List<Int> = listOf(5, 15, 30, 60),
    val cardTap: Boolean? = null,
    val showFanSpeed: Boolean = false,
    val streamBaseUrl: String? = null,
    val streamName: String? = null,
    val talkbackUrl: String? = null,
    val talkbackKey: String? = null,
    val incomingAudio: Boolean = false,
    /**
     * Whether the camera page offers a hold-to-talk button.
     *
     * This replaced a tap_action of none/fullscreen/intercom. Fullscreen
     * meant nothing on a page that is already full-bleed, so the only choice
     * that carried information was the intercom, and a checkbox says it.
     */
    val showIntercom: Boolean = false,
    val showSchedule: Boolean = true,
    val gradualOpenScript: String? = null,
    val gradualCloseScript: String? = null,
    /** The span a history page opens on, until someone picks another. */
    val historyRange: String = "24h",
    /**
     * Read a cover's percentage the other way round.
     *
     * A Zigbee2MQTT motor inverts as a whole: invert it and the open and
     * close buttons come out right while the percentage does not, or the
     * other way about. This settles the percentage on its own, so a curtain
     * at rest can read 0% in a room that calls that open.
     */
    val invertPosition: Boolean = false,
    /**
     * Offer a light's brightness band while it is off.
     *
     * Home Assistant drops the brightness attribute when a light is off, so
     * there is nothing to draw a band from and the sheet falls back to on and
     * off. Setting a level from that band turns the light on at it.
     */
    val brightnessWhenOff: Boolean = false,
    /**
     * Which climate modes to offer, in this order. Empty means whatever the
     * entity reports, which is what a thermostat nobody has configured does.
     */
    val fanModes: List<String> = emptyList(),
    val swingModes: List<String> = emptyList(),
    /**
     * Where the microphone goes, when that is not where the video URL is.
     *
     * [talkbackUrl] does two jobs: audio is posted to it, and a fresh stream
     * URL is fetched from it, because Scrypted's are session scoped. A
     * talkback add-on takes over only the audio — it reaches the doorbell
     * over the camera's own protocol, which is seconds faster — so it needs
     * a field of its own rather than repointing that one.
     *
     * Null means there is no add-on, and the audio goes to [talkbackUrl] as
     * it always did.
     */
    val talkUrl: String? = null,
    val talkKey: String? = null,
    /**
     * A percentage applied to captured talkback audio; 100 sends it as heard.
     *
     * The ring screen has always had this, from the doorbell configuration.
     * A camera page opened from the dashboard had no way to reach it and
     * always used 100, so the setting worked when someone rang and was
     * ignored when you tapped through to the same camera.
     */
    val talkbackGain: Int = 100,
) {
    fun toJson(): JSONObject = JSONObject().put("type", type).apply {
        entityId?.let { put("entity_id", it) }
        label?.let { put("label", it) }
        if (type == "weather") {
            put("forecast_days", forecastDays)
            put("show_hourly", showHourly)
        }
        if (type == "entity_button") {
            put("icon", icon)
            put("show_timer", showTimer)
            put("show_schedule", showSchedule)
            put("timer_presets", JSONArray(timerPresets))
            cardTap?.let { put("card_tap", it) }
            put("show_fan_speed", showFanSpeed)
            put("invert_position", invertPosition)
            put("brightness_when_off", brightnessWhenOff)
            gradualOpenScript?.let { put("gradual_open_script", it) }
            gradualCloseScript?.let { put("gradual_close_script", it) }
            put("history_range", historyRange)
        }
        if (type == "camera") {
            streamBaseUrl?.let { put("stream_base_url", it) }; streamName?.let { put("stream_name", it) }
            talkbackUrl?.let { put("talkback_url", it) }; talkbackKey?.let { put("talkback_key", it) }
            talkUrl?.let { put("talk_url", it) }; talkKey?.let { put("talk_key", it) }
            put("talkback_gain", talkbackGain)
            put("incoming_audio", incomingAudio); put("show_intercom", showIntercom)
        }
    }

    companion object {
        /**
         * The spans a history page offers.
         *
         * Home Assistant decides how many bars each becomes; the panel only
         * asks for a span and draws what comes back.
         */
        val HISTORY_RANGES = setOf("6h", "24h", "7d", "30d")

        val SUPPORTED_TYPES = setOf("thermostat", "weather", "controls", "entity_button", "sensor", "camera", "history", "intercom", "power")

        fun parse(json: JSONObject): DashboardWidget {
            val type = json.optString("type").trim()
            require(type in SUPPORTED_TYPES) { "Unsupported widget: $type" }
            val entityId = json.optString("entity_id").trim().takeIf(String::isNotEmpty)
            require(entityId == null || entityId.matches(Regex("[a-z0-9_]+\\.[a-z0-9_]+"))) {
                "Invalid entity ID"
            }
            val label = json.optString("label").trim().takeIf(String::isNotEmpty)
            require(label == null || label.length <= 48) { "Widget label is too long" }
            val forecastDays = json.optInt("forecast_days", 5)
            require(type != "weather" || forecastDays in setOf(1, 3, 5)) { "Invalid weather forecast length" }
            val showHourly = json.optBoolean("show_hourly", true)
            val icon = json.optString("icon", "auto")
            require(type != "entity_button" || icon in CONTROL_ICONS) { "Invalid control icon" }
            val showTimer = json.optBoolean("show_timer", true)
            val showSchedule = json.optBoolean("show_schedule", true)
            val timerValues = json.optJSONArray("timer_presets")
            val timerPresets = if (timerValues == null) listOf(5, 15, 30, 60) else buildList {
                for (index in 0 until timerValues.length()) add(timerValues.getInt(index))
            }
            require(type != "entity_button" || timerPresets.size in 1..4 && timerPresets.all { it in 1..1_440 }) {
                "Invalid timer presets"
            }
            val cardTap = if (json.has("card_tap")) json.optBoolean("card_tap") else null
            val showFanSpeed = json.optBoolean("show_fan_speed", false)
            val invertPosition = json.optBoolean("invert_position", false)
            val brightnessWhenOff = json.optBoolean("brightness_when_off", false)
            val legacyGradualScript = json.optString("gradual_cover_script").takeIf { it.startsWith("script.") }
            val gradualOpenScript = json.optString("gradual_open_script").takeIf { it.startsWith("script.") } ?: legacyGradualScript
            val gradualCloseScript = json.optString("gradual_close_script").takeIf { it.startsWith("script.") }
            val historyRange = json.optString("history_range", "24h")
                .takeIf { it in HISTORY_RANGES } ?: "24h"
            fun modes(key: String): List<String> {
                val values = json.optJSONArray(key) ?: return emptyList()
                return buildList {
                    for (index in 0 until values.length()) {
                        values.optString(index).trim().takeIf(String::isNotEmpty)?.let(::add)
                    }
                }
            }
            val streamBaseUrl = json.optString("stream_base_url").takeIf(String::isNotBlank)
            val streamName = json.optString("stream_name").takeIf(String::isNotBlank)
            val talkbackUrl = json.optString("talkback_url").takeIf(String::isNotBlank)
            val talkbackKey = json.optString("talkback_key").takeIf(String::isNotBlank)
            val talkUrl = json.optString("talk_url").takeIf(String::isNotBlank)
            val talkKey = json.optString("talk_key").takeIf(String::isNotBlank)
            val talkbackGain = json.optInt("talkback_gain", 100).coerceIn(50, 300)
            val incomingAudio = json.optBoolean("incoming_audio", false)
            // A layout written before the checkbox existed still answers
            // the question, in the old language.
            // optBoolean would read "yes" as true; the shared fixture calls
            // a non-boolean here invalid, so the type is checked rather than
            // coerced.
            val showIntercom = if (json.has("show_intercom")) {
                val raw = json.get("show_intercom")
                require(raw is Boolean) { "show_intercom must be a boolean" }
                raw
            } else {
                json.optString("tap_action") == "intercom"
            }
            require(type != "camera" || streamBaseUrl == null || streamBaseUrl.startsWith("rtsp://") ||
                streamBaseUrl.startsWith("rtsps://") || streamBaseUrl.startsWith("http://") ||
                streamBaseUrl.startsWith("https://")) { "Invalid camera stream URL" }
            return DashboardWidget(type, entityId, label, forecastDays, showHourly, icon, showTimer, timerPresets, cardTap, showFanSpeed, streamBaseUrl, streamName, talkbackUrl, talkbackKey, incomingAudio, showIntercom, showSchedule, gradualOpenScript, gradualCloseScript, historyRange,
                fanModes = modes("fan_modes"), swingModes = modes("swing_modes"),
                invertPosition = invertPosition, brightnessWhenOff = brightnessWhenOff,
                talkUrl = talkUrl, talkKey = talkKey, talkbackGain = talkbackGain)
        }

        val CONTROL_ICONS = setOf(
            "auto", "light", "ceiling-light", "floor-lamp", "wall-light", "led-strip", "spotlight",
            "fan", "ceiling-fan", "ventilation", "power", "switch", "plug", "socket", "curtains", "cover",
            "blinds", "shutter", "garage", "radiator", "air-conditioner", "fireplace", "lock",
            "gate", "pump", "vacuum", "speaker",
            "table-lamp", "chandelier", "pendant-light", "outdoor-light", "night-light", "desk-lamp",
            "desk-fan", "air-purifier", "humidifier", "dehumidifier", "extractor-fan", "power-strip",
            "battery", "solar", "energy", "meter", "ups", "awning", "window", "door", "skylight",
            "thermostat", "heater", "boiler", "temperature", "snowflake", "unlock", "alarm", "shield",
            "camera", "motion", "presence", "bell", "kitchen", "oven", "microwave", "fridge",
            "dishwasher", "washing-machine", "dryer", "coffee", "kettle", "robot-vacuum", "broom",
            "water", "faucet", "sprinkler", "pool", "shower", "television", "music", "radio",
            "gamepad", "projector", "bedroom", "bathroom", "office", "garden", "balcony", "stairs",
        )
    }
}

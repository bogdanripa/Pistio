package app.pistio.core.telemetry

/**
 * What somebody does in the app, as log data: which screens are open (a sheet opens over a screen, and closing it leaves
 * that screen), and which controls they use on them. The same names and fields on both phones. Not thread safe.
 */
class UsageTrail {
    private class Open(val name: String, val at: Double)

    private val open = ArrayList<Open>()
    /** The last screen that was on top, also after it closed: where the next one was opened from. */
    private var last = ""
    private var since = 0.0
    private var screens = 0
    private var taps = 0

    /** The screen on top, or the last one there was. */
    val screen: String get() = open.lastOrNull()?.name ?: last

    fun opened(name: String, now: Double, from: String? = null): Map<String, Any> {
        val before = from ?: screen
        open += Open(name, now)
        last = name
        screens++
        return mapOf("name" to name, "from" to before)
    }

    /** Null when it wasn't open. */
    fun closed(name: String, now: Double): Map<String, Any>? {
        val i = open.indexOfLast { it.name == name }
        if (i < 0) return null
        val s = open.removeAt(i)
        return mapOf("name" to name, "duration_s" to (now - s.at).toInt())
    }

    /** A control used: its name in snake_case, and the screen it's on. */
    fun tap(control: String): Map<String, Any> {
        taps++
        return mapOf("control" to snake(control), "screen" to screen)
    }

    fun sessionStarted(now: Double) { since = now; screens = 0; taps = 0 }

    /** One line per visit, with where it ended. Null when none was started. */
    fun sessionEnded(now: Double): Map<String, Any>? {
        if (since <= 0) return null
        val d = mapOf("duration_s" to (now - since).toInt(), "screens" to screens, "taps" to taps, "last" to screen)
        since = 0.0
        return d
    }

    companion object {
        /** "previewZoomIn" and "Preview zoom in" are "preview_zoom_in". */
        fun snake(s: String): String = s.trim().replace(Regex("(?<=[a-z0-9])(?=[A-Z])"), "_").replace(Regex("[^A-Za-z0-9]+"), "_").trim('_').lowercase()
    }
}

/**
 * How far a new skier gets: each step once per install, as "first / step" with the time since the first open, so the logs
 * show where people give up. Worked out from the events that are logged anyway.
 */
object FirstSteps {
    const val CATEGORY = "first"

    /** The step [event] is, or null. Never for a route preview: a step carries the open ski area, a preview doesn't. */
    fun of(category: String, event: String, data: Map<String, Any?>): String? = when ("$category/$event") {
        "app/start" -> "opened"
        "auth/google_ok", "auth/apple_ok", "account/review_signin_ok" -> "signed_in"
        "auth/server_session" -> "server_session".takeIf { yes(data["ok"]) }
        "ui/tap" -> "onboarded".takeIf { data["control"] == "onboarding_done" || data["control"] == "onboarding_skip" }
        "permission/location_result" -> if (yes(data["granted"])) "location_allowed" else "location_refused"
        "permission/notifications_result" -> if (yes(data["granted"])) "notifications_allowed" else "notifications_refused"
        "area/loaded" -> "map_opened"
        "area/arrived" -> "at_ski_area"
        "recording/start" -> "day_started"
        "recording/day_finished" -> "day_finished"
        "guidance/follow" -> "route_followed"
        "guidance/arrived" -> "route_arrived"
        "voice/command" -> "voice_used"
        "report/saved" -> "report_sent"
        "friends/request_sent", "share_sheet/invite" -> "friend_invited"
        // Android only knows that the share sheet opened.
        "share_sheet/opened" -> "friend_invited".takeIf { data["what"] == "invite" }
        "friends/request_accepted", "friends/bump_friended" -> "friend_added"
        "friends/shake_confirmed" -> "friend_added".takeIf { data["result"] == "friends" }
        else -> null
    }

    /** A yes from either phone (Swift's arrive as numbers). */
    private fun yes(v: Any?) = v == true || (v as? Number)?.toInt() == 1
}

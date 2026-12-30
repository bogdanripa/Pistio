package app.pistio.core.telemetry

/**
 * How fast the app answers, for the logs ("perf"): from the finger leaving the screen to the screen having changed, and the
 * times the app stood still. The phones only take the times; this runs on the log thread. Not thread safe.
 * Bogdan, 30 Dec 2026, after the tabs felt slow to tap: "Responsiveness is important. Maybe log the lag?"
 *
 * One "response" per visit says how it was; a "slow_tap" or "freeze" says where it went wrong, the first [MOST] of a visit.
 */
class LagMeter {
    /**
     * When a tap that acted at [at] (ms) was answered on screen. What it changes is drawn by the second frame; some of it, like
     * the page of a tab, starts a moment later, so a frame that comes late within [WATCHED] counts too.
     */
    class Answer(private val at: Double) {
        private var frames = 0
        private var before = 0.0
        /** The answer was on screen, once [frame] says it's over. */
        var shown = 0.0
            private set

        /** A frame begins at [now]: true when there's nothing more to wait for. */
        fun frame(now: Double): Boolean {
            frames++
            if (frames == 2 || frames > 2 && now - before > LATE_FRAME) shown = now
            before = now
            return frames >= 2 && now - at >= WATCHED
        }
    }

    private val taps = ArrayList<Int>()
    private val menu = ArrayList<Int>()
    private var worst = -1
    private var worstControl = ""
    private var slow = 0
    private var freezes = 0
    private var frozen = 0
    private var longest = 0
    private var told = 0

    /**
     * A tap on [control] was on screen [ms] after the finger left it. [waited]: the part before the app began to act on it
     * (busy with something else), null when the finger wasn't seen: then [ms] counts from there. [screen]: the one on top now, so after a tab it is the page that came. A "slow_tap", or null.
     */
    fun tap(control: String, screen: String, ms: Int, waited: Int?): Map<String, Any>? {
        val name = UsageTrail.snake(control)
        if (ms > worst) { worst = ms; worstControl = name }
        if (taps.size < ENOUGH) taps += ms
        if (name == MENU && menu.size < ENOUGH) menu += ms
        if (ms < SLOW_TAP) return null
        slow++
        if (told++ >= MOST) return null
        return mapOf("control" to name, "screen" to screen, "ms" to ms) + of("waited_ms", waited)
    }

    /** The app stood still for [ms], [sinceTap] ms after [control] was used (null: nothing was yet). A "freeze", or null for a short one. */
    fun freeze(ms: Int, screen: String, control: String?, sinceTap: Int?): Map<String, Any>? {
        if (ms < FREEZE) return null
        freezes++
        frozen += ms
        longest = maxOf(longest, ms)
        if (ms < LONG_FREEZE || told++ >= MOST) return null
        return mapOf("ms" to ms, "screen" to screen) + of("after", control?.let { UsageTrail.snake(it) }) + of("since_tap_ms", sinceTap)
    }

    private fun of(key: String, value: Any?): Map<String, Any> = if (value == null) emptyMap() else mapOf(key to value)

    /** The app left the screen: the visit's "response", or null when nothing was tapped and nothing froze. */
    fun visitEnded(): Map<String, Any>? {
        val out = if (taps.isEmpty() && freezes == 0) null else buildMap<String, Any> {
            put("taps", taps.size)
            if (taps.isNotEmpty()) {
                put("median_ms", at(taps, 0.5)); put("p95_ms", at(taps, 0.95)); put("worst_ms", worst); put("worst_control", worstControl)
                put("slow", slow)
            }
            if (menu.isNotEmpty()) { put("menu_taps", menu.size); put("menu_median_ms", at(menu, 0.5)); put("menu_worst_ms", menu.max()) }
            put("freezes", freezes)
            if (freezes > 0) { put("frozen_ms", frozen); put("longest_freeze_ms", longest) }
        }
        taps.clear(); menu.clear(); worst = -1; worstControl = ""
        slow = 0; freezes = 0; frozen = 0; longest = 0; told = 0
        return out
    }

    /** The smallest time that at least [part] of the taps kept to. */
    private fun at(times: List<Int>, part: Double): Int = times.sorted()[(kotlin.math.ceil(times.size * part).toInt() - 1).coerceIn(times.indices)]

    companion object {
        /** People feel a tap as slow from here (ms). */
        const val SLOW_TAP = 250
        /** The app stood still: counted from [FREEZE] on, as iOS does, and told one by one from [LONG_FREEZE] on (ms). */
        const val FREEZE = 250
        const val LONG_FREEZE = 500
        /** Slow taps and freezes told one by one in a visit: a bad one mustn't fill the log. */
        const val MOST = 20
        const val WATCHED = 100
        const val LATE_FRAME = 50
        private const val ENOUGH = 1000
        /** The tabs at the bottom, on both phones. */
        private const val MENU = "tab"
    }
}

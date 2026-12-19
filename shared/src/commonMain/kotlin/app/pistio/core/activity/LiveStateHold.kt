package app.pistio.core.activity

/**
 * Hysteresis for the live state: what the drawer, Lock Screen, notification and watch show, so they don't flip
 * every time the detector changes its mind (on real days a quarter of the changes came within a minute of the one
 * before: a short stop on a slope, GPS altitude noise in a queue).
 *
 * The detector's own state ([raw]) is what it gets back as `previous` next time; the state shown ([shown]) only
 * follows a new raw state once it has held for [hold] seconds, judged whenever the apps analyse anyway (each new
 * fix, their clock tick): no timer of its own. Shown at once: the first state after "Starting…" and decisive
 * changes (boarding a lift on a clear climb, getting off at its top, see [LiveActivityDetector.verdict]).
 * Never back to "Starting…" once something is known. Times are epoch seconds.
 */
class LiveStateHold(private val hold: Double = HOLD) {
    /** For Swift, which doesn't see Kotlin's default arguments. */
    constructor() : this(HOLD)

    /** The detector's latest state: pass it as `previous` to the next analysis. */
    var raw: ActivityKind? = null
        private set

    /** The state to show. */
    var shown: ActivityKind? = null
        private set

    private var pending: ActivityKind? = null
    private var pendingSince = 0.0

    /** A new verdict at [now]: the state to show. */
    fun offer(verdict: LiveActivityDetector.Verdict, now: Double): ActivityKind? {
        val state = verdict.state
        raw = state
        when {
            state == null || state == shown -> pending = null
            shown == null || verdict.decisive -> show(state)
            pending != state -> { pending = state; pendingSince = now }
            now - pendingSince >= hold -> show(state)
        }
        return shown
    }

    /** Shows [state] at once (a pause, a new recording, the morning loaded at START) and makes it the raw state too. */
    fun reset(state: ActivityKind? = null) {
        raw = state
        show(state)
    }

    private fun show(state: ActivityKind?) {
        shown = state
        pending = null
    }

    companion object {
        /** Seconds a new state must hold before it's shown. */
        const val HOLD = 50.0
    }
}

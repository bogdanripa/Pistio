package app.pistio.core.activity

/**
 * How well the phone's GPS is doing while a ski day records, for the logs: counts and spans, never a position. A day without
 * runs may be a phone that sends few fixes with the screen off, or fixes without a usable altitude, and the two need different fixes.
 */
class TrackQuality {
    private var since: Double? = null
    private var last: Double? = null
    private var fixes = 0
    private var poor = 0
    private var noAltitude = 0
    private var longestGap = 0.0
    private var low: Double? = null
    private var high: Double? = null

    /** The GPS starts (or starts again, after a pause). */
    fun start(now: Double) {
        since = now; last = now
        fixes = 0; poor = 0; noAltitude = 0; longestGap = 0.0; low = null; high = null
    }

    /** One fix the phone gave; [usable]: accurate enough for the track. */
    fun fix(time: Double, usable: Boolean, altitude: Double?) {
        fixes++
        if (!usable) { poor++; return }
        last?.let { longestGap = maxOf(longestGap, time - it) }
        last = maxOf(last ?: time, time)
        if (altitude == null) { noAltitude++; return }
        low = minOf(low ?: altitude, altitude)
        high = maxOf(high ?: altitude, altitude)
    }

    /** What to log, once [EVERY] seconds have passed (or at the end, [force]); the count starts again. Null: not yet. */
    fun report(now: Double, force: Boolean = false): Map<String, Any>? {
        val from = since ?: return null
        if (now - from < if (force) SHORTEST else EVERY) return null
        val out = mapOf<String, Any>("seconds" to (now - from).toInt(), "fixes" to fixes, "poor" to poor, "no_altitude" to noAltitude,
            "longest_gap_s" to maxOf(longestGap, now - (last ?: from)).toInt(),
            "height_span_m" to (low?.let { l -> high?.let { h -> (h - l).toInt() } } ?: -1))
        start(now)
        return out
    }

    companion object {
        const val EVERY = 15 * 60.0
        /** A last stretch shorter than this says nothing. */
        const val SHORTEST = 60.0
    }
}

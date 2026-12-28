package app.pistio.core.social

/**
 * Shake to add a friend, on this phone: tells a shake (a few strong jolts within a second) from the
 * accelerometer, the same way on iPhone and Android. Who else shook is the server's job (server/shake.js).
 *
 * It also remembers how hard the phone was moved, for the logs: a shake that was too gentle to count leaves
 * no other trace.
 */
class ShakeCounter {
    private val jolts = ArrayDeque<Double>()
    private var above = false
    private var lastShake = -1e18

    /** The hardest movement so far, in g (1 is a phone lying still). */
    var strongest = 0.0
        private set
    /** Single jolts strong enough to count, and the shakes they made. */
    var joltCount = 0
        private set
    var shakeCount = 0
        private set

    /** One accelerometer reading: its size in g, at [at] seconds. True when it completes a shake. */
    fun feed(g: Double, at: Double): Boolean {
        if (g > strongest) strongest = g
        // Count jolts, not readings: a jolt is the moment the force crosses the line.
        if (g > JOLT_G) {
            if (!above) { jolts.addLast(at); joltCount++; above = true }
        } else if (g < CALM_G) {
            above = false
        }
        while (jolts.isNotEmpty() && at - jolts.first() > WITHIN_S) jolts.removeFirst()
        if (jolts.size < JOLTS || at - lastShake <= APART_S) return false
        jolts.clear()
        lastShake = at
        shakeCount++
        return true
    }

    companion object {
        /** Low enough for a careful shake in gloves; walking stays under it. */
        const val JOLT_G = 1.8
        const val CALM_G = 1.4
        const val JOLTS = 3
        const val WITHIN_S = 1.0
        /** The same shake never counts twice. */
        const val APART_S = 3.0
    }
}

/**
 * Looking for the other phone, and waiting for them to confirm, takes up to half a minute, in short requests one after
 * the other: one long request dies on the way (a lift's poor signal, a proxy, December 2026 on Android after 15 s) and
 * then nobody is found. After each request that found nothing, [pauseS] says when to ask again.
 */
class AskAgain(private val forS: Double) {
    private var failures = 0
    /** The server answered at least once: nobody was there. Otherwise there was no connection. */
    var answered = false
        private set

    /**
     * [status]: 200 for "nobody yet", else what went wrong (0: no answer at all). Seconds until the next request, or
     * null to stop: the time is up, the server refused, or there is no connection.
     */
    fun pauseS(elapsedS: Double, status: Int): Double? {
        if (status == 200) { answered = true; failures = 0 } else failures++
        val refused = status != 200 && status != 0 && status < 500
        return when {
            refused || failures >= TRIES || elapsedS >= forS -> null
            failures > 0 -> 1.0
            else -> 0.0
        }
    }

    companion object {
        /** One request, in seconds. */
        const val ASK_S = 8
        const val SEARCH_S = 30.0
        const val CONFIRM_S = 30.0
        /** This many failures in a row: no connection. */
        const val TRIES = 4
    }
}

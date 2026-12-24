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
        const val JOLT_G = 2.2
        const val CALM_G = 1.5
        const val JOLTS = 3
        const val WITHIN_S = 1.0
        /** The same shake never counts twice. */
        const val APART_S = 3.0
    }
}

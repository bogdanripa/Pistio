package app.pistio.core.net

import kotlin.math.min
import kotlin.math.pow
import kotlin.random.Random

/**
 * How a periodic server call (friends' locations, shared rides, live lift waits) behaves when the
 * server is having a bad moment: after each failure in a row it waits twice as long before the next
 * try (from [baseS], at most [maxS]), with jitter so a fleet of phones doesn't come back in lockstep
 * right after a deploy. A success ends the streak.
 *
 * It also decides what gets logged: only the first failure of a streak ([failed] returns true), and
 * the end of a streak ([succeeded] returns how long it was). A server that's down for five minutes
 * costs one log line per phone, not one per poll.
 *
 * Times are epoch seconds. Not thread-safe: use it from one loop.
 */
class Backoff(val baseS: Double, val maxS: Double) {
    /** Jitter source in [0, 1); replaced in tests. */
    var random: () -> Double = { Random.nextDouble() }

    /** Failures in the current streak (0 when the last call worked). */
    var failures: Int = 0
        private set

    /** Don't try again before this (epoch seconds); 0 when there's no wait. */
    var nextAt: Double = 0.0
        private set

    /** May the call run now? */
    fun ready(now: Double): Boolean = now >= nextAt

    /** Seconds left to wait (0 when ready). */
    fun waitS(now: Double): Double = (nextAt - now).coerceAtLeast(0.0)

    /** A failure at [now]. True when it's the first of a streak: the one worth logging. */
    fun failed(now: Double): Boolean {
        failures++
        val exp = min(maxS, baseS * 2.0.pow(min(failures - 1, 30)))
        // Half to one and a half times the step, never past the cap.
        nextAt = now + min(maxS, exp * (0.5 + random()))
        return failures == 1
    }

    /** A success. Returns how many failures in a row it ends (0 when there were none). */
    fun succeeded(): Int {
        val n = failures
        failures = 0
        nextAt = 0.0
        return n
    }

    companion object {
        /**
         * Worth retrying later: no answer at all (status 0: timeout, offline, DNS), the server
         * restarting or overloaded (5xx), a timeout from the edge (408) or a rate limit (429).
         * Anything else (400, 403, 404, 410) is a real error: retrying won't change it.
         */
        fun isTransient(status: Int): Boolean = status == 0 || status == 408 || status == 429 || status >= 500

        /** Signed out on the server (expired or revoked session): stop polling, re-establish the session once. */
        fun isSignedOut(status: Int): Boolean = status == 401
    }
}

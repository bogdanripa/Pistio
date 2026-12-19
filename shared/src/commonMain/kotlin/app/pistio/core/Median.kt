package app.pistio.core

import kotlin.math.abs

/**
 * Medians for every speed and wait the apps aggregate. A median says what was typical: one run with a fall in it,
 * or one "queue" that was really a coffee by the station, barely moves it, where it would drag a mean along.
 */
object Median {
    /** The median of [values]: the middle one, or the midpoint of the middle two. Null when there are none. */
    fun of(values: List<Double>): Double? {
        if (values.isEmpty()) return null
        val s = values.sorted()
        val mid = s.size / 2
        return if (s.size % 2 == 1) s[mid] else (s[mid - 1] + s[mid]) / 2
    }

    /**
     * The weighted median of (value, weight) pairs: the value with half the weight on either side (a time-weighted
     * median when the weights are seconds). Where the halfway mark falls exactly between two values it is their
     * midpoint, so equal weights give [of]. Pairs without weight count for nothing; null when nothing is left.
     */
    fun weighted(samples: List<Pair<Double, Double>>): Double? {
        val s = samples.filter { it.second > 0 && !it.first.isNaN() }.sortedBy { it.first }
        if (s.isEmpty()) return null
        val total = s.sumOf { it.second }
        val eps = total * 1e-9
        var acc = 0.0
        for (i in s.indices) {
            acc += s[i].second
            if (abs(acc - total / 2) <= eps && i + 1 < s.size) return (s[i].first + s[i + 1].first) / 2
            if (acc >= total / 2) return s[i].first
        }
        return s.last().first
    }
}

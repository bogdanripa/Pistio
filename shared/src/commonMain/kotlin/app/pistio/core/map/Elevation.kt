package app.pistio.core.map

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sqrt

/**
 * A height OSM gives near the network: an `ele` tag on a lift station, a hut, a peak or a slope's node, pinned to
 * graph node [node]. [offset] is how far (m) the tagged point is from that node (0: the node itself is tagged).
 */
@Serializable
data class HeightMark(val node: Int, val metres: Double, val offset: Double = 0.0)

/**
 * How high every node of a map is. Our server's map files say so for every point ([ResortMap.terrain]): then that's it,
 * and a climb is a climb. Maps from anywhere else don't, and there it's estimated offline from the map alone. No
 * elevation service is asked: that would send where skiers are to a third party, and the map already says a lot.
 *
 * - Heights OSM tags ([ResortMap.heightMarks]: stations, huts, peaks) pin the nodes they're on or next to.
 * - Lifts go up: a lift's top is higher than its bottom, by about [LIFT_GRADIENT] × its length (the lifts at
 *   Campiglio whose both stations carry a height climb 8–38%, most 17–36%).
 * - Slopes flow down from where they start to where they end, at about [PISTE_GRADIENT].
 * - Connectors (walks, skates, station exits) say almost nothing either way.
 *
 * Each of these is a soft constraint on the height difference along a stretch, with an uncertainty that grows with
 * its length; the heights are their least-squares fit (a spring network, solved by conjugate gradients). Where
 * nothing pins the absolute height (no tags in reach) the heights are still right relative to each other.
 *
 * What routing needs is [climb]: how much higher one end of a walk is than the other, *beyond doubt*. When a skier
 * could get from the top end to the bottom one going only down (skiing slopes, riding lifts backwards, short level
 * shuffles between them), the walk is surely uphill and the climb is the estimated rise. Otherwise it's the rise
 * less its uncertainty, taken from the best chain of constraints between the two ends other than the walk itself.
 * Anything unsure is no climb at all, so the walk costs what it always did.
 */
class Elevation private constructor(
    private val height: DoubleArray,
    /** Uncertainty (m) of each node's absolute height; +inf when no tagged height is in reach. */
    private val absoluteSigma: DoubleArray,
    private val climbs: Map<Long, Double>,
    private val nodeCount: Int,
    /** Whether the heights are the terrain's own ([ResortMap.terrain]) rather than worked out from the map. */
    val measured: Boolean = false,
) {
    /** Estimated height (m above sea) of [node], or null when no tagged height is near enough to say. */
    fun height(node: Int): Double? = height.getOrNull(node)?.takeIf { absoluteSigma[node] <= MAX_ABSOLUTE_SIGMA }

    /** Estimated height of [node] relative to the rest of the network (always known; absolute only via [height]). */
    fun relativeHeight(node: Int): Double = height[node]

    /** Nodes with an absolute [height]. */
    val knownCount: Int get() = absoluteSigma.count { it <= MAX_ABSOLUTE_SIGMA }

    /**
     * How far (m) [to] is above [from], counting only what is beyond doubt; 0 for downhill, flat or unsure.
     * Known for the map's connectors (the walks and skates routing can take).
     */
    fun climb(from: Int, to: Int): Double = climbs[key(from, to)] ?: 0.0

    private fun key(a: Int, b: Int) = a.toLong() * nodeCount + b

    companion object {
        /** Typical lift climb per metre of line. */
        const val LIFT_GRADIENT = 0.25
        /** Typical drop of a slope per metre. */
        const val PISTE_GRADIENT = 0.18
        /** Beyond this uncertainty (m) a node's absolute height is not given. */
        const val MAX_ABSOLUTE_SIGMA = 150.0

        private const val UP = 0
        private const val DOWN = 1
        private const val LOOSE = 2
        /** A connector this short (m) counts as level when proving one point is below another. */
        private const val LEVEL_SHUFFLE = 40.0
        /** At most this much level shuffling (m) on the way down... */
        private const val MAX_SHUFFLE = 60.0
        /** ...and at least this much slope or lift (m), within [SEARCH_DESCENT] (less for short walks). */
        private const val SURE_DESCENT = 50.0
        private const val SEARCH_DESCENT = 3000.0

        /** Uncertainty variance (m²) of a tagged height [offset] m from its node. */
        private fun markVariance(offset: Double): Double { val s = 10.0 + 0.3 * offset; return s * s }
        /** Lifts: about ±10% of the line, the spread seen on lifts with both stations tagged. */
        private fun liftVariance(len: Double): Double { val s = 5.0 + 0.10 * len; return s * s }
        /** Slopes: grows with length like a random walk (±45 m over 500 m), whatever the node spacing. */
        private fun pisteVariance(len: Double): Double = 4.0 * len + 4.0
        /** A slope that may be skied both ways, or a connector: up or down, no telling. */
        private fun looseVariance(len: Double): Double = 4.0 * len + 0.25 * len * len + 4.0

        private class Memo(val nodes: List<*>, val edges: List<*>, val marks: List<*>, val elevation: Elevation)
        private var memo: Memo? = null

        /**
         * [estimate], remembered for the last map: a map with community corrections applied is a copy sharing the
         * same nodes and edges, and needn't be worked out again (corrections rename and recolour ways; they never
         * change which way is a lift, a slope or a connector, or which way it runs).
         */
        fun of(map: ResortMap): Elevation {
            memo?.let { if (it.nodes === map.nodes && it.edges === map.edges && it.marks === map.heightMarks) return it.elevation }
            return estimate(map).also { memo = Memo(map.nodes, map.edges, map.heightMarks, it) }
        }

        /** Rises smaller than this (m) between two points are the terrain data's own wobble. */
        const val WOBBLE = 3.0

        private fun measured(map: ResortMap): Elevation {
            val h = map.terrain.toDoubleArray()
            val climbs = HashMap<Long, Double>()
            for (e in map.edges) {
                val rise = h[e.to] - h[e.from]
                if (rise > WOBBLE && map.ways[e.wayId]?.type == WayType.CONNECTOR) climbs[e.from.toLong() * h.size + e.to] = rise
            }
            return Elevation(h, DoubleArray(h.size) { 10.0 }, climbs, h.size, measured = true)
        }

        fun estimate(map: ResortMap): Elevation {
            val n = map.nodes.size
            if (n > 0 && map.terrain.size == n) return measured(map)
            // One constraint per stretch of map (two-way ways have an edge each way; the drawn one comes first).
            val la = ArrayList<Int>()
            val lb = ArrayList<Int>()
            val lMean = ArrayList<Double>()
            val lVar = ArrayList<Double>()
            val lKind = ArrayList<Int>()
            val lLen = ArrayList<Double>()
            val seen = HashSet<String>()
            for (e in map.edges) {
                if (e.from == e.to) continue
                val way = map.ways[e.wayId] ?: continue
                val k = "${e.wayId}|${min(e.from, e.to)}|${maxOf(e.from, e.to)}"
                if (!seen.add(k)) continue
                val len = e.length
                val kind = when {
                    way.type == WayType.LIFT -> UP
                    way.type == WayType.PISTE && !way.bidirectional -> DOWN
                    else -> LOOSE
                }
                val (mean, variance) = when (kind) {
                    UP -> LIFT_GRADIENT * len to liftVariance(len)
                    DOWN -> -PISTE_GRADIENT * len to pisteVariance(len)
                    else -> 0.0 to looseVariance(len)
                }
                la += e.from; lb += e.to; lMean += mean; lVar += variance; lKind += kind; lLen += len
            }
            val ca = la.toIntArray()
            val cb = lb.toIntArray()
            val cMean = lMean.toDoubleArray()
            val cVar = lVar.toDoubleArray()
            val cKind = lKind.toIntArray()
            val cLen = lLen.toDoubleArray()
            val marks = map.heightMarks.filter { it.node in 0 until n }
            val m = ca.size

            // Normal equations of the weighted least squares, matrix-free: A x = rhs.
            val w = DoubleArray(m) { 1.0 / cVar[it] }
            val diag = DoubleArray(n)
            val rhs = DoubleArray(n)
            for (i in 0 until m) {
                diag[ca[i]] += w[i]; diag[cb[i]] += w[i]
                rhs[cb[i]] += w[i] * cMean[i]; rhs[ca[i]] -= w[i] * cMean[i]
            }
            val anchorW = DoubleArray(n)
            for (mk in marks) {
                val aw = 1.0 / markVariance(mk.offset)
                anchorW[mk.node] += aw
                rhs[mk.node] += aw * mk.metres
            }
            // A faint pull to a reference height keeps islands without a tagged height solvable.
            val reference = if (marks.isEmpty()) 1500.0 else marks.map { it.metres }.average()
            val gauge = 1.0 / (3000.0 * 3000.0)
            for (i in 0 until n) { anchorW[i] += gauge; rhs[i] += gauge * reference; diag[i] += anchorW[i] }

            fun multiply(x: DoubleArray, out: DoubleArray) {
                for (i in 0 until n) out[i] = anchorW[i] * x[i]
                for (i in 0 until m) {
                    val d = w[i] * (x[ca[i]] - x[cb[i]])
                    out[ca[i]] += d; out[cb[i]] -= d
                }
            }

            // Start from the constraints walked out from the tagged heights, so the solver has little left to do.
            val x = initialGuess(n, ca, cb, cMean, marks, reference)
            val r = DoubleArray(n)
            val ap = DoubleArray(n)
            multiply(x, ap)
            for (i in 0 until n) r[i] = rhs[i] - ap[i]
            val z = DoubleArray(n) { r[it] / diag[it] }
            val p = z.copyOf()
            var rz = dot(r, z)
            val rhsNorm = sqrt(dot(rhs, rhs)).coerceAtLeast(1e-12)
            for (iter in 0 until 4 * n + 100) {
                if (sqrt(dot(r, r)) <= 1e-10 * rhsNorm) break
                multiply(p, ap)
                val pap = dot(p, ap)
                if (pap <= 0) break
                val alpha = rz / pap
                for (i in 0 until n) { x[i] += alpha * p[i]; r[i] -= alpha * ap[i] }
                for (i in 0 until n) z[i] = r[i] / diag[i]
                val rzNew = dot(r, z)
                val beta = rzNew / rz
                rz = rzNew
                for (i in 0 until n) p[i] = z[i] + beta * p[i]
            }

            // Uncertainty: along the best chain of constraints (variances add in series; more chains only help).
            val ground = n
            val adjList = Array(n + 1) { ArrayList<Int>() } // constraint index, or -(mark index + 1)
            for (i in 0 until m) { adjList[ca[i]] += i; adjList[cb[i]] += i }
            for ((j, mk) in marks.withIndex()) { adjList[mk.node] += -(j + 1); adjList[ground] += -(j + 1) }
            val adj = Array(n + 1) { adjList[it].toIntArray() }
            fun other(c: Int, at: Int): Pair<Int, Double> =
                if (c >= 0) (if (ca[c] == at) cb[c] else ca[c]) to cVar[c]
                else { val mk = marks[-c - 1]; (if (at == ground) mk.node else ground) to markVariance(mk.offset) }

            /** Smallest summed variance from [from] to every node within [cap], skipping constraints between [skipA] and [skipB]. */
            fun chain(from: Int, cap: Double, target: Int = -1, skipA: Int = -1, skipB: Int = -1): DoubleArray? {
                val dist = DoubleArray(n + 1) { Double.POSITIVE_INFINITY }
                dist[from] = 0.0
                val heap = app.pistio.core.routing.MinHeap()
                heap.push(0.0, from)
                while (true) {
                    val (d, u) = heap.pop() ?: break
                    if (d > dist[u]) continue
                    if (u == target) return dist
                    for (c in adj[u]) {
                        if (c >= 0 && ((ca[c] == skipA && cb[c] == skipB) || (ca[c] == skipB && cb[c] == skipA))) continue
                        val (v, variance) = other(c, u)
                        val nd = d + variance
                        if (nd < dist[v] && nd <= cap) { dist[v] = nd; heap.push(nd, v) }
                    }
                }
                return if (target < 0) dist else null
            }

            val absVar = if (marks.isEmpty()) DoubleArray(n + 1) { Double.POSITIVE_INFINITY }
                else chain(ground, MAX_ABSOLUTE_SIGMA * MAX_ABSOLUTE_SIGMA)!!
            val absoluteSigma = DoubleArray(n) { sqrt(absVar[it]) }

            /**
             * Is [low] surely below [high]? Yes when a skier could get from [high] to [low] going only down: skiing
             * slopes, riding lifts backwards, and nothing but short level shuffles between them.
             */
            fun surelyBelow(high: Int, low: Int, horizon: Double): Boolean {
                val shuffle = DoubleArray(n) { Double.POSITIVE_INFINITY } // connector metres used
                val descent = DoubleArray(n) // slope and lift metres down, on that way
                shuffle[high] = 0.0
                val heap = app.pistio.core.routing.MinHeap()
                heap.push(0.0, high)
                while (true) {
                    val (s, u) = heap.pop() ?: break
                    if (s > shuffle[u]) continue
                    if (u == low) return descent[u] >= SURE_DESCENT
                    for (c in adj[u]) {
                        if (c < 0) continue
                        if ((ca[c] == high && cb[c] == low) || (ca[c] == low && cb[c] == high)) continue
                        val (v, ds, dd) = when (cKind[c]) {
                            DOWN -> if (ca[c] == u) Triple(cb[c], 0.0, cLen[c]) else continue
                            UP -> if (cb[c] == u) Triple(ca[c], 0.0, cLen[c]) else continue
                            else -> if (cLen[c] <= LEVEL_SHUFFLE) Triple(if (ca[c] == u) cb[c] else ca[c], cLen[c], 0.0) else continue
                        }
                        val ns = s + ds
                        val nd = descent[u] + dd
                        if (ns > MAX_SHUFFLE || nd > horizon) continue
                        if (ns < shuffle[v] || (ns == shuffle[v] && nd > descent[v])) {
                            shuffle[v] = ns; descent[v] = nd; heap.push(ns, v)
                        }
                    }
                }
                return false
            }

            // Climbs along connectors, the stretches routing walks or skates. Surely uphill: the estimated rise.
            // Otherwise only what's beyond its uncertainty.
            val climbs = HashMap<Long, Double>()
            for (e in map.edges) {
                if (map.ways[e.wayId]?.type != WayType.CONNECTOR || e.from == e.to) continue
                val rise = x[e.to] - x[e.from]
                if (rise <= 1.0) continue
                val sure = if (surelyBelow(e.to, e.from, min(SEARCH_DESCENT, 300.0 + 5 * e.length))) rise else {
                    val d = chain(e.from, rise * rise, target = e.to, skipA = e.from, skipB = e.to) ?: continue
                    rise - sqrt(d[e.to])
                }
                if (sure > 0) climbs[e.from.toLong() * n + e.to] = sure
            }
            return Elevation(x, absoluteSigma, climbs, n)
        }

        private fun initialGuess(n: Int, ca: IntArray, cb: IntArray, mean: DoubleArray, marks: List<HeightMark>, reference: Double): DoubleArray {
            val x = DoubleArray(n) { Double.NaN }
            val adj = Array(n) { ArrayList<Int>() }
            for (i in ca.indices) { adj[ca[i]] += i; adj[cb[i]] += i }
            val queue = ArrayDeque<Int>()
            for (mk in marks) if (x[mk.node].isNaN()) { x[mk.node] = mk.metres; queue += mk.node }
            fun flood() {
                while (queue.isNotEmpty()) {
                    val u = queue.removeFirst()
                    for (c in adj[u]) {
                        val (v, h) = if (ca[c] == u) cb[c] to x[u] + mean[c] else ca[c] to x[u] - mean[c]
                        if (x[v].isNaN()) { x[v] = h; queue += v }
                    }
                }
            }
            flood()
            for (i in 0 until n) if (x[i].isNaN()) { x[i] = reference; queue += i; flood() }
            return x
        }

        private fun dot(a: DoubleArray, b: DoubleArray): Double {
            var s = 0.0
            for (i in a.indices) s += a[i] * b[i]
            return s
        }

        /**
         * Walking uphill in ski boots, as a multiple of the time on the flat (Tobler's hiking function, uphill side:
         * exp(3.5 × grade)): 10% ×1.4, 25% ×2.4, 40% ×4.1. Downhill and flat: 1.
         */
        fun uphillTimeFactor(climb: Double, length: Double): Double {
            if (climb <= 0 || length <= 0) return 1.0
            return exp(3.5 * min(climb / length, 1.0))
        }

        /**
         * What an uphill walk costs when choosing a route, as a multiple of the flat: the [uphillTimeFactor], and
         * then more for every metre climbed, since a climb in ski boots, skis on the shoulder, is the leg nobody
         * wants when a lift goes there: 10 m up a 40 m walk ×6.4, 30 m up 230 m ×9.5, at most ×[MAX_UPHILL_WEIGHT].
         * The ETA uses the time factor alone. Where the terrain's own heights are known, [climbOnFoot] counts instead.
         */
        fun uphillRouteWeight(climb: Double, length: Double): Double {
            if (climb <= 0 || length <= 0) return 1.0
            return min(MAX_UPHILL_WEIGHT, uphillTimeFactor(climb, length) * (1 + climb / CLIMB_SCALE))
        }

        /** Every this many metres climbed on foot weighs as much again as the walk itself. */
        const val CLIMB_SCALE = 6.0
        const val MAX_UPHILL_WEIGHT = 20.0

        /**
         * What climbing [metres] in one walk weighs when choosing a route (s), on top of its minutes. Bogdan, 2026-12-24:
         * "99% of the time skiers go down, not up. you go up only as a last resort". So every metre up weighs as much
         * as [METRE_UP] of slopes and lifts, however gently it rises; the first [WOBBLE] may not even be there.
         */
        fun climbOnFoot(metres: Double): Double = maxOf(0.0, metres - WOBBLE) * METRE_UP
        const val METRE_UP = 600.0

        /** "2179", "2179 m", "2,179" (thousands), "1850.5"; null when unreadable or implausible. */
        fun parseEle(v: String?): Double? {
            val s = v?.trim()?.lowercase()?.removeSuffix("m")?.trim()?.replace(",", "")?.takeIf { it.isNotEmpty() } ?: return null
            return s.toDoubleOrNull()?.takeIf { abs(it) < 9000 }
        }
    }
}

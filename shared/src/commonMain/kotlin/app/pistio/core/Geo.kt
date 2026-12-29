package app.pistio.core

import kotlinx.serialization.Serializable
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

private const val EARTH_RADIUS_M = 6_371_008.8
private const val DEG = kotlin.math.PI / 180

/** A WGS84 coordinate. */
@Serializable
data class Coordinate(val latitude: Double, val longitude: Double) {
    val isValid: Boolean
        get() = latitude in -90.0..90.0 && longitude in -180.0..180.0 && !(latitude == 0.0 && longitude == 0.0)

    /** Great-circle distance in metres (haversine). */
    fun distanceTo(other: Coordinate): Double {
        val lat1 = latitude * DEG
        val lat2 = other.latitude * DEG
        val dLat = lat2 - lat1
        val dLon = (other.longitude - longitude) * DEG
        val a = sin(dLat / 2) * sin(dLat / 2) + cos(lat1) * cos(lat2) * sin(dLon / 2) * sin(dLon / 2)
        return 2 * EARTH_RADIUS_M * atan2(sqrt(a), sqrt(1 - a))
    }
}

/** One GPS fix. [time] is Unix epoch seconds (fractional). */
@Serializable
data class TrackPoint(
    val time: Double,
    val coordinate: Coordinate,
    val altitude: Double? = null,
    val horizontalAccuracy: Double? = null,
    val speed: Double? = null,
    /** Rides since the fix before this one that only the pressure sensor saw (see [app.pistio.core.activity.UnseenRides]). */
    val unseen: List<app.pistio.core.activity.UnseenRide>? = null,
) {
    /** For Swift, which doesn't see Kotlin's default arguments. */
    constructor(time: Double, coordinate: Coordinate, altitude: Double?, horizontalAccuracy: Double?, speed: Double?) :
        this(time, coordinate, altitude, horizontalAccuracy, speed, null)
}

@Serializable
data class BoundingBox(
    val minLatitude: Double,
    val minLongitude: Double,
    val maxLatitude: Double,
    val maxLongitude: Double,
) {
    fun contains(c: Coordinate): Boolean =
        c.latitude in minLatitude..maxLatitude && c.longitude in minLongitude..maxLongitude

    val center: Coordinate get() = Coordinate((minLatitude + maxLatitude) / 2, (minLongitude + maxLongitude) / 2)

    /** This box grown by about [metres] on every side. */
    fun expanded(metres: Double): BoundingBox {
        val dLat = metres / 110_540.0
        val dLon = metres / (111_320.0 * max(0.1, cos(center.latitude * DEG)))
        return BoundingBox(minLatitude - dLat, minLongitude - dLon, maxLatitude + dLat, maxLongitude + dLon)
    }

    companion object {
        fun enclosing(coords: List<Coordinate>): BoundingBox? {
            if (coords.isEmpty()) return null
            return BoundingBox(
                coords.minOf { it.latitude }, coords.minOf { it.longitude },
                coords.maxOf { it.latitude }, coords.maxOf { it.longitude },
            )
        }

        /** A box of roughly ±[metres] around a point. */
        fun around(c: Coordinate, metres: Double): BoundingBox {
            val dLat = metres / 110_540.0
            val dLon = metres / (111_320.0 * max(0.1, cos(c.latitude * DEG)))
            return BoundingBox(c.latitude - dLat, c.longitude - dLon, c.latitude + dLat, c.longitude + dLon)
        }
    }
}

object Geo {
    /** Length of a polyline in metres. */
    fun pathLength(coords: List<Coordinate>): Double {
        var total = 0.0
        for (i in 1 until coords.size) total += coords[i - 1].distanceTo(coords[i])
        return total
    }

    /** The point [distance] metres along [path], its end when it's shorter. */
    fun along(path: List<Coordinate>, distance: Double): Coordinate {
        var rest = distance
        for (i in 1 until path.size) {
            val (a, b) = path[i - 1] to path[i]
            val d = a.distanceTo(b)
            if (d > 0 && rest <= d) return Coordinate(a.latitude + (b.latitude - a.latitude) * rest / d,
                a.longitude + (b.longitude - a.longitude) * rest / d)
            rest -= d
        }
        return path.last()
    }

    /** The point of the stretch from [a] to [b] that is nearest to [p]. */
    fun nearestOnSegment(p: Coordinate, a: Coordinate, b: Coordinate): Coordinate {
        val k = cos(p.latitude * DEG) * 111_320.0
        val dx = (b.longitude - a.longitude) * k
        val dy = (b.latitude - a.latitude) * 110_540
        val len2 = dx * dx + dy * dy
        if (len2 <= 0) return a
        val t = (((p.longitude - a.longitude) * k * dx + (p.latitude - a.latitude) * 110_540 * dy) / len2).coerceIn(0.0, 1.0)
        return Coordinate(a.latitude + (b.latitude - a.latitude) * t, a.longitude + (b.longitude - a.longitude) * t)
    }

    /** Approximate point-to-segment distance in metres (local equirectangular projection). */
    fun distanceToSegment(p: Coordinate, a: Coordinate, b: Coordinate): Double {
        val k = cos(p.latitude * DEG) * 111_320.0
        val ax = (a.longitude - p.longitude) * k
        val ay = (a.latitude - p.latitude) * 110_540
        val bx = (b.longitude - p.longitude) * k
        val by = (b.latitude - p.latitude) * 110_540
        val dx = bx - ax
        val dy = by - ay
        val len2 = dx * dx + dy * dy
        val t = if (len2 > 0) min(1.0, max(0.0, -(ax * dx + ay * dy) / len2)) else 0.0
        val x = ax + t * dx
        val y = ay + t * dy
        return sqrt(x * x + y * y)
    }

    /** Distance from a point to a polyline. */
    fun distanceToPath(p: Coordinate, path: List<Coordinate>): Double {
        if (path.isEmpty()) return Double.POSITIVE_INFINITY
        if (path.size == 1) return p.distanceTo(path[0])
        var best = Double.POSITIVE_INFINITY
        for (i in 1 until path.size) best = min(best, distanceToSegment(p, path[i - 1], path[i]))
        return best
    }
}

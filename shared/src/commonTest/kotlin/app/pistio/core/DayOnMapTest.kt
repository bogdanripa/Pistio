package app.pistio.core

import app.pistio.core.activity.ActivityKind
import app.pistio.core.activity.DayOnMap
import app.pistio.core.activity.SkiDay
import app.pistio.core.activity.TrackSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DayOnMapTest {
    private val map = SampleResort.map()

    /** Points along [path] at [speed] m/s, 1 Hz, with altitude from [alt] (0..1 progress → metres). */
    private fun along(path: List<Coordinate>, t0: Double, speed: Double, alt: (Double) -> Double): List<TrackPoint> {
        val legs = path.zipWithNext()
        val total = legs.sumOf { (a, b) -> a.distanceTo(b) }
        val out = mutableListOf<TrackPoint>()
        var s = 0.0
        var t = t0
        while (s <= total) {
            var rest = s
            var c = path.last()
            for ((a, b) in legs) {
                val d = a.distanceTo(b)
                if (rest <= d) {
                    val f = rest / d
                    c = Coordinate(a.latitude + (b.latitude - a.latitude) * f, a.longitude + (b.longitude - a.longitude) * f)
                    break
                }
                rest -= d
            }
            out += TrackPoint(t, c, altitude = alt(s / total), speed = speed)
            s += speed
            t += 1.0
        }
        return out
    }

    @Test
    fun gondolaWithLevelMiddleIsOneRideAndSlopesAreNamed() {
        val lift = map.ways.values.first { it.name == "Fortini" }
        // Climbs 150 m, runs level (dipping 10 m) for the middle third, climbs 150 m more: one cabin ride.
        val ride = along(lift.geometry, 0.0, 4.0) { f ->
            when {
                f < 1.0 / 3 -> 1500 + 450 * f
                f < 2.0 / 3 -> 1650 - 10 * kotlin.math.sin((f - 1.0 / 3) * 3 * kotlin.math.PI)
                else -> 1650 + 450 * (f - 2.0 / 3)
            }
        }
        val red = map.ways.values.first { it.ref == "7" }
        val run = along(red.geometry, ride.last().time + 1, 8.0) { f -> 1800 - 300 * f }
        val day = SkiDay.create(null, TrackSource.RECORDED, null, ride + run)
        assertEquals(1, day.stats.liftRides)

        val legs = DayOnMap(map).legs(day.points, day.segments)
        val lifts = legs.filter { it.kind == ActivityKind.LIFT }
        assertEquals(listOf("Fortini"), lifts.map { it.way?.name })
        val skied = legs.filter { it.kind == ActivityKind.SKIING && it.duration > 20 }
        assertTrue(skied.isNotEmpty() && skied.all { it.way?.ref == "7" }, skied.map { it.way?.displayName }.toString())
        assertTrue(skied.sumOf { it.vertical } > 250)
    }
}

package app.pistio.core

import app.pistio.core.activity.ActivityKind
import app.pistio.core.activity.DayLeg
import app.pistio.core.activity.LiftQueue
import app.pistio.core.activity.QueueTotals
import app.pistio.core.activity.SkiDayStats
import app.pistio.core.activity.StatsCalculator
import app.pistio.core.map.PisteDifficulty
import app.pistio.core.map.WayType
import app.pistio.core.routing.PaceBook
import app.pistio.core.routing.SkierProfile
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Speeds and waits are medians: what was typical, not dragged by one fall, one stop, one coffee by the lift. */
class MedianTest {
    @Test
    fun oddEvenAndEmpty() {
        assertEquals(120.0, Median.of(listOf(300.0, 60.0, 120.0)))
        assertEquals(150.0, Median.of(listOf(60.0, 120.0, 180.0, 240.0)))
        assertEquals(42.0, Median.of(listOf(42.0)))
        assertNull(Median.of(emptyList()))
        assertNull(Median.weighted(emptyList()))
    }

    @Test
    fun outliersBarelyMoveIt() {
        val waits = listOf(60.0, 90.0, 120.0, 3000.0)
        assertEquals(105.0, Median.of(waits))
        assertTrue(waits.average() > 800)
    }

    @Test
    fun weightedByTime() {
        assertEquals(10.0, Median.weighted(listOf(10.0 to 300.0, 2.0 to 60.0, 25.0 to 5.0)))
        // Equal weights: the plain median, midpoint included.
        assertEquals(15.0, Median.weighted(listOf(10.0 to 1.0, 20.0 to 1.0)))
        assertEquals(20.0, Median.weighted(listOf(10.0 to 0.0, 20.0 to 1.0)))
    }

    @Test
    fun typicalSpeedIgnoresAFallAndFallsBackBelowTheMinimum() {
        // 60 s at 12 m/s, then a fall: 30 s crawling at 1 m/s.
        val steps = List(60) { 12.0 to 1.0 } + List(30) { 1.0 to 1.0 }
        val dist = steps.sumOf { it.first * it.second }
        val time = steps.sumOf { it.second }
        assertEquals(12.0, StatsCalculator.typicalSpeed(steps, dist, time))
        assertTrue(dist / time < 9, "the mean would have said ${dist / time}")
        // Too few steps to call anything typical: distance over time.
        val few = List(StatsCalculator.MIN_SPEED_STEPS - 1) { 10.0 to 1.0 }
        assertEquals(5.0, StatsCalculator.typicalSpeed(few, 50.0, 10.0))
        assertEquals(0.0, StatsCalculator.typicalSpeed(emptyList(), 0.0, 0.0))
    }

    @Test
    fun aRunsTypicalSpeedIsItsMedian() {
        val start = Coordinate(45.0, 25.0)
        fun at(north: Double) = Coordinate(start.latitude + north / 111_320.0, start.longitude)
        // Flat (no drop), 1 Hz: 60 s at 12 m/s then 30 s at 2 m/s.
        var y = 0.0
        val pts = (0..90).map { i ->
            if (i > 0) y += if (i <= 60) 12.0 else 2.0
            TrackPoint(i.toDouble(), at(y), 2000.0, 5.0, if (i <= 60) 12.0 else 2.0)
        }
        val alt = DoubleArray(pts.size) { 2000.0 }
        val steps = ArrayList<Pair<Double, Double>>()
        val d = StatsCalculator.skiDistance(pts, alt, 0, pts.lastIndex, steps)
        assertEquals(StatsCalculator.skiDistance(pts, alt, 0, pts.lastIndex), d, 1e-9)
        val typical = StatsCalculator.typicalSpeed(steps, d, 90.0)
        assertTrue(abs(typical - 12.0) < 0.2, "$typical")
    }

    @Test
    fun seasonSpeedIsTheDaysMedianWeightedByTime() {
        val days = listOf(
            SkiDayStats(skiingTime = 3 * 3600.0, downhillDistance = 3 * 3600.0 * 10, averageSpeed = 10.0),
            SkiDayStats(skiingTime = 2 * 3600.0, downhillDistance = 2 * 3600.0 * 11, averageSpeed = 11.0),
            // A short day in a whiteout.
            SkiDayStats(skiingTime = 1800.0, downhillDistance = 1800.0 * 2, averageSpeed = 2.0),
        )
        assertEquals(10.0, SkiDayStats.combine(days).averageSpeed)
        // Days saved without a speed: distance over time stands in.
        assertEquals(5.0, SkiDayStats.combine(listOf(SkiDayStats(skiingTime = 100.0, downhillDistance = 500.0))).averageSpeed)
    }

    @Test
    fun queueTotalsGiveTheTypicalWait() {
        fun q(wait: Double) = LiftQueue("l", "Lift", 0.0, wait, wait + 300, Coordinate(45.0, 25.0))
        val t = QueueTotals.of(listOf(q(60.0), q(120.0), q(180.0), q(1800.0)))
        assertEquals(150.0, t.typical)
        assertEquals(0.0, QueueTotals.of(emptyList()).typical)
    }

    @Test
    fun aRedWithAFallDoesNotMakeYouSlowOnReds() {
        val map = SampleResort.map()
        val red = map.ways.values.first { it.type == WayType.PISTE && it.difficulty == PisteDifficulty.INTERMEDIATE }
        fun run(speed: Double, seconds: Double) =
            DayLeg(ActivityKind.SKIING, 0.0, seconds, red, speed * seconds, 200.0, 0.0, red.geometry.first(), red.geometry.last())
        val base = SkierProfile.INTERMEDIATE
        val usual = base.levelSpeedOn(PisteDifficulty.INTERMEDIATE) / 0.85
        val clean = PaceBook().learn(List(4) { run(usual, 120.0) }, emptyList(), base)
        // The same four runs and one more where you waited for friends: 2 m/s for 5 minutes.
        val withStop = PaceBook().learn(List(4) { run(usual, 120.0) } + run(2.0, 300.0), emptyList(), base)
        val a = clean.slopes.getValue("intermediate").factor
        val b = withStop.slopes.getValue("intermediate").factor
        assertTrue(abs(a - b) < 0.02, "$a vs $b")
        // Under the minimum stretches, the day's mean still counts (one slow run is all there is).
        val one = PaceBook().learn(listOf(run(usual / 2, 120.0)), emptyList(), base)
        assertTrue(one.slopes.getValue("intermediate").factor < 1.0)
    }
}

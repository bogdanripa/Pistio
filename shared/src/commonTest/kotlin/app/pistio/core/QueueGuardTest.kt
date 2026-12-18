package app.pistio.core

import app.pistio.core.activity.LiftQueue
import app.pistio.core.activity.LiftQueueDetector
import app.pistio.core.activity.LiveQueueWatcher
import app.pistio.core.activity.SkiDay
import app.pistio.core.activity.TrackSource
import app.pistio.core.map.OsmImporter
import app.pistio.core.map.ResortMap
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A queue sample is only measured and shared when the wait ends in a real ride up that lift. Sitting at the hut by
 * the bottom station (Bogdan's "Queue at Chairlift 40 Nube d'Oro" while he was at the restaurant) never is one.
 */
class QueueGuardTest {
    /**
     *   T top ◄── chair "Nube d'Oro" (40) ── B bottom, a hut 30 m from B
     *   T ── red 74 ──► B;  B ── blue 76 ──► V (skiing away without boarding)
     */
    private val json = """
    {"elements":[
      {"type":"node","id":1,"lat":45.000,"lon":25.000},
      {"type":"node","id":2,"lat":45.010,"lon":25.000},
      {"type":"node","id":3,"lat":45.005,"lon":25.004},
      {"type":"node","id":4,"lat":44.992,"lon":25.006},
      {"type":"node","id":5,"lat":45.00027,"lon":24.99975,"tags":{"amenity":"restaurant","name":"Rifugio"}},
      {"type":"way","id":10,"nodes":[1,2],"tags":{"aerialway":"chair_lift","ref":"40","name":"Nube d'Oro"}},
      {"type":"way","id":11,"nodes":[2,3,1],"tags":{"piste:type":"downhill","piste:difficulty":"intermediate","ref":"74"}},
      {"type":"way","id":12,"nodes":[1,4],"tags":{"piste:type":"downhill","piste:difficulty":"easy","ref":"76"}}
    ]}
    """
    private val map: ResortMap = OsmImporter.build("q", "Q", json)
    private val bottom = Coordinate(45.000, 25.000)
    private val top = Coordinate(45.010, 25.000)
    private val hut = Coordinate(45.00027, 24.99975)
    private val t0 = 1_797_580_000.0

    private fun ride(after: List<TrackPoint>) = along(listOf(bottom, top), after.last().time + 1, 2.3) { f -> 1800 + 300 * f }
    private fun skiDown(t: Double) = along(listOf(top, Coordinate(45.005, 25.004), Coordinate(45.0003, 25.0005)), t, 10.0) { f -> 2100 - 300 * f }
    private fun skiAway(after: List<TrackPoint>) =
        along(listOf(after.last().coordinate, Coordinate(44.992, 25.006)), after.last().time + 1, 9.0) { f -> 1800 - 150 * f }

    /** Sitting indoors: GPS wanders 10–20 m and its altitude drifts (here up 40 m and back), no speed. */
    private fun sit(after: List<TrackPoint>, seconds: Int, at: Coordinate = hut): List<TrackPoint> = (1..seconds).map { s ->
        val wander = 1.2e-4 * sin(s / 97.0)
        TrackPoint(after.last().time + s, Coordinate(at.latitude + wander, at.longitude + 1.2e-4 * cos(s / 131.0)),
            1800 + 40 * sin(s * kotlin.math.PI / seconds), horizontalAccuracy = 25.0, speed = 0.0)
    }

    /** Standing in the line: creeping from [from] to the bottom station over [seconds]. */
    private fun queue(after: List<TrackPoint>, seconds: Int, from: Coordinate): List<TrackPoint> = (1..seconds).map { i ->
        val f = i.toDouble() / seconds
        TrackPoint(after.last().time + i,
            Coordinate(from.latitude + (bottom.latitude - from.latitude) * f + 2e-5 * sin(i * 1.7),
                from.longitude + (bottom.longitude - from.longitude) * f + 2e-5 * cos(i * 2.3)), 1800.0, speed = 0.2)
    }

    /** What the phone measures and shares while recording: the watcher fed every 10 s, as the apps do. */
    private fun shared(points: List<TrackPoint>): List<LiftQueue> {
        val w = LiveQueueWatcher()
        val out = mutableListOf<LiftQueue>()
        for (n in 20..points.size step 10) out += w.update(points.subList(0, n), map)
        out += w.update(points, map)
        return out
    }

    private fun logbook(points: List<TrackPoint>) = SkiDay.create(null, TrackSource.RECORDED, null, points).withLiftQueues(map).liftQueues

    @Test
    fun sittingAtTheHutByTheBottomStationThenSkiingAwayIsNoQueue() {
        val first = along(listOf(bottom, top), t0, 2.3) { f -> 1800 + 300 * f }
        val down = skiDown(first.last().time + 1)
        val walkIn = along(listOf(down.last().coordinate, hut), down.last().time + 1, 1.0) { 1800.0 }
        val lunch = sit(walkIn, 25 * 60)
        val away = skiAway(lunch)
        val day = first + down + walkIn + lunch + away
        assertEquals(emptyList(), shared(day).map { "${it.liftName} ${it.wait}" })
        assertEquals(emptyList(), logbook(day).map { "${it.liftName} ${it.wait}" })
    }

    @Test
    fun aGpsWobbleUpTheLiftLineAtTheHutIsNoRide() {
        // Indoors the fix drifts 120 m up the lift's line and 45 m higher for a few minutes: no ride, no queue.
        val first = along(listOf(bottom, top), t0, 2.3) { f -> 1800 + 300 * f }
        val down = skiDown(first.last().time + 1)
        val lunch = sit(down, 20 * 60)
        val wobbleTo = Coordinate(45.0011, 25.0)
        val wobble = along(listOf(bottom, wobbleTo), lunch.last().time + 1, 0.8) { f -> 1800 + 45 * f }
        val back = along(listOf(wobbleTo, hut), wobble.last().time + 1, 0.8) { f -> 1845 - 45 * f }
        val day = first + down + lunch + wobble + back + skiAway(back)
        assertEquals(emptyList(), shared(day).map { "${it.liftName} ${it.wait}" })
        assertEquals(emptyList(), logbook(day).map { "${it.liftName} ${it.wait}" })
    }

    @Test
    fun queueingFourMinutesThenBoardingIsShared() {
        val first = along(listOf(bottom, top), t0, 2.3) { f -> 1800 + 300 * f }
        val down = skiDown(first.last().time + 1)
        val line = queue(down, 4 * 60, Coordinate(45.0004, 25.0003))
        val up = ride(line)
        val day = first + down + line + up + skiDown(up.last().time + 1)
        val q = shared(day)
        assertEquals(1, q.size, q.toString())
        assertEquals("Chairlift 40 Nube d'Oro", q.single().liftName)
        assertTrue(abs(q.single().wait - 240) < 60, "wait ${q.single().wait}")
        // Shared once the ride is over, so it carries the whole ride, bottom to top.
        assertTrue(abs(q.single().rideEnd - up.last().time) < 30, "ride ${q.single().rideEnd - q.single().boardedAt}")
        // The logbook measures the same wait (and the first ride of the day as a walk-on).
        assertTrue(abs(logbook(day).last().wait - 240) < 60)
    }

    @Test
    fun timePausedAtTheHutIsNotQueueTime() {
        // Standing at the back of the line a minute, the recording paused 8 min (no fixes kept), then 2 min more and the ride.
        val first = along(listOf(bottom, top), t0, 2.3) { f -> 1800 + 300 * f }
        val down = skiDown(first.last().time + 1)
        val back = Coordinate(44.9993, 25.0006)
        val atHut = queue(down, 60, back).map { it.copy(coordinate = Coordinate(back.latitude + 2e-5 * sin(it.time), back.longitude)) }
        val resumed = listOf(atHut.last().copy(time = atHut.last().time + 8 * 60))
        val line = queue(resumed, 2 * 60, back)
        val up = ride(line)
        val day = first + down + atHut + resumed + line + up + skiDown(up.last().time + 1)
        val q = shared(day)
        assertEquals(1, q.size, q.toString())
        assertTrue(q.single().wait < 3 * 60, "wait ${q.single().wait}")
    }

    @Test
    fun anImplausiblyLongWaitIsDropped() {
        assertTrue(LiftQueueDetector.Config().maxQueue <= 30 * 60)
        // 40 minutes creeping in the line: not a real queue measurement.
        val first = along(listOf(bottom, top), t0, 2.3) { f -> 1800 + 300 * f }
        val down = skiDown(first.last().time + 1)
        val line = down + queue(down, 40 * 60, Coordinate(44.9990, 25.0008))
        val day = first + line + ride(line)
        assertEquals(emptyList(), shared(day).map { it.wait })
    }
}

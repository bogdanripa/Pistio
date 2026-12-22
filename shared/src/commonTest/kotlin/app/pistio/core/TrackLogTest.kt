package app.pistio.core

import app.pistio.core.activity.TrackLog
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TrackLogTest {
    private fun track(n: Int, from: Int = 0) =
        (from until n).map { TrackPoint(1000.0 + it, Coordinate(46.2 + it * 1e-5, 10.8), 1500.0 + it, 5.0, 8.0) }

    /** The phone's file, as the apps write it. */
    private var file = ""
    private fun TrackLog.save(points: List<TrackPoint>, ok: Boolean = true): TrackLog.Write? {
        val w = next(points) ?: return null
        if (ok) file = if (w.whole) w.text else file + w.text
        written(w, ok)
        return w
    }

    @Test
    fun aDayIsWrittenOnceNotOverAndOver() {
        val log = TrackLog(); val day = track(3600)
        var bytes = 0
        for (n in 30..3600 step 30) bytes += log.save(day.take(n))!!.text.length
        assertEquals(day, PistioJson.decodePoints(file))
        assertEquals(file.length, bytes)
        assertNull(log.next(day))
    }

    @Test
    fun aCutOffWriteLosesOnlyItsOwnFixesAndTheDayGoesOn() {
        val log = TrackLog(); val day = track(100)
        log.save(day.take(50)); log.save(day.take(80))
        file = file.dropLast(20) + "\u0000\u0000"
        val back = PistioJson.decodePoints(file)
        assertEquals(day.take(79), back)
        // Relaunched: the same file goes on.
        val after = TrackLog().apply { resume(file, back) }
        val more = back + track(100, from = 85)
        assertFalse(after.save(more)!!.whole)
        assertEquals(more, PistioJson.decodePoints(file))
    }

    @Test
    fun aRecordingFromAnOlderVersionGoesOn() {
        val day = track(60)
        file = PistioJson.encodePoints(day.take(40))
        val log = TrackLog().apply { resume(file, PistioJson.decodePoints(file)) }
        assertTrue(assertNotNull(log.save(day)).whole)
        assertEquals(day, PistioJson.decodePoints(file))
    }

    @Test
    fun aFailedWriteIsMadeUpForAndANewDayReplacesTheOld() {
        val log = TrackLog(); val day = track(60)
        log.save(day.take(20)); log.save(day.take(40), ok = false)
        assertTrue(log.save(day.take(50))!!.whole)
        assertEquals(day.take(50), PistioJson.decodePoints(file))
        log.start()
        assertTrue(log.save(track(300, from = 200))!!.whole)
        assertEquals(track(300, from = 200), PistioJson.decodePoints(file))
        // Fixes written twice count once; an empty file is no recording.
        assertEquals(day, PistioJson.decodePoints(PistioJson.encodeLines(day) + PistioJson.encodeLines(day.drop(30))))
        assertFailsWith<Exception> { PistioJson.decodePoints("") }
    }
}

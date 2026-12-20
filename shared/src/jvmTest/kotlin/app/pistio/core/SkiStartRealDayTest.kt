package app.pistio.core

import app.pistio.core.presence.PresenceSample
import app.pistio.core.presence.SkiStartDetector
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Automatic start on real recorded days (personal tracks in ~/.pistio/fixtures, never committed; skipped elsewhere):
 * fed the day's fixes thinned to one every 10 s, as the watching GPS gives them, the detector must say "skiing"
 * within the first 20 minutes of the recording.
 */
class SkiStartRealDayTest {
    private val dir = File(System.getProperty("user.home"), ".pistio/fixtures")

    @Test fun realDaysStartEarly() {
        val days = listOf("day13", "day14", "day15", "day16").map { File(dir, "$it.csv") }.filter { it.isFile }
        if (days.isEmpty()) return
        for (f in days) {
            val fixes = f.readLines().mapNotNull { l ->
                val p = l.split(',')
                val t = p.getOrNull(0)?.toDoubleOrNull() ?: return@mapNotNull null
                PresenceSample(t, Coordinate(p[1].toDouble(), p[2].toDouble()), p[3].toDoubleOrNull(), null)
            }
            var last = -1e9
            val thinned = fixes.filter { s -> (s.time - last >= 10).also { if (it) last = s.time } }
            val d = SkiStartDetector()
            val at = thinned.firstOrNull { d.add(it) != SkiStartDetector.Sign.NONE }?.time
            val start = fixes.first().time
            assertTrue(at != null && at - start <= 20 * 60, "${f.name}: started after ${at?.let { (it - start) / 60 }} min")
            println("${f.name}: automatic start after ${((at!! - start) / 60).toInt()} min")
        }
    }
}

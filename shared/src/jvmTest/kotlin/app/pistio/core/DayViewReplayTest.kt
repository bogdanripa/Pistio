package app.pistio.core

import app.pistio.core.activity.DayInsights
import app.pistio.core.activity.SkiDay
import app.pistio.core.activity.TrackSource
import app.pistio.core.i18n.Lang
import app.pistio.core.i18n.Speech
import app.pistio.core.importing.SkizParser
import app.pistio.core.map.OsmImporter
import java.io.File
import kotlin.test.Test

/**
 * Prints the Logbook day view (header numbers and the timeline, as the apps word them) for recorded days on the
 * Campiglio map, next to what Ski Tracks itself counted (its lifts from the .skiz's Segment.csv). For reviewing
 * the day view against real days. Does nothing unless PISTIO_TRACKS points at a folder of .skiz files (tracks are
 * personal, so they stay outside the repository):
 *
 *     PISTIO_TRACKS=/dir/with/skiz ./gradlew :shared:jvmTest --tests '*DayViewReplayTest*' -i
 */
class DayViewReplayTest {
    @Test
    fun printDayViews() {
        val dir = System.getenv("PISTIO_TRACKS") ?: return
        val map = OsmImporter.build("madonna-di-campiglio", "Campiglio",
            DayViewReplayTest::class.java.getResource("/campiglio-osm.json")!!.readText())
        val sp = Speech(Lang.EN, null)
        val files = File(dir).walk().filter { it.extension.lowercase() == "skiz" }.sortedBy { it.name }.toList()
        for (f in files) {
            val bytes = f.readBytes()
            val parsed = SkizParser.parse(bytes)
            val day = SkiDay.create(parsed.name, TrackSource.SKIZ, f.name, parsed.points).withLiftQueues(map)
            val ins = DayInsights.of(day, map)
            val s = ins.stats
            println("\n=== ${parsed.name} (${day.points.size} points)")
            println("  header: ${s.runs} runs · ${"%.1f".format(s.downhillDistance / 1000)} km · " +
                "${"%.1f".format(s.verticalDescent / 1000)} km vertical · ${s.liftRides} lifts")
            println("  list:   ${ins.runs.size} runs · ${"%.1f".format(ins.runs.sumOf { it.distance } / 1000)} km · " +
                "${"%.1f".format(ins.runs.sumOf { it.vertical } / 1000)} km vertical · ${ins.lifts.size} lifts · " +
                "${ins.entries.count { it.isBreak }} breaks; pieces ${ins.pieces.size}, speed lines ${ins.speedLines.size}")
            for (e in ins.entries) println("  ${clock(e.start)}–${clock(e.end)} ${DayInsights.label(e, sp)}" +
                if (e.isLift) "  (+${e.vertical.toInt()} m)" else "")
            val st = stLifts(bytes)
            if (st.isNotEmpty()) {
                println("  Ski Tracks: ${st.size} lifts")
                for ((a, b, up) in st) println("    ${clock(a)}–${clock(b)} lift +${up.toInt()} m")
            }
        }
    }

    /** Ski Tracks' own lift segments (start, end, metres up) from the archive's Segment.csv. */
    private fun stLifts(skiz: ByteArray): List<Triple<Double, Double, Double>> {
        val zip = app.pistio.core.importing.ZipArchive(skiz)
        val e = zip.entry("Segment.csv") ?: return emptyList()
        return zip.extract(e).decodeToString().lineSequence().map { it.split(',') }
            .filter { it.size > 14 && it[7] == "ski_lift" }
            .map { Triple(it[0].toDouble(), it[1].toDouble(), it[14].toDouble()) }.toList()
    }

    private fun clock(t: Double): String =
        java.time.Instant.ofEpochMilli((t * 1000).toLong()).atZone(java.time.ZoneId.of("Europe/Rome"))
            .let { "%02d:%02d".format(it.hour, it.minute) }
}

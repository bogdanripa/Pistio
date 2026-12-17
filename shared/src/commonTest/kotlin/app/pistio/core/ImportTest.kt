package app.pistio.core

import app.pistio.core.activity.ActivityKind
import app.pistio.core.activity.SkiDay
import app.pistio.core.activity.TrackSource
import app.pistio.core.importing.GpxParser
import app.pistio.core.importing.ImportFile
import app.pistio.core.importing.ImportStatus
import app.pistio.core.importing.SkizParser
import app.pistio.core.importing.TrackImporter
import kotlinx.datetime.Instant
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ImportTest {
    private fun assertNear(expected: Double, actual: Double, tolerance: Double) =
        assertTrue(abs(expected - actual) <= tolerance, "expected $expected ± $tolerance but was $actual")

    @Test
    fun skizDeflatedArchive() {
        val r = SkizParser.parse(Fixtures.sampleSkiz)
        assertEquals("Poiana test day", r.name)
        assertEquals(2040, r.points.size)
        assertNear(45.59, r.points.first().coordinate.latitude, 1e-6)
        assertEquals(1000.0, r.points.first().altitude)
    }

    @Test
    fun segmentationAndStats() {
        val day = SkiDay.create(null, TrackSource.SKIZ, null, SkizParser.parse(Fixtures.sampleSkiz).points)
        assertEquals(2, day.stats.liftRides)
        assertEquals(2, day.stats.runs)
        assertNear(600.0, day.stats.verticalDescent, 60.0)
        assertNear(6.7, day.stats.topSpeed, 0.5)
        assertTrue(day.stats.breakTime > 100)
        assertEquals(ActivityKind.LIFT, day.segments.first().kind)
    }

    @Test
    fun liveViewListsTheSameRunsAsTheStats() {
        val points = SkizParser.parse(Fixtures.sampleSkiz).points
        val live = PistioCore.analyse(points)
        assertEquals(live.stats.runs, live.runs.size)
        assertEquals(listOf(1, 2), live.runs.map { it.number })
        assertNear(live.stats.verticalDescent, live.runs.sumOf { it.vertical }, 1.0)
        assertNear(live.stats.topSpeed, live.runs.maxOf { it.topSpeed }, 0.01)
        assertTrue(live.segments.isNotEmpty())
    }

    @Test
    fun gpxWithNamespacesAndMissingTimes() {
        val gpx = """
            <?xml version="1.0" encoding="UTF-8"?>
            <gpx version="1.1" xmlns="http://www.topografix.com/GPX/1/1">
              <trk><name>Morning</name><trkseg>
                <trkpt lat="45.1" lon="25.1"><ele>1500</ele><time>2024-02-01T09:00:01Z</time></trkpt>
                <trkpt lat="45.2" lon="25.2"><ele>1490</ele></trkpt>
                <trkpt lon='25.3' lat='45.3'><ele>1480.5</ele><time>2024-02-01T09:00:00.500Z</time></trkpt>
              </trkseg></trk>
            </gpx>
        """.trimIndent()
        val r = GpxParser.parse(gpx.encodeToByteArray())
        assertEquals("Morning", r.name)
        assertEquals(2, r.points.size) // untimed point dropped
        assertEquals(1480.5, r.points.first().altitude) // sorted by time
    }

    @Test
    fun bulkImportSplitsDaysAndSkipsDuplicates() {
        val base = 1_700_000_000.0
        val pts = buildString {
            for (day in 0 until 2) for (i in 0 until 100) {
                val t = Instant.fromEpochMilliseconds(((base + day * 86_400 + i) * 1000).toLong())
                append("<trkpt lat=\"${45 + i * 0.0001}\" lon=\"25\"><time>$t</time></trkpt>")
            }
        }
        val gpx = "<gpx><trk><trkseg>$pts</trkseg></trk></gpx>".encodeToByteArray()
        val importer = TrackImporter()
        val first = importer.importFiles(listOf(ImportFile("two-days.gpx", gpx), ImportFile("copy.GPX", gpx)), emptySet(), base)
        assertEquals(ImportStatus.IMPORTED, first[0].status)
        assertEquals(2, first[0].dayCount)
        assertEquals(ImportStatus.DUPLICATE, first[1].status)

        val again = importer.importFiles(listOf(ImportFile("two-days.gpx", gpx)), first[0].days.map { it.fingerprint }.toSet(), base)
        assertEquals(ImportStatus.DUPLICATE, again[0].status)

        val bad = importer.importFiles(listOf(ImportFile("notes.txt", "hello".encodeToByteArray())), emptySet(), base)
        assertEquals(ImportStatus.FAILED, bad[0].status)
    }

    @Test
    fun csvHeaderMillisecondsAndColumnOrder() {
        val csv = """
            timestamp,latitude,longitude,altitude
            1700000000000,45.5,25.5,1200
            1700000001000,45.6,25.6,1190
        """.trimIndent()
        val pts = SkizParser.parseNodesCsv(csv)
        assertEquals(2, pts.size)
        assertEquals(45.5, pts[0].coordinate.latitude)
        assertEquals(1_700_000_000.0, pts[0].time)
    }

    @Test
    fun dayJsonRoundTrip() {
        val day = SkiDay.create("Test", TrackSource.SKIZ, "a.skiz", SkizParser.parse(Fixtures.sampleSkiz).points)
        val back = PistioJson.decodeDay(PistioJson.encodeDay(day))
        assertEquals(day, back)
    }
}

package app.pistio.core

import app.pistio.core.activity.DayInsights
import app.pistio.core.activity.DayPicture
import app.pistio.core.activity.DayPictureArt
import app.pistio.core.activity.DemoDay
import app.pistio.core.activity.PictureFont
import app.pistio.core.i18n.Lang
import app.pistio.core.i18n.Speech
import app.pistio.core.map.OsmImporter
import app.pistio.core.social.ArtStep
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The picture of a day people share, on the real Campiglio map (© OpenStreetMap contributors, ODbL). */
class DayPictureTest {
    private val map = OsmImporter.build("madonna-di-campiglio", "Campiglio", DayPictureTest::class.java.getResource("/campiglio-osm.json")!!.readText())
    private val points = DemoDay.track(map, map.ways.values.first { it.isLift && it.name?.contains("Spinale") == true }.geometry.first(), 1_797_600_000.0)
    private val day = DayInsights.of(PistioCore.recordedDay(points), map)

    /** About as wide as the real fonts, a little wider to be safe. */
    private fun width(s: String, font: PictureFont, size: Double) = s.length * size * if (font == PictureFont.DISPLAY) .5 else .6
    private fun art(d: DayInsights = day, place: String? = "Madonna di Campiglio", lang: Lang = Lang.EN) = DayPicture.art(d, place, "29 Dec 2026", Speech(lang, null), ::width)
    private fun DayPictureArt.lines() = shapes.filter { it.line != 0L }

    @Test
    fun everythingFitsInEveryLanguage() {
        for (lang in Lang.entries) for (place in listOf("Ischgl", "Madonna di Campiglio", "Mayrhofen Hippach Zillertal 3000", "Serre Chevalier Vallée Briançon Villeneuve", null)) {
            val a = art(place = place, lang = lang)
            for (t in a.texts) {
                assertTrue(t.x >= 60 && t.x + width(t.text, t.font, t.size) + t.spacing * t.text.length <= DayPicture.WIDTH - 60, "$lang $place: “${t.text}” is cut")
                assertTrue(t.y - t.size > 0 && t.y < DayPicture.HEIGHT, "$lang $place: “${t.text}” at ${t.y}")
            }
            for (s in a.lines()) for (p in s.steps) assertTrue(p.x in 0.0..DayPicture.WIDTH.toDouble() && p.y in 200.0..900.0, "$lang $place: the track leaves its place: ${p.x}, ${p.y}")
        }
    }

    @Test
    fun itNeverSaysHowFastOrAtWhatTime() {
        val words = art().texts.joinToString(" ") { it.text }
        assertFalse("km/h" in words, words)
        assertFalse(Regex("\\d\\d?:\\d\\d").containsMatchIn(words), words)
        assertTrue("${day.stats.runs}" in words)
        assertTrue("pistioapp.com" in words)
    }

    @Test
    fun theWayFromTheHotelStaysOut() {
        // Recording since the hotel, 12 km south: a drive to the lift.
        val a = points.first()
        val drive = (0 until 600).map { k ->
            a.copy(time = a.time - (600 - k), coordinate = Coordinate(a.coordinate.latitude - (600 - k) * 20 / 110_540.0, a.coordinate.longitude), speed = 20.0)
        }
        val far = DayInsights.of(PistioCore.recordedDay(drive + points), map)
        val drawn = far.pieces.filter { it.entry >= 0 }.flatMap { it.startIndex..it.endIndex }.map { far.points[it].coordinate }
        println("furthest drawn: ${drawn.maxOf { it.distanceTo(a.coordinate) }}")
        val hotel = drive.first().coordinate
        assertTrue(drawn.none { it.distanceTo(hotel) < 5_000 }, "the hotel is on the picture")
    }

    @Test
    fun aHoleInTheRecordingIsNotAStraightRun() {
        val run = day.runs.maxBy { it.distance }
        val from = run.startIndex + (run.endIndex - run.startIndex) / 4
        val gap = points.filterIndexed { i, _ -> i !in from..(run.endIndex - (run.endIndex - run.startIndex) / 4) }
        val d = DayInsights.of(PistioCore.recordedDay(gap), map)
        val whole = art().lines().filter { it.width in 11.0..18.0 }.sumOf { s -> s.steps.count { it.kind == ArtStep.MOVE } }
        val holed = art(d).lines().filter { it.width in 11.0..18.0 }.sumOf { s -> s.steps.count { it.kind == ArtStep.MOVE } }
        assertTrue(holed != whole || d.pieces.size != day.pieces.size, "$whole, $holed")
    }

    @Test
    fun aDayWithoutRunsHasNoPicture() {
        val still = (0..600).map { TrackPoint(1_797_600_000.0 + it, points.first().coordinate, 1500.0, 5.0, 0.0) }
        assertFalse(DayPicture.has(DayInsights.of(PistioCore.recordedDay(still), map)))
        assertTrue(DayPicture.has(day))
    }

    @Test
    fun theFileIsNamedAfterThePlace() {
        assertEquals("Pistio Madonna di Campiglio.png", DayPicture.fileName("Madonna di Campiglio"))
        assertEquals("Pistio Poiana Brașov.png", DayPicture.fileName("Poiana/Brașov"))
        assertEquals("Pistio.png", DayPicture.fileName(null))
    }
}

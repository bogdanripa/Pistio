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
            for (s in a.lines()) for (p in s.steps.filter { it.kind != ArtStep.CLOSE }) assertTrue(p.x in 0.0..DayPicture.WIDTH.toDouble() && p.y in 200.0..900.0, "$lang $place: the drawing leaves its place: ${p.x}, ${p.y}")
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
        // Recording since the hotel, 12 km south and 900 m further down: a drive to the lift.
        val a = points.first()
        val drive = (0 until 600).map { k ->
            a.copy(time = a.time - (600 - k), coordinate = Coordinate(a.coordinate.latitude - (600 - k) * 20 / 110_540.0, a.coordinate.longitude),
                altitude = (a.altitude ?: 1500.0) - (600 - k) * 1.5, speed = 20.0)
        }
        val far = DayInsights.of(PistioCore.recordedDay(drive + points), map)
        val hotel = drive.first().coordinate
        assertTrue(far.points.any { it.coordinate.distanceTo(hotel) < 100 }, "the drive isn't in the recording")
        val ridden = far.entries.filter { it.isLift || it.isRun && it.number > 0 }.flatMap { it.startIndex..it.endIndex }
        assertTrue(ridden.none { far.points[it].coordinate.distanceTo(hotel) < 5_000 }, "the hotel is on the picture")
    }

    @Test
    fun aLongDayStillLooksLikeMountains() {
        val runs = art().lines().count { it.width == 20.0 && it.steps.size > 2 }
        assertEquals(minOf(3, day.stats.runs), runs)
        assertTrue(art().texts.any { it.text.endsWith(" m") }, "no highest point")
    }

    @Test
    fun theLongestRunIsOnIt() {
        val sp = Speech(Lang.EN, null)
        val words = art().texts.map { it.text }
        assertTrue(sp.texts.longestRun.uppercase() in words, "$words")
        assertTrue(DayInsights.distance(day.longestRun!!.distance, sp) in words, "$words")
    }

    @Test
    fun aHoleInTheRecordingStillMakesAPicture() {
        val holed = points.filterIndexed { i, _ -> i % 900 < 620 }
        val d = DayInsights.of(PistioCore.recordedDay(holed), map)
        assertTrue(DayPicture.has(d))
        for (s in art(d).lines()) for (p in s.steps.filter { it.kind != ArtStep.CLOSE }) assertTrue(p.x in 0.0..DayPicture.WIDTH.toDouble() && p.y in 200.0..900.0, "${p.x}, ${p.y}")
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

package app.pistio.core

import app.pistio.core.activity.DayBrag
import app.pistio.core.activity.DayInsights
import app.pistio.core.activity.DayNumber
import app.pistio.core.activity.DayPicture
import app.pistio.core.activity.DayPictureArt
import app.pistio.core.activity.DayPictureBrags
import app.pistio.core.activity.DayPictureLook
import app.pistio.core.activity.DayPictureNumbers
import app.pistio.core.activity.DayPictureStyle
import app.pistio.core.activity.DemoDay
import app.pistio.core.activity.PictureFont
import app.pistio.core.activity.SkiDay
import app.pistio.core.activity.SkiDayStats
import app.pistio.core.activity.TrackSource
import app.pistio.core.i18n.Lang
import app.pistio.core.i18n.Speech
import app.pistio.core.map.OsmImporter
import app.pistio.core.map.ResortInfo
import app.pistio.core.map.ResortMap
import app.pistio.core.map.SkiAreaCatalog
import app.pistio.core.social.ArtStep
import java.io.File
import kotlin.math.roundToInt
import kotlin.random.Random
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
    private val usual = DayPictureLook(DayPictureStyle.CARTOON, listOf(DayNumber.SKIED, DayNumber.VERTICAL, DayNumber.RUNS, DayNumber.LONGEST_RUN), DayBrag.EIFFEL_TOWERS)
    private fun art(d: DayInsights = day, place: String? = "Madonna di Campiglio", lang: Lang = Lang.EN, look: DayPictureLook = usual) =
        DayPicture.art(d, map, look, place, "29 Dec 2026", Speech(lang, null), ::width)
    /** What [count] taps on "another one" show. */
    private fun looks(d: DayInsights = day, on: ResortMap? = map, others: List<SkiDayStats> = emptyList(), count: Int = 40): List<DayPictureLook> {
        val seen = mutableListOf<DayPictureLook>()
        val random = Random(7)
        repeat(count) { seen += DayPicture.next(d, on, others, seen, random) }
        return seen
    }
    private fun DayPictureArt.lines() = shapes.filter { it.line != 0L }

    @Test
    fun everythingFitsInEveryLanguage() {
        for (lang in Lang.entries) for (place in listOf("Ischgl", "Madonna di Campiglio", "Mayrhofen Hippach Zillertal 3000", "Serre Chevalier Vallée Briançon Villeneuve", null)) {
            for (look in looks(count = 25)) {
                val a = art(place = place, lang = lang, look = look)
                for (t in a.texts) {
                    val end = t.x + width(t.text, t.font, t.size) + t.spacing * t.text.length
                    assertTrue(t.x >= 0 && end <= DayPicture.WIDTH, "$lang $place $look: “${t.text}” is cut at $end")
                    assertTrue(t.y - t.size > 0 && t.y < DayPicture.HEIGHT, "$lang $place $look: “${t.text}” at ${t.y}")
                }
            }
            for (s in art(place = place, lang = lang).lines()) for (p in s.steps.filter { it.kind != ArtStep.CLOSE })
                assertTrue(p.x in 0.0..DayPicture.WIDTH.toDouble() && p.y in 200.0..900.0, "$lang $place: the drawing leaves its place: ${p.x}, ${p.y}")
        }
    }

    @Test
    fun itNeverSaysHowFastOrAtWhatTime() {
        for (look in looks()) for (t in art(look = look).texts) {
            assertFalse("km/h" in t.text || Regex("\\d\\d?:\\d\\d").containsMatchIn(t.text), "$look: ${t.text}")
        }
        val words = art().texts.joinToString(" ") { it.text }
        assertFalse("km/h" in words, words)
        assertFalse(Regex("\\d\\d?:\\d\\d").containsMatchIn(words), words)
        assertTrue("${day.stats.runs}" in words)
        assertTrue("pistioapp.com" in words)
    }

    @Test
    fun itSaysWhereAndNotWhatTheFileWasCalled() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "shared/catalog/skiareas.tsv").isFile }
        val catalog = SkiAreaCatalog.parse(File(root, "shared/catalog/skiareas.tsv").readText())
        val imported = DayInsights.of(SkiDay.create("Day 13 - 2026/2027", TrackSource.SKIZ, "Day_13.skiz", points), null)
        assertEquals("Madonna di Campiglio", DayPicture.place(imported, ResortInfo.presets, catalog))
        // Never opened in Pistio: the list of ski areas knows it.
        assertEquals("Campiglio Dolomiti di Brenta", DayPicture.place(imported, emptyList(), catalog))
        // "Ski area near you" is no name, and in none the date stands alone.
        val near = listOf(ResortInfo.around(points.first().coordinate))
        assertEquals(null, DayPicture.place(imported, near, SkiAreaCatalog.EMPTY))
        assertEquals("29 DEC 2026", art(imported, place = null).texts.first().text)
        // A bigger area that only holds a part of the runs loses to the one with all of them.
        val box = ResortInfo.presets.first().box
        val part = ResortInfo("osm-part", "Part", BoundingBox(box.minLatitude, box.minLongitude, points.map { it.coordinate.latitude }.average(), box.maxLongitude + 1))
        assertEquals("Madonna di Campiglio", DayPicture.place(imported, listOf(part) + ResortInfo.presets, catalog))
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
    fun everyStyleHasItsTurn() {
        val all = DayPicture.styles(day, map)
        assertEquals(DayPictureStyle.entries, all)
        val seen = looks()
        seen.chunked(all.size).forEach { assertEquals(all.toSet(), it.map { l -> l.style }.toSet()) }
        assertTrue(seen.zipWithNext().none { (a, b) -> a.style == b.style }, "the same style twice in a row")
        // Without the resort's map, or on another one, there's no map to draw.
        val slopeless = DayInsights.of(PistioCore.recordedDay(points), null)
        assertTrue(looks(slopeless, null).none { it.style == DayPictureStyle.MAP || it.style == DayPictureStyle.SIGNS })
    }

    @Test
    fun aTapOnAnotherOneIsAnotherOne() {
        assertEquals(20, looks(count = 20).distinct().size)
    }

    @Test
    fun theSignSaysTheHighestPointAlsoWithoutARunFromIt() {
        // The day ends at the top of the lift that went highest.
        val top = day.lifts.maxBy { day.altitudes[it.endIndex] }
        val d = DayInsights.of(PistioCore.recordedDay(points.filter { it.time <= day.points[top.endIndex].time }), map)
        if (!DayPicture.has(d)) return
        val high = d.lifts.maxOf { d.altitudes[it.endIndex] }.roundToInt()
        for (style in listOf(DayPictureStyle.CARTOON, DayPictureStyle.RELIEF)) {
            val sign = art(d, look = usual.copy(style = style)).texts.first { it.text.endsWith(" m") && it.size == 34.0 }.text.removeSuffix(" m").toInt()
            assertTrue(sign >= high - 2, "$style: $sign, $high")
        }
    }

    @Test
    fun mapDataCarriesItsCredit() {
        for (style in DayPictureStyle.entries) {
            val credited = art(look = usual.copy(style = style)).texts.any { "OpenStreetMap" in it.text }
            assertEquals(style == DayPictureStyle.MAP || style == DayPictureStyle.SIGNS, credited, "$style")
        }
    }

    @Test
    fun numbersAreRealAndTheBestOnesComeUpMoreOften() {
        val seen = looks(count = 400)
        for (l in seen) {
            assertEquals(l.numbers.size, l.numbers.distinct().size, "$l")
            for (n in l.numbers.drop(1)) assertTrue(DayPictureNumbers.value(n, day)!! >= n.least, "$l: $n")
        }
        // The same day for someone who always skis this far, and for someone who never climbed so much before.
        val s = day.stats
        val far = List(5) { s.copy(downhillDistance = s.downhillDistance * 3, verticalDescent = s.verticalDescent / 3) }
        val high = List(5) { s.copy(downhillDistance = s.downhillDistance / 3, verticalDescent = s.verticalDescent * 3) }
        fun huge(others: List<SkiDayStats>) = looks(others = others, count = 400).count { it.numbers.first() == DayNumber.VERTICAL }
        assertTrue(huge(far) > huge(high) * 2, "${huge(far)}, ${huge(high)}")
    }

    @Test
    fun comparisonsAreTrue() {
        val down = day.stats.verticalDescent
        val far = day.stats.downhillDistance
        for (b in DayPictureBrags.all(day)) assertTrue(DayPictureBrags.times(b, day) * b.size <= if (b.down) down else far, "$b")
        assertTrue(looks().all { it.brag != null })
        for (l in looks()) if (l.style == DayPictureStyle.TOWERS) assertEquals(DayBrag.EIFFEL_TOWERS, l.brag)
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

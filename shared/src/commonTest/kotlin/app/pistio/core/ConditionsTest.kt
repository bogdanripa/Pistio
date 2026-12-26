package app.pistio.core

import app.pistio.core.conditions.AreaCircle
import app.pistio.core.conditions.ConditionsCache
import app.pistio.core.conditions.ConditionsQuery
import app.pistio.core.conditions.ConditionsText
import app.pistio.core.conditions.ForecastDay
import app.pistio.core.conditions.LiftEnds
import app.pistio.core.conditions.ReferencePoints
import app.pistio.core.conditions.ReportCount
import app.pistio.core.conditions.ResortConditions
import app.pistio.core.conditions.SkierReports
import app.pistio.core.conditions.Sky
import app.pistio.core.conditions.WeatherNow
import app.pistio.core.conditions.Webcam
import app.pistio.core.i18n.Lang
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConditionsTest {
    private val sinaia = ResortConditions(
        top = WeatherNow(alt = 1980, tempC = -6.2, code = 0, windKmh = 25.0, snowCm = 12.4),
        base = WeatherNow(alt = 1400, tempC = -1.0, code = 45, windKmh = 8.0),
        forecast = listOf(ForecastDay("2026-12-20", 0, -4.0, -9.0, 0.0)),
        reports = SkierReports(3, 1_000.0, listOf(ReportCount("sunny", 2), ReportCount("icy", 1))),
        webcams = (1..4).map { Webcam("$it", "Cam $it", 45.35, 25.5) },
        skiersToday = 23,
    )

    @Test fun theLineUnderTheResortName() {
        assertEquals("\u22126°C at 2,000 m · 12 cm new · 4 cams", ConditionsText.line(sinaia, Lang.EN))
        assertEquals("\u22126°C la 2.000 m · 12 cm noi · 4 webcamuri", ConditionsText.line(sinaia, Lang.RO))
        // Parts without data are left out; nothing at all gives no line.
        assertEquals("3°C at 900 m", ConditionsText.line(ResortConditions(top = WeatherNow(alt = 870, tempC = 2.6, snowCm = 0.4)), Lang.EN))
        assertEquals("1 cam", ConditionsText.line(ResortConditions(webcams = listOf(Webcam("1", "A", 0.0, 0.0))), Lang.EN))
        assertNull(ConditionsText.line(ResortConditions(), Lang.EN))
    }

    @Test fun skyAndDetails() {
        assertEquals(Sky.CLEAR, Sky.of(0)); assertEquals(Sky.FOG, Sky.of(48)); assertEquals(Sky.SNOW, Sky.of(73))
        assertEquals(Sky.SNOW, Sky.of(86)); assertEquals(Sky.RAIN, Sky.of(81)); assertEquals(Sky.STORM, Sky.of(95)); assertNull(Sky.of(null))
        assertEquals("Sunny · wind 25\u00A0km\u2060/\u2060h", ConditionsText.detail(sinaia.top!!, Lang.EN))
        assertEquals("Ceață · vânt 8\u00A0km\u2060/\u2060h", ConditionsText.detail(sinaia.base!!, Lang.RO))
    }

    @Test fun skierReports() {
        val (head, tail) = ConditionsText.reports(sinaia.reports, 1_000.0 + 12 * 60, Lang.EN)!!
        assertEquals("Skiers say: sunny, icy.", head)
        assertEquals("3 reports, last 12 min ago", tail)
        assertEquals("Schiorii zic: soare, gheață.", ConditionsText.reports(sinaia.reports, 1_000.0, Lang.RO)!!.first)
        assertNull(ConditionsText.reports(SkierReports(), 0.0, Lang.EN))
    }

    @Test fun referencePointsAreTheHighestTopAndLowestBottom() {
        val gondola = LiftEnds(Coordinate(45.35, 25.53), 1400.0, Coordinate(45.3586, 25.4885), 1980.0)
        val chair = LiftEnds(Coordinate(45.36, 25.49), 1800.0, Coordinate(45.37, 25.48), 2040.0)
        val unknown = LiftEnds(Coordinate(45.0, 25.0), null, Coordinate(45.1, 25.1), null)
        assertEquals(2040.0, ReferencePoints.top(listOf(gondola, chair, unknown))!!.alt)
        assertEquals(1400.0, ReferencePoints.base(listOf(gondola, chair, unknown))!!.alt)
        assertNull(ReferencePoints.top(listOf(unknown)))
    }

    @Test fun queryAndCache() {
        val area = AreaCircle.of(BoundingBox(45.33, 25.47, 45.38, 25.56))
        assertTrue(area.radiusM in 1_000.0..20_000.0)
        val top = ReferencePoints.top(listOf(LiftEnds(Coordinate(45.35, 25.53), 1400.0, Coordinate(45.3586, 25.4885), 1980.0)))
        val path = ConditionsQuery.path(area, top, null)
        assertTrue(path.startsWith("/api/conditions?lat=45.355&lon=25.515&r="), path)
        assertTrue(path.endsWith("&top=45.3586,25.4885,1980"), path)
        assertTrue(ConditionsCache.isFresh(100.0, 100.0 + 60)); assertFalse(ConditionsCache.isFresh(100.0, 100.0 + 21 * 60)); assertFalse(ConditionsCache.isFresh(null, 0.0))
    }

    @Test fun parsesTheServerAnswer() {
        val json = """{"top":{"alt":1980,"tempC":-6,"code":0,"windKmh":25,"snowCm":12},"base":null,
            "forecast":[{"day":"2026-12-20","code":71,"hiC":-4,"loC":-9,"snowCm":18,"windKmh":30}],
            "reports":{"count":0,"lastAt":null,"kinds":[]},
            "webcams":[{"id":"5","name":"Cota 2000","lat":45.3586,"lon":25.4885,"alt":2000,"pageUrl":"https://www.windfinder.com/webcams/cota_2000","source":"Windfinder"}],
            "skiersToday":0,"somethingNew":1}"""
        val c = Json { ignoreUnknownKeys = true }.decodeFromString(ResortConditions.serializer(), json)
        assertEquals(1980, c.top!!.alt); assertNull(c.base); assertEquals(18.0, c.forecast[0].snowCm); assertEquals("Cota 2000", c.webcams[0].name)
    }

    @Test fun dayNames() {
        assertEquals("Today", ConditionsText.dayName(0, 7, Lang.EN)); assertEquals("Mon", ConditionsText.dayName(1, 1, Lang.EN)); assertEquals("Dum", ConditionsText.dayName(2, 7, Lang.RO))
    }
}

package app.pistio.core

import app.pistio.core.conditions.AreaCounts
import app.pistio.core.conditions.CachedConditions
import app.pistio.core.conditions.ConditionsAsk
import app.pistio.core.conditions.ConditionsWords
import app.pistio.core.conditions.openUrl
import app.pistio.core.conditions.Explore
import app.pistio.core.notify.AlsoSkiing
import app.pistio.core.notify.NotifyType
import app.pistio.core.notify.SnowNotice
import app.pistio.core.i18n.Lang
import app.pistio.core.i18n.Speech
import app.pistio.core.map.MapWay
import app.pistio.core.map.OperatingStatus
import app.pistio.core.map.OsmImporter
import app.pistio.core.map.ResortInfo
import app.pistio.core.map.SkiAreaCatalog
import app.pistio.core.map.WayType
import app.pistio.core.social.FriendsSkiing
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Conditions, Explore, fresh-snow pushes, notification settings and "already skiing" only at my own ski area: on
 * the real Campiglio map (resources/campiglio-osm.json, © OpenStreetMap contributors, ODbL), the real catalog, and
 * a server reply in the exact shape server/conditions.js sends.
 */
class ConditionsAppTest {
    private val en = Speech(Lang.EN, null)
    private val ro = Speech(Lang.RO, null)
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "shared/catalog/skiareas.tsv").isFile }
    private val catalog = SkiAreaCatalog.parse(File(root, "shared/catalog/skiareas.tsv").readText())
    private val campiglio = OsmImporter.build("madonna-di-campiglio", "Campiglio",
        ConditionsAppTest::class.java.getResource("/campiglio-osm.json")!!.readText())

    private val reply = """
        {"top":{"alt":1980,"tempC":-6.2,"code":0,"windKmh":24.8,"snowCm":12.4},"base":{"alt":1400,"tempC":-0.6,"code":45,"windKmh":6,"snowCm":3},
         "forecast":[{"day":"2026-12-20","code":0,"hiC":-4,"loC":-9,"snowCm":0,"windKmh":20},{"day":"2026-12-21","code":3,"hiC":-3,"loC":-8,"snowCm":0},
           {"day":"2026-12-22","code":73,"hiC":-6,"loC":-11,"snowCm":18.2},{"day":"2026-12-23","code":85,"hiC":-8,"loC":-13,"snowCm":7},
           {"day":"2026-12-24","code":1,"hiC":-5,"loC":-12,"snowCm":0},{"day":"2026-12-25","code":0,"hiC":-3,"loC":-10,"snowCm":null},
           {"day":"2026-12-26","code":2,"hiC":-2,"loC":-7,"snowCm":0}],
         "reports":{"count":3,"lastAt":1797765480,"kinds":[{"kind":"sunny","n":2},{"kind":"icy","n":1}]},
         "webcams":[{"id":"1","name":"Cota 2000","lat":45.3493,"lon":25.5133,"alt":1980,"imageUrl":"https://a.example/c.jpg","pageUrl":"https://a.example/c","source":"seed"},
           {"id":"2","name":"Valea Dorului","lat":45.36,"lon":25.51,"pageUrl":"https://a.example/v","source":"user","pending":true},
           {"id":"3","name":"Cota 1400","lat":45.35,"lon":25.53,"imageUrl":"https://a.example/1400.jpg"},
           {"id":"4","name":"Carp","lat":45.35,"lon":25.52,"pageUrl":"https://a.example/carp","extra":"ignored"}],
         "skiersToday":23,"newServerField":true}
    """.trimIndent()

    @Test fun serverReplyReadsAndSaysTheLine() {
        val c = assertNotNull(PistioJson.decodeConditions(reply))
        assertEquals("−6°C at 2,000 m · 12 cm new · 4 cams", ConditionsWords.line(c, en))
        assertEquals("−6°C la 2.000 m · 12 cm noi · 4 webcamuri", ConditionsWords.line(c, ro))
        assertEquals("TOP · 1,980 m", ConditionsWords.topTitle(c.top!!, en))
        assertEquals("Sunny · wind 25\u00A0km\u2060/\u2060h", ConditionsWords.tileDetail(c.top!!, en))
        assertEquals("Fog · wind 6\u00A0km\u2060/\u2060h", ConditionsWords.tileDetail(c.base!!, en))
        assertEquals("−1°", ConditionsWords.temp(c.base!!.tempC))
        assertEquals("Skiers say: sunny, icy.", ConditionsWords.reportsLine(c.reports, 0.0, en))
        assertEquals("3 reports, last 12 min ago", ConditionsWords.reportsDetail(c.reports, 1797765480.0 + 12 * 60, en))
        assertEquals("NEXT 7 DAYS AT 2,000 m", ConditionsWords.forecastTitle(c, 7, en))
        assertEquals(listOf("Today", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"), c.forecast.mapIndexed { i, d -> ConditionsWords.dayLabel(d.day, i, en) })
        assertEquals("18\u00A0cm", ConditionsWords.daySnow(c.forecast[2]))
        assertEquals("–", ConditionsWords.daySnow(c.forecast[5]))
        assertEquals("5\u00A0h", ConditionsWords.daySun(c.forecast[4].copy(sunH = 4.6)))
        assertEquals("5 h of sun", ConditionsWords.daySunSpoken(c.forecast[4].copy(sunH = 4.6), en))
        assertNull(ConditionsWords.daySun(c.forecast[4])); assertNull(ConditionsWords.sunNote(c, en)) // an older server
        assertEquals("Auj.", ConditionsWords.dayLabel("2026-12-20", 0, Speech(Lang.FR, null))) // "Aujourd'hui" is far wider than a day's column
        // "Snow" never stands next to "no snow".
        assertEquals("<1\u00A0cm", ConditionsWords.daySnow(c.forecast[2].copy(snowCm = 0.3)))
        assertEquals("–", ConditionsWords.daySnow(c.forecast[4].copy(snowCm = 0.3)))
        assertEquals("23 Pistio skiers today", ConditionsWords.skiersToday(c.skiersToday, en))
        assertEquals("https://a.example/1400.jpg", c.webcams[2].openUrl)
        // Cached on the phone and read back the same.
        val cached = CachedConditions(c, 1000.0)
        assertEquals(cached, PistioJson.decodeCachedConditions(PistioJson.encodeCachedConditions(cached)))
        assertTrue(cached.isFresh(1000.0 + 600)); assertFalse(cached.isFresh(1000.0 + 1500))
        assertNull(PistioJson.decodeConditions("<html>502</html>"))
    }

    @Test fun quietDayHasAShortLine() {
        val c = PistioJson.decodeConditions("""{"top":{"alt":2440,"tempC":2.4,"code":3,"snowCm":0},"forecast":[],"reports":{"count":0},"webcams":[],"skiersToday":0}""")!!
        assertEquals("2°C at 2,400 m", ConditionsWords.line(c, en))
        assertEquals("No reports from the mountain in the last 3 hours", ConditionsWords.reportsDetail(c.reports, 0.0, en))
        assertNull(ConditionsWords.line(PistioJson.decodeConditions("{}")!!, en))
    }

    /** The line and the forecast say the middle of the skiing; an older server sends none, then the top. */
    @Test fun theMiddleOfTheSkiingLeads() {
        val c = PistioJson.decodeConditions("""{"mid":{"alt":2032,"tempC":-4,"code":0},"top":{"alt":2510,"tempC":-9,"code":71},"forecast":[]}""")!!
        assertEquals("\u22124°C at 2,000 m", ConditionsWords.line(c, en))
        assertEquals("NEXT 7 DAYS AT 2,000 m", ConditionsWords.forecastTitle(c, 7, en))
        assertEquals("TOP · 2,510 m", ConditionsWords.topTitle(c.top!!, en))
        assertEquals("\u22129°C at 2,500 m", ConditionsWords.line(c.copy(mid = null), en))
    }

    /** Campiglio's real map: the top is a high lift station (Grostè, 5 Laghi…), the base a valley one. */
    @Test fun referencePointsFromTheRealMap() {
        val q = ConditionsAsk.of(ResortInfo.presets.first(), campiglio)
        val top = assertNotNull(q.top); val base = assertNotNull(q.base)
        assertTrue(top.alt in 2_000.0..2_700.0, "top ${top.alt}")
        assertTrue(base.alt in 700.0..1_700.0, "base ${base.alt}")
        assertTrue(q.area.radiusM in 1_000.0..20_000.0)
        assertTrue(q.path.matches(Regex("""/api/conditions\?lat=[\d.]+&lon=[\d.]+&r=\d+&top=[\d.]+,[\d.]+,\d+&base=[\d.]+,[\d.]+,\d+&area=[\w-]+""")), q.path)
        val counts = AreaCounts.of(campiglio)
        assertTrue(counts.slopes in 40..200 && counts.lifts in 30..120, counts.toString())
        // No map yet (an area from the catalog): middle and radius only.
        val bare = ConditionsAsk.of(catalog.areas.first { it.name == "Sinaia" })
        assertNull(bare.top); assertTrue(bare.path.startsWith("/api/conditions?lat=45.3") && bare.path.endsWith("&area=ska-249b71bbd0"), bare.path)
    }

    /** Les 3 Vallées said "0 slopes open, 0 lifts running": the map knew a few were closed and nothing about the rest. */
    @Test fun openCountsOnlyWhenEveryStatusIsKnown() {
        fun counts(status: (MapWay) -> OperatingStatus) =
            AreaCounts.of(campiglio.copy(ways = campiglio.ways.mapValues { (_, w) -> w.copy(status = status(w)) }))
        val lift = campiglio.ways.values.first { it.type == WayType.LIFT }.id
        val slope = campiglio.ways.values.first { it.type == WayType.PISTE && it.isNamed }.id

        val plain = counts { OperatingStatus.UNKNOWN }
        assertNull(plain.slopesOpen); assertNull(plain.liftsOpen)
        assertEquals(plain, counts { if (it.id == lift || it.id == slope) OperatingStatus.CLOSED else OperatingStatus.UNKNOWN })
        assertEquals("${plain.slopes} slopes · ${plain.lifts} lifts", plain.label(en))

        // Every lift known, slopes not: only the lifts say how many are running.
        val lifts = counts { if (it.type != WayType.LIFT) OperatingStatus.UNKNOWN else if (it.id == lift) OperatingStatus.CLOSED else OperatingStatus.OPEN }
        assertNull(lifts.slopesOpen); assertEquals(plain.lifts - 1, lifts.liftsOpen)
        // Really all closed (end of season) still says 0.
        val shut = counts { OperatingStatus.CLOSED }
        assertEquals(0, shut.slopesOpen); assertEquals(0, shut.liftsOpen)
    }

    @Test fun freshSnowOnlyWhenNear() {
        val sinaia = mapOf("lat" to "45.355", "lon" to "25.52", "radiusKm" to "250", "cm" to "35")
        val now = 1797765480.0
        fun show(at: Coordinate?, d: Map<String, String> = sinaia + ("kind" to "snow")) = SnowNotice.shouldShow(d, at, now - 3600, now)
        assertTrue(show(Coordinate(44.4268, 26.1025)))      // Bucharest, ~120 km
        assertFalse(show(Coordinate(46.2, 10.83)))           // Campiglio
        assertFalse(show(null))                              // never located: say nothing
        assertFalse(show(Coordinate(44.4, 26.1), mapOf("kind" to "snow", "cm" to "35")))
    }

    @Test fun exploreFromBucharest() {
        val bucharest = Coordinate(44.4268, 26.1025)
        val visited = Explore.visitedCounts(listOf("madonna-di-campiglio", "madonna-di-campiglio", null, "area-4535-2551"))
        val sections = Explore.sections(catalog, bucharest, visited, ResortInfo.presets, "", en)
        assertEquals(listOf("YOUR SKI AREAS", "NEARBY", "POPULAR"), sections.map { it.title })
        val mine = sections[0].rows
        assertEquals("Madonna di Campiglio", mine[0].area.name); assertEquals(2, mine[0].skiedDays)
        assertEquals("Sinaia", mine[1].area.name)   // the day tagged "area near you" there
        assertTrue(mine[1].subtitle(en).startsWith("Romania · "), mine[1].subtitle(en))
        assertTrue(sections[1].rows.all { it.km!! <= 150 })
        assertTrue(sections[2].rows.size >= 8)
        val hits = Explore.sections(catalog, bucharest, emptyMap(), ResortInfo.presets, "brasov", en).single().rows
        assertEquals("Poiana Brașov", hits.first().area.name)
        assertTrue(Explore.sections(catalog, null, emptyMap(), emptyList(), "", en).single().title == "POPULAR")
    }

    /** Bogdan, 2026-12-27: "Poia" found Poiana Brașov twice, the preset (without a country) and the catalog's. */
    @Test fun aSkiAreaIsListedOnce() {
        val bucharest = Coordinate(44.4268, 26.1025)
        // Sinaia as OpenStreetMap has it, saved on the phone when it was opened from the map.
        val sinaia = ResortInfo("osm-sinaia-4536-2551", "Sinaia", catalog.areas.first { it.name == "Sinaia" }.box)
        val known = ResortInfo.presets + sinaia
        fun find(q: String, visited: Map<String, Int> = emptyMap()) = Explore.sections(catalog, bucharest, visited, known, q, en).single().rows

        val poiana = find("Poia", mapOf("poiana-brasov" to 2, "ska-e057dafbfd" to 1)).single { it.area.name == "Poiana Brașov" }
        assertEquals("poiana-brasov", poiana.area.id)
        assertTrue(poiana.subtitle(en).startsWith("Romania · "), poiana.subtitle(en))
        assertEquals(3, poiana.skiedDays) // the days of both entries
        assertEquals("ska-249b71bbd0", find("sinaia").single().area.id)
        // Found by its catalog name too, once.
        for (q in listOf("campiglio", "dolomiti di brenta")) assertEquals(listOf("madonna-di-campiglio"), find(q).map { it.area.id }, q)
        assertEquals("ska-6bce0c5b43", find("pinzolo").first().area.id)
        // Bogdan, 2026-12-27: "Transalpina avem? Și Borșa?"
        for (q in listOf("transalpina", "vidra")) assertEquals(listOf("ska-b4b7ce46a8"), find(q).map { it.area.id }, q)
        assertTrue(find("borsa").any { it.area.id == "ska-9f9b233192" })
        // The catalog's own doubles; two halves of one ski area and two hills of one town stay.
        for (q in listOf("strbske pleso", "martinske hole", "menthieres", "col de porte")) assertEquals(1, find(q).size, q)
        for (q in listOf("Les Rousses", "Geilo")) assertEquals(2, find(q).count { it.area.name == q }, q)

        val sections = Explore.sections(catalog, bucharest, mapOf("poiana-brasov" to 1, "osm-sinaia-4536-2551" to 2), known, "", en)
        assertEquals(listOf("Sinaia", "Poiana Brașov"), sections.first().rows.map { it.area.name })
        val rows = sections.flatMap { it.rows }
        assertEquals(rows.size, rows.distinctBy { it.area.name }.size, rows.map { it.area.name }.toString())
    }

    /** Bogdan, 2026-12-30: "Pls add itter": the village of Itter is in the SkiWelt, whose name says nothing about it. */
    @Test fun aSkiAreaIsFoundByTheVillagesNextToIt() {
        fun find(q: String) = Explore.sections(catalog, Coordinate(47.27, 11.39), emptyMap(), ResortInfo.presets, q, en).single().rows
        for (q in listOf("itter", "Itter ", "ITT")) assertTrue(find(q).any { it.area.id == "ska-37ee9c6ba5" && it.village == "Itter" }, q)
        assertEquals("ska-37ee9c6ba5", find("Itter").first().area.id)
        assertTrue(find("Itter").first().subtitle(en).startsWith("Itter · Austria · "), find("Itter").first().subtitle(en))
        assertEquals("Söll", find("soll").first { it.area.id == "ska-37ee9c6ba5" }.village) // accents don't matter
        // An area whose own name has it stays first, and doesn't say its village too.
        assertEquals("Sölden", find("solden").first().area.name); assertEquals(null, find("solden").first().village)
        assertTrue(find("tter").none { it.village != null }); assertTrue(find("it").none { it.village != null })
        // The presets too, by their own id, and a list without villages is still read.
        assertTrue(find("pinzolo").any { it.area.id == "madonna-di-campiglio" })
        assertEquals("Sinaia", SkiAreaCatalog.parse("h\na\tSinaia\tRO\t45\t25\t45.1\t25.1").areas.single().name)
    }

    @Test fun notificationSettingsReadWithDefaults() {
        val p = PistioJson.decodeNotificationPrefs("""{"requests":true,"friendDays":false,"snow":false,"future":true}""")!!
        assertFalse(p.friendDays); assertFalse(p.snow); assertTrue(p.season); assertTrue(p.arrival)
        assertTrue(p.with(NotifyType.SNOW, true).snow)
        assertEquals(13, NotifyType.entries.size); assertTrue(p.briefing)
        assertTrue(PistioJson.encodeNotificationPrefs(p).contains("\"season\":true"))
        val a = PistioJson.decodeArrival("""{"skiing":[{"id":"u1","name":"Bogdan Ripa","since":1797760000}]}""")
        assertEquals("Bogdan is also skiing here", AlsoSkiing.title(a.map { FriendsSkiing.firstName(it.name) }, Lang.EN))
        assertTrue(PistioJson.decodeArrival("oops").isEmpty())
    }

    @Test fun alreadySkiingOnlyAtMyArea() {
        val now = 1797765480.0
        val sergiu = FriendsSkiing.Seen("s", "Sergiu", true, false, now - 60)
        val where = mapOf("s" to Coordinate(46.23, 10.83))
        val campiglioBox = ResortInfo.presets.first().box
        assertEquals(1, FriendsSkiing.atMyArea(listOf(sergiu), where, campiglioBox).size)
        assertTrue(FriendsSkiing.atMyArea(listOf(sergiu), where, null).isEmpty())                       // I'm at home
        assertTrue(FriendsSkiing.atMyArea(listOf(sergiu), where, ResortInfo.presets[1].box).isEmpty())  // I'm at Poiana
    }
}

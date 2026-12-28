package app.pistio.core

import app.pistio.core.i18n.Speech
import app.pistio.core.map.ResortInfo
import app.pistio.core.map.SkiAreaCatalog
import app.pistio.core.presence.NudgeKind
import app.pistio.core.presence.PresenceMemory
import app.pistio.core.presence.PresencePolicy
import app.pistio.core.presence.PresenceSample
import app.pistio.core.presence.PresenceZone
import app.pistio.core.presence.friendsSkiingNudge
import app.pistio.core.social.LiveSharing
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Arriving at a ski area never opened in Pistio (Sinaia, first time) still says "Welcome to Sinaia". */
class SkiAreaCatalogTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "shared/catalog/skiareas.tsv").isFile }
    private val catalog = SkiAreaCatalog.parse(File(root, "shared/catalog/skiareas.tsv").readText())

    private val bucharest = Coordinate(44.4268, 26.1025)
    private val sinaiaSlope = Coordinate(45.3570, 25.5100)   // Valea Dorului, above the gondola
    private val busteni = Coordinate(45.4115, 25.5375)       // the next town: not a slope

    @Test fun catalogKnowsTheWorldsSkiAreas() {
        assertTrue(catalog.areas.size > 4_000, "${catalog.areas.size} areas")
        for (name in listOf("Sinaia", "Poiana Brașov", "Zermatt", "Whistler Blackcomb", "Niseko United")) {
            assertTrue(catalog.areas.any { it.name.startsWith(name) }, "$name missing")
        }
        // The export calls two neighbours "Buscat"; the old slope is Băișoara.
        assertEquals(listOf(1, 1), listOf("Buscat", "Băișoara").map { n -> catalog.areas.count { it.name == n } })
        val here = catalog.near(sinaiaSlope, 2_000.0)
        assertEquals("Sinaia", here.first().name)
        assertTrue(catalog.near(bucharest, 40_000.0).isEmpty())
    }

    /** Ski amadé and Dolomiti Superski are many ski areas, too big for a map of ours: the one inside them opens. */
    @Test fun theAreaInsideABigOneOpens() {
        fun at(lat: Double, lon: Double) = LiveSharing.areaAt(Coordinate(lat, lon), null, emptyList(), catalog)?.name
        assertEquals("Ski Gastein - Schlossalm/Angertal/Stubnerkogel", at(47.1350, 13.0900))
        assertEquals("Val Gardena", at(46.5800, 11.7300))
    }

    /** Day 1 at 09:30: drove up from Bucharest, the app not opened in months, Sinaia never downloaded. */
    @Test fun firstArrivalAtSinaiaWelcomes() {
        val known = ResortInfo.presets   // Campiglio and Poiana only, as on a phone that never opened Sinaia
        assertNull(PresencePolicy(known).zoneOf(sinaiaSlope).second?.takeIf { it.name == "Sinaia" })

        val t = 1_797_760_000.0
        val home = PresenceSample(t - 2 * 3600, bucharest)
        val arrived = PresenceSample(t, sinaiaSlope, altitude = 1_400.0)
        val policy = PresencePolicy(catalog.around(arrived.coordinate, known, 60_000.0))
        val first = policy.decide(home, PresenceMemory(), false, 7, "2026-12-16")
        assertEquals(PresenceZone.FAR, first.zone)
        val d = policy.decide(arrived, first.memory, false, 9, "2026-12-16")
        assertEquals(PresenceZone.AT_RESORT, d.zone)
        val n = assertNotNull(d.nudge)
        assertEquals(NudgeKind.START, n.kind)
        assertEquals("Welcome to Sinaia", n.title)

        // Day 2: Anca arrives while Bogdan is on the slopes: a second notification names him.
        val sinaia = d.resort
        val also = assertNotNull(friendsSkiingNudge(listOf("Bogdan"), sinaia, Speech.EN))
        assertEquals(NudgeKind.FRIENDS, also.kind)
        assertEquals("Bogdan is also skiing here", also.title)
        assertEquals("Tap to see where on the map.", also.text)
        assertEquals("Bogdan and Maria are also skiing here", friendsSkiingNudge(listOf("Bogdan", "Maria"), sinaia, Speech.EN)!!.title)
        assertEquals("Bogdan, Ana and 1 more are also skiing here", friendsSkiingNudge(listOf("Bogdan", "Ana", "Mihai"), sinaia, Speech.EN)!!.title)
        assertEquals("Bogdan schiază în apropiere", friendsSkiingNudge(listOf("Bogdan"), sinaia, Speech.RO)!!.title)
        assertNull(friendsSkiingNudge(emptyList(), sinaia, Speech.EN))

        // Once a trip: no second welcome later that day.
        assertNull(policy.decide(arrived.copy(time = t + 600), d.memory, false, 10, "2026-12-16").nudge)
    }

    @Test fun townBelowTheSlopesIsNotTheSkiArea() {
        val policy = PresencePolicy(catalog.around(busteni, ResortInfo.presets, 60_000.0))
        assertTrue(policy.zoneOf(busteni).first != PresenceZone.AT_RESORT || policy.zoneOf(busteni).second?.name != "Sinaia")
    }

    @Test fun nearestTwentyRegionsAroundHome() {
        val regions = PresencePolicy(catalog.nearest(bucharest, 10)).regions()
        assertEquals(20, regions.size)
        assertTrue(regions.any { it.id.contains(catalog.near(sinaiaSlope, 2_000.0).first().id) })
    }
}

class SkiStartDetectorTest {
    private fun track(vararg pts: Triple<Double, Double, Double>, start: Double = 1_797_760_000.0, step: Double = 30.0) =
        pts.mapIndexed { i, (lat, lon, alt) -> app.pistio.core.presence.PresenceSample(start + i * step, Coordinate(lat, lon), alt) }

    @Test fun gondolaRideStartsTheDay() {
        val d = app.pistio.core.presence.SkiStartDetector()
        // Sinaia gondola, 1,040 m to 1,400 m in about 6 minutes, on a straight line up the slope.
        val ride = (0..12).map { i -> Triple(45.3490 + i * 0.0006, 25.5200 + i * 0.0003, 1_040.0 + i * 30.0) }
        val signs = track(*ride.toTypedArray()).map { d.add(it) }
        assertEquals(app.pistio.core.presence.SkiStartDetector.Sign.LIFT, signs.last())
        assertEquals(app.pistio.core.presence.SkiStartDetector.Sign.NONE, signs.first())
    }

    @Test fun drivingUpTheRoadDoesNot() {
        val d = app.pistio.core.presence.SkiStartDetector()
        // A road: 300 m up over 4 km (7.5 %), at 40 km/h.
        val road = (0..12).map { i -> Triple(45.3400 + i * 0.0030, 25.5000, 900.0 + i * 25.0) }
        assertTrue(track(*road.toTypedArray()).none { d.add(it) != app.pistio.core.presence.SkiStartDetector.Sign.NONE })
    }

    @Test fun walkingAroundTheBaseDoesNot() {
        val d = app.pistio.core.presence.SkiStartDetector()
        val walk = (0..30).map { i -> Triple(45.3570 + (i % 3) * 0.0002, 25.5100, 1_400.0 + (i % 4) * 8.0) }
        assertTrue(track(*walk.toTypedArray()).none { d.add(it) != app.pistio.core.presence.SkiStartDetector.Sign.NONE })
    }

    @Test fun firstRunStartsTheDay() {
        val d = app.pistio.core.presence.SkiStartDetector()
        // Down a red piste: 200 m down over 800 m in 2 minutes.
        val run = (0..4).map { i -> Triple(45.3600 - i * 0.0018, 25.5100, 1_800.0 - i * 50.0) }
        assertEquals(app.pistio.core.presence.SkiStartDetector.Sign.RUN, track(*run.toTypedArray()).map { d.add(it) }.last { it != app.pistio.core.presence.SkiStartDetector.Sign.NONE })
    }
}

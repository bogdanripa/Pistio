package app.pistio.core

import app.pistio.core.activity.ActivityKind
import app.pistio.core.group.FriendFix
import app.pistio.core.guidance.Navigation
import app.pistio.core.guidance.NavigationPhone
import app.pistio.core.i18n.Speech
import app.pistio.core.map.PisteDifficulty
import app.pistio.core.routing.Need
import app.pistio.core.routing.RouteProgress
import app.pistio.core.routing.Router
import app.pistio.core.routing.RoutingConditions
import app.pistio.core.routing.SkierProfile
import app.pistio.core.routing.SlopeChoice
import app.pistio.core.routing.WayEnd
import app.pistio.core.voice.VoiceCommand
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Being guided, on the tiny resort of [SampleResort], with a phone that only writes down what it's asked. */
class NavigationTest {
    private class Phone : NavigationPhone {
        override var now = 1_700_000_000.0
        override var openRouter: Router? = Router(SampleResort.map())
        override var openAreaName: String? = "Sample Valley"
        override var lastPosition: Coordinate? = SampleResort.top
        override val doing = ActivityKind.SKIING
        override val sayingIn = Speech.EN
        override var skier = SkierProfile.INTERMEDIATE
        override val skierLevel = "intermediate"
        override val routingNow get() = RoutingConditions(now)
        override val friendFixes = emptyList<FriendFix>()
        override var recordingDay = false
        var aloud = true
        val said = mutableListOf<String>()
        val events = mutableListOf<String>()
        val timers = mutableListOf<Pair<Double, () -> Unit>>()
        val colours = mutableMapOf<String, SlopeChoice>()
        var listening = 0
        var guiding = false
        var avoided: String? = null
        override fun guidanceOn() = aloud
        override fun setGuidance(on: Boolean) { aloud = on }
        override fun setColours(changes: Map<String, SlopeChoice>) {
            colours += changes
            if (changes["red"] == SlopeChoice.AVOID) skier = skier.copy(avoid = skier.avoid + PisteDifficulty.INTERMEDIATE)
        }
        override fun setRecording(on: Boolean) { recordingDay = on }
        override fun groupStatus() = "nobody"
        override fun teach(command: VoiceCommand) = "taught ${command.aliasPhrase}"
        override fun keepAvoided(text: String) { avoided = text }
        override fun say(text: String, then: (() -> Unit)?) { said += text; then?.invoke() }
        override fun hush() {}
        override fun listenNow() { listening++ }
        override fun guiding(on: Boolean) { guiding = on }
        override fun later(seconds: Double, action: () -> Unit) { timers += now + seconds to action }
        override fun log(category: String, event: String, data: Map<String, Any?>, level: String) { events += event }
        override fun changed() {}

        fun wait(seconds: Double) {
            now += seconds
            val due = timers.filter { it.first <= now }
            timers -= due.toSet()
            due.forEach { it.second() }
        }
    }

    private val phone = Phone()
    private val nav = Navigation(phone, null)
    private val home = Coordinate(46.0, 26.0)
    private fun go(overview: Boolean = false, to: Coordinate = SampleResort.bottom) = nav.navigateTo(to, "the bottom", true, overview, false, {})
    private fun half(line: List<Coordinate>) = Geo.along(line, line[0].distanceTo(line[1]) / 2)
    private fun fix(c: Coordinate, after: Double = 5.0) {
        phone.wait(after)
        phone.lastPosition = c
        nav.onFix(TrackPoint(phone.now, c, null, 8.0, 5.0))
    }

    @Test
    fun picksShowTheItineraryAndGoStartsIt() {
        assertTrue(go(overview = true))
        assertTrue(assertNotNull(nav.active).awaitingStart)
        assertFalse(phone.guiding)
        nav.begin()
        assertFalse(assertNotNull(nav.active).awaitingStart)
        assertTrue(phone.guiding)
        assertTrue(phone.said.last().contains("the bottom"))
    }

    @Test
    fun skiingDownDropsWhatsPassedAndArrives() {
        go()
        val whole = assertNotNull(nav.active).route
        val line = whole.geometry
        fix(line.first())
        fix(half(line))
        val a = assertNotNull(nav.active)
        assertTrue(a.remainingSeconds < whole.duration)
        assertTrue(a.shown.distance < whole.distance)
        line.drop(1).forEach { fix(it, 40.0) }
        assertEquals(RouteProgress.State.ARRIVED, nav.active?.state)
        assertFalse(phone.guiding)
        assertTrue("arrived" in phone.events)
        assertTrue(nav.upcoming(4).isEmpty())
    }

    @Test
    fun mutedGuidanceIsShownNotSaidButAnswersAre() {
        phone.aloud = false
        go()
        assertTrue(phone.said.isEmpty())
        assertNotNull(nav.spoken)
        nav.announce("Ana is here", important = true)
        nav.reply("Toilets: 3 min")
        assertEquals(listOf("Ana is here", "Toilets: 3 min"), phone.said)
        assertEquals("Toilets: 3 min", nav.tapReply)
        phone.wait(10.0)
        assertNull(nav.tapReply)
        assertNull(nav.lastReply)
    }

    @Test
    fun awayShowsAPreviewAndGuidanceStartsOnArrival() {
        phone.lastPosition = home
        assertTrue(go())
        assertEquals("Sample Valley", nav.active?.previewArea)
        fix(Coordinate(46.001, 26.0))
        assertNotNull(nav.active?.previewArea)
        fix(SampleResort.top)
        assertNull(assertNotNull(nav.active).previewArea)
        assertTrue(phone.guiding)
    }

    @Test
    fun coloursSaidNoToAreAskedAboutFirst() {
        phone.skier = SkierProfile.INTERMEDIATE.copy(avoid = PisteDifficulty.entries.toSet())
        var followed = 0
        assertFalse(nav.navigateTo(SampleResort.bottom, "the bottom", true, false, false) { followed++ })
        assertNotNull(nav.anyway)
        assertNull(nav.active)
        assertEquals("OK.", nav.handleVoice("no", true))
        assertNull(nav.anyway)
        nav.navigateTo(SampleResort.bottom, "the bottom", true, false, false) { followed++ }
        nav.answerAnyway(true, announce = true)
        assertNotNull(nav.active)
        assertEquals(1, followed)
    }

    @Test
    fun askedByVoiceTheQuestionListensForTheAnswer() {
        phone.skier = SkierProfile.INTERMEDIATE.copy(avoid = PisteDifficulty.entries.toSet())
        val question = nav.handleVoice("where is the nearest restaurant", true)
        if (nav.anyway == null) nav.navigateTo(SampleResort.bottom, "the bottom", true, false, false) {}
        else { assertEquals(nav.anyway?.question, question); assertEquals(1, phone.listening) }
        assertNotNull(nav.anyway)
    }

    @Test
    fun offTheRouteLongEnoughPlansAnotherWay() {
        go()
        assertEquals("Red 53 Lupului", nav.active?.route?.summary)
        fix(SampleResort.top)
        // Down blue 12 instead.
        val blue = assertNotNull(phone.openRouter).map.search("12").first().geometry
        fix(half(blue))
        repeat(12) { fix(blue[1]) }
        val a = assertNotNull(nav.active)
        assertTrue("off_route" in phone.events)
        assertTrue(a.route.summary != "Red 53 Lupului", a.route.summary)
        phone.wait(5.0)
        assertFalse(assertNotNull(nav.active).rerouting)
    }

    @Test
    fun avoidingALiftByVoiceIsKeptForToday() {
        phone.lastPosition = SampleResort.ursulBottom
        val said = nav.handleVoice("avoid the Ursul lift", true)
        assertTrue(said.contains("Ursul"), said)
        val kept = assertNotNull(phone.avoided)
        val ursul = assertNotNull(phone.openRouter).map.search("ursul").first().id
        assertTrue(ursul in Navigation(phone, kept).conditions().closedWays || kept.contains(ursul))
    }

    @Test
    fun newColoursReplanTheWayAndLeaveAnUnstartedItineraryUnstarted() {
        go(overview = true)
        val said = nav.handleVoice("avoid red slopes", true)
        assertEquals(SlopeChoice.AVOID, phone.colours["red"])
        assertTrue(said.endsWith(Speech.EN.texts.routeUpdated), said)
        val a = assertNotNull(nav.active)
        assertTrue(a.awaitingStart)
        assertEquals("Blue 12 → Drag lift Ursul → Blue 14", a.route.summary)
    }

    @Test
    fun aMapWithoutTheWayPlansAnother() {
        go()
        val map = assertNotNull(phone.openRouter).map
        val red = map.search("53").first()
        nav.mapChanged()
        assertEquals("Red 53 Lupului", nav.active?.route?.summary)
        phone.openRouter = Router(map.copy(ways = map.ways + (red.id to red.copy(closedForGood = true)), edges = map.edges.filter { it.wayId != red.id }))
        nav.mapChanged()
        assertTrue("map_changed" in phone.events)
        assertTrue(nav.active?.route?.summary != "Red 53 Lupului")
    }

    @Test
    fun theFoodListOpensAndTakesYouThere() {
        val said = nav.findNearby(Need.FOOD, stepFree = false, list = true)
        val list = assertNotNull(nav.nearbyList)
        assertEquals(said, list.summary)
        assertFalse(list.away)
        nav.goToNearby(list.options.first())
        assertNull(nav.nearbyList)
        assertTrue(assertNotNull(nav.active).awaitingStart)
    }

    @Test
    fun withoutAMapOrAWayItSaysWhy() {
        assertTrue(nav.endOptions(assertNotNull(phone.openRouter).map.search("53").first()).isNotEmpty())
        assertTrue(nav.navigateToEnd(assertNotNull(phone.openRouter).map.search("53").first(), WayEnd.BOTTOM, overview = true))
        nav.stop()
        assertNull(nav.active)
        phone.openRouter = null
        assertFalse(go())
        assertEquals(Speech.EN.texts.thatWorksOnceYoureAt, nav.tapReply)
        assertEquals(Speech.EN.texts.youreNotFollowingARoute, nav.handleVoice("repeat", false))
        assertEquals(1, phone.said.size) // Siri reads its answer out itself
    }
}

package app.pistio.core

import app.pistio.core.i18n.Speech
import app.pistio.core.live.LiveBoard
import app.pistio.core.map.MapWay
import app.pistio.core.map.OperatingStatus
import app.pistio.core.map.OsmImporter
import app.pistio.core.map.PisteDifficulty
import app.pistio.core.map.ResortMap
import app.pistio.core.routing.*
import app.pistio.core.telemetry.Telemetry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Issue 227: from home, a route from a start picked on the map. */
class RoutePreviewTest {
    private val sample = SampleResort.map()
    private val sp = Speech.EN
    private val cabana = Coordinate(45.0101, 25.0001)

    private inner class Phone(map: ResortMap? = sample) : RoutePreviewPhone {
        override var now = 1_700_000_000.0
        override var map: ResortMap? = map
        override var router: Router? = map?.let { Router(it) }
        override var profile = SkierProfile.ADVANCED
        override var conditions = RoutingConditions(now)
        override var online = true
        override val speech = Speech.EN
        /** Set: answers wait until [answerAll]. */
        var slow = false
        val waiting = mutableListOf<() -> Unit>()
        val logs = mutableListOf<Pair<String, Map<String, Any?>>>()
        override fun work(job: () -> Any?, answer: (Any?) -> Unit) { val r = job(); if (slow) waiting += { answer(r) } else answer(r) }
        override fun log(event: String, data: Map<String, Any?>, level: String) { logs += event to data }
        override fun changed() {}
        fun answerAll() { val w = waiting.toList(); waiting.clear(); w.forEach { it() } }
        fun last(event: String) = logs.last { it.first == event }.second
    }

    private val phone = Phone()
    private val preview = RoutePreview(phone)
    private val state get() = assertNotNull(preview.state)
    private fun id(name: String, m: ResortMap = sample) = m.search(name).first().id

    private fun open(to: Coordinate = cabana, name: String = "Cabana", p: RoutePreview = preview) = p.open(to, name, null, "node/11", true)
    private fun startAt(c: Coordinate, p: RoutePreview = preview) { p.moving(); p.settled(c); p.confirm() }
    /** From the bottom of the Fortini chair up to the restaurant at its top. */
    private fun shown(from: Coordinate = SampleResort.bottom, to: Coordinate = cabana) { open(to); preview.choose(); startAt(from) }

    @Test fun theQuestionNamesTheDestinationAndIgnoresClosuresByDefault() {
        open()
        assertEquals(PreviewStep.ASK, state.step)
        assertEquals("Preview route to Cabana?", state.title(sp))
        assertTrue(state.intro(sp).startsWith("You're not at this resort, but you can still preview the route."))
        assertTrue(state.ignoreClosed)
        preview.ignoreClosed(false)
        assertFalse(state.ignoreClosed)
        preview.cancel()
        assertNull(preview.state)
        preview.open(cabana, "Cabana", null, "node/11", false)
        assertTrue(state.ignoreClosed, "every new preview starts with it on")
        assertFalse(state.intro(sp).contains("not at this resort"), "nobody knows where they are")
    }

    @Test fun twoStartsForOneDestinationEachBeginWhereItWasPicked() {
        shown()
        val first = assertNotNull(state.route)
        assertEquals("Chairlift Fortini", first.summary)
        assertTrue(first.geometry.first().distanceTo(SampleResort.bottom) < 20)
        preview.changeStart()
        assertEquals(SampleResort.bottom.latitude, state.pickAt.latitude, 1e-3)
        assertEquals(PreviewSpot.READY, state.spot, "the last choice is still good")
        startAt(SampleResort.ursulBottom)
        val second = assertNotNull(state.route)
        assertTrue(second.geometry.first().distanceTo(SampleResort.ursulBottom) < 20)
        assertEquals("Drag lift Ursul → Blue 14 → Chairlift Fortini", second.summary)
        assertEquals(cabana, state.destination)
    }

    @Test fun thePinMovesOntoTheSlopeAndSaysWhereThatIs() {
        open(SampleResort.bottom, "Fortini"); preview.choose()
        assertEquals("Move the map to choose your starting point.", state.hint(sp))
        assertEquals(PreviewSpot.NONE, state.spot)
        preview.confirm()
        assertEquals(PreviewStep.PICK, state.step, "nothing chosen yet")
        preview.moving()
        assertEquals(PreviewSpot.MOVING, state.spot)
        preview.settled(Coordinate(45.0065, 25.0095))
        val p = assertNotNull(state.proposal)
        assertEquals(0.0, p.walk)
        assertTrue(p.at.distanceTo(Coordinate(45.0065, 25.0095)) in 1.0..150.0)
        assertEquals("Near the top of Drag lift Ursul", state.startLine(sp))
    }

    @Test fun offTheSlopesItWalksFromThePinAndTooFarSaysSo() {
        open(); preview.choose()
        val hotel = Coordinate(44.992, 25.000) // 890 m below the lift
        preview.settled(hotel)
        assertEquals(hotel, state.proposal!!.at)
        assertEquals("Near Chairlift Fortini · 890 m on foot", state.startLine(sp))
        preview.settled(Coordinate(44.90, 25.000))
        assertEquals(PreviewSpot.TOO_FAR, state.spot)
        assertTrue(state.hint(sp).startsWith("Too far"))
        preview.confirm()
        assertEquals(PreviewStep.PICK, state.step)
        preview.settled(hotel); preview.confirm()
        assertEquals(RouteStep.TO_START, state.route!!.steps.first().wayId)
        assertEquals(hotel, state.route!!.geometry.first())
        assertEquals("walk", phone.last("pick")["snap"]); assertEquals(1, phone.last("pick")["too_far"])
    }

    /** A long lift over a forest: the spot under its cable isn't in a cabin. */
    @Test fun underTheCableIsNotOnTheLift() {
        val m = OsmImporter.build("cable", "Cable", """{"elements":[
          {"type":"node","id":1,"lat":45.000,"lon":25.000},{"type":"node","id":2,"lat":45.010,"lon":25.000},{"type":"node","id":3,"lat":45.020,"lon":25.000},
          {"type":"node","id":4,"lat":45.020,"lon":25.010},{"type":"node","id":5,"lat":45.000,"lon":25.010},
          {"type":"way","id":100,"nodes":[1,2,3],"tags":{"aerialway":"gondola","name":"Big"}},
          {"type":"way","id":101,"nodes":[3,4,5,1],"tags":{"piste:type":"downhill","piste:difficulty":"easy","ref":"1"}}]}""")
        val under = Coordinate(45.010, 25.0001)
        val r = Router(m)
        val start = assertNotNull(r.pickedStart(under))
        assertTrue(start.walk > 150); assertEquals(under, start.at)
        val top = m.nearestNode(Coordinate(45.020, 25.0))!!
        assertEquals("Gondola Big", r.directions(under, top, SkierProfile.ADVANCED, RoutingConditions(0.0))!!.steps.first().title, "live: riding it")
        val steps = r.directions(under, top, SkierProfile.ADVANCED, RoutingConditions(0.0, onFoot = true))!!.steps
        assertEquals(RouteStep.TO_START, steps.first().wayId)
    }

    @Test fun closedForNowIsUsedAndSaidUntilTheSwitchIsOff() {
        phone.conditions = RoutingConditions(phone.now, closedWays = setOf(id("fortini")))
        shown()
        val r = assertNotNull(state.route)
        assertEquals(1, state.usedClosed)
        assertEquals("This preview uses 1 temporarily closed lift or slope.", state.closedWarning(sp))
        assertTrue(state.isClosed(Itinerary.legs(r, sample.ways, sp).first { it.kind == LegKind.RIDE }))
        val from = state.start
        preview.ignoreClosed(false)
        assertNull(state.route)
        assertEquals(PreviewProblem.CLOSED_NOW, state.problem)
        assertEquals(from, state.start); assertEquals(cabana, state.destination)
        assertFalse(state.ignoreClosed, "never turned back by itself")
        preview.useClosed()
        assertNotNull(state.route); assertTrue(state.ignoreClosed)
        assertEquals(setOf(id("fortini")), phone.conditions.closedForNow, "nothing changed outside the preview")
    }

    @Test fun aSlopeInPiecesCountsOnce() {
        val m = OsmImporter.build("pieces", "Pieces", """{"elements":[
          {"type":"node","id":1,"lat":45.020,"lon":25.000},{"type":"node","id":2,"lat":45.010,"lon":25.000},{"type":"node","id":3,"lat":45.000,"lon":25.000},
          {"type":"node","id":4,"lat":44.990,"lon":25.000},
          {"type":"way","id":1,"nodes":[1,2],"tags":{"piste:type":"downhill","piste:difficulty":"easy","ref":"5"}},
          {"type":"way","id":2,"nodes":[2,3],"tags":{"piste:type":"downhill","piste:difficulty":"intermediate","ref":"5"}},
          {"type":"way","id":3,"nodes":[3,4],"tags":{"piste:type":"downhill","piste:difficulty":"easy","ref":"6"}}]}""")
        val ph = Phone(m); val p = RoutePreview(ph)
        ph.conditions = RoutingConditions(ph.now, closedWays = m.ways.keys.toSet())
        open(Coordinate(44.990, 25.0), "Hut", p); p.choose(); startAt(Coordinate(45.020, 25.0), p)
        assertEquals(2, p.state!!.usedClosed)
        assertEquals("This preview uses 2 temporarily closed lifts or slopes.", p.state!!.closedWarning(sp))
    }

    @Test fun closedForGoodStaysClosedWhateverTheSwitchSays() {
        val chair = id("fortini")
        val m = sample.copy(ways = sample.ways.mapValues { (k, w) -> if (k == chair) w.copy(status = OperatingStatus.CLOSED, closedForGood = true) else w })
        phone.map = m; phone.router = Router(m)
        phone.conditions = RoutingConditions(phone.now, closedWays = setOf(chair)) // closed for now as well
        shown()
        assertNull(state.route)
        assertEquals(PreviewProblem.NO_WAY, state.problem)
        preview.ignoreClosed(false)
        assertEquals(PreviewProblem.NO_WAY, state.problem, "the switch isn't the answer")
    }

    @Test fun theLiftsHoursCountInBothModes() {
        val hours = LiftHours.today(sample, phone.now, null)
        // 3 in the morning there or not, the same for both: what matters is that the switch doesn't touch it.
        phone.conditions = RoutingConditions(phone.now, departAt = phone.now, liftHours = hours, closedWays = setOf(id("ursul")))
        val open = phone.conditions.ignoringClosedForNow()
        assertEquals(hours, open.liftHours)
        assertTrue(open.closedForNow.isEmpty())
        val night = 1_700_010_000.0 + 12 * 3600 // well after closing in every zone of the sample? checked below
        val r = Router(sample).let { r -> (0..23).map { h -> r.directions(SampleResort.bottom, sample.nearestNode(cabana)!!, SkierProfile.ADVANCED,
            phone.conditions.copy(departAt = night + h * 3600.0).ignoringClosedForNow()) } }
        assertTrue(r.any { it!!.liftsClosed } && r.all { it != null })
    }

    @Test fun abilityStillCounts() {
        phone.profile = SkierProfile.ADVANCED.copy(avoid = setOf(PisteDifficulty.INTERMEDIATE, PisteDifficulty.ADVANCED))
        shown(SampleResort.top, SampleResort.bottom)
        assertEquals("Blue 12 → Drag lift Ursul → Blue 14", state.route!!.summary)
        assertEquals(0, state.usedClosed); assertNull(state.closedWarning(sp))
        phone.profile = SkierProfile.INTERMEDIATE
        preview.refresh()
        assertEquals("Red 53 Lupului", state.route!!.summary)
        assertTrue(state.route!!.geometry.first().distanceTo(SampleResort.top) < 20, "the same start")
    }

    @Test fun theStartCantBeTheDestination() {
        open(SampleResort.bottom, "Fortini"); preview.choose()
        preview.settled(Coordinate(45.00005, 25.00005))
        assertEquals(PreviewSpot.NONE, state.spot)
        preview.confirm()
        assertEquals(PreviewStep.PICK, state.step)
    }

    @Test fun lateAnswersAreDropped() {
        phone.slow = true
        phone.conditions = RoutingConditions(phone.now, closedWays = setOf(id("fortini")))
        open(); preview.choose()
        preview.settled(SampleResort.ursulBottom)
        preview.moving(); preview.settled(SampleResort.bottom)
        phone.answerAll()
        assertTrue(state.proposal!!.at.distanceTo(SampleResort.bottom) < 20)
        preview.confirm()
        assertTrue(state.working)
        preview.ignoreClosed(false); preview.ignoreClosed(true); preview.ignoreClosed(false)
        phone.answerAll()
        assertEquals(PreviewProblem.CLOSED_NOW, state.problem, "the last word")
        assertFalse(state.working)
        assertEquals(3, phone.logs.count { it.first == "skipped" })
        preview.useClosed(); preview.done(); phone.answerAll()
        assertNull(preview.state)
    }

    @Test fun backGoesOneStepAtATime() {
        open(); preview.choose(); preview.back()
        assertEquals(PreviewStep.ASK, state.step)
        preview.choose(); startAt(SampleResort.bottom)
        val r = state.route
        preview.changeStart(); preview.settled(SampleResort.ursulBottom); preview.back()
        assertEquals(PreviewStep.SHOW, state.step)
        assertEquals(r!!.summary, state.route!!.summary)
        preview.back()
        assertNull(preview.state)
        assertEquals("done", phone.last("exit")["reason"])
    }

    @Test fun anotherResortEndsIt() {
        shown()
        phone.map = SampleResort.map().copy(id = "other")
        preview.refresh()
        assertNull(preview.state)
        assertEquals("resort_changed", phone.last("exit")["reason"])
    }

    @Test fun arrivingOnlyOffersTheRealWay() {
        shown()
        assertNull(preview.navigate())
        preview.atResort(true)
        assertTrue(state.arrived); assertNotNull(state.route)
        assertEquals(cabana, preview.navigate()!!.destination)
        assertNull(preview.state)
    }

    @Test fun withoutAMapTheSelectionStays() {
        phone.router = null
        open(); preview.choose()
        phone.router = Router(sample)
        preview.settled(SampleResort.bottom)
        phone.router = null
        preview.confirm()
        assertEquals(PreviewProblem.NO_MAP, state.problem)
        phone.router = Router(sample)
        preview.retry()
        assertNotNull(state.route)
        assertTrue(phone.logs.any { it.first == "recovered" })
    }

    @Test fun offlineAndUnknownAreSaid() {
        phone.online = false
        shown()
        assertNotNull(state.route)
        assertTrue(state.liveNote(sp)!!.startsWith("You're offline"))
        phone.online = true; preview.refresh()
        assertEquals("We don't know what's open there right now.", state.liveNote(sp))
    }

    @Test fun theLogSaysNothingAboutWhere() {
        phone.conditions = RoutingConditions(phone.now, closedWays = setOf(id("fortini")))
        open(cabana, "Cabana"); preview.choose()
        preview.settled(Coordinate(44.90, 25.0)); startAt(SampleResort.bottom)
        preview.ignoreClosed(false); preview.useClosed(); preview.changeStart(); preview.back(); preview.atResort(true); preview.navigate()
        val said = phone.logs.joinToString("\n") { (e, d) -> "$e $d" }
        for (secret in listOf("Cabana", "Fortini", "sample", "node/", "way/", "osm", "25.0", "45.0", "44.9")) assertFalse(said.contains(secret, ignoreCase = true), "$secret in\n$said")
        assertTrue(phone.logs.all { (_, d) -> d.values.all { it == null || it is String || it is Boolean || it is Int } })
        assertNull(Telemetry.event(0.0, "info", RoutePreview.LOG, "open", "sample", emptyMap()).area)
        assertEquals("sample", Telemetry.event(0.0, "info", "ski", "x", "sample", emptyMap()).area)
    }
}

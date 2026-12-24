package app.pistio.core

import app.pistio.core.group.FriendFix
import app.pistio.core.i18n.Speech
import app.pistio.core.map.OsmImporter
import app.pistio.core.map.PisteDifficulty
import app.pistio.core.map.WayType
import app.pistio.core.routing.LiftHours
import app.pistio.core.routing.Router
import app.pistio.core.routing.RoutingConditions
import app.pistio.core.routing.SkierProfile
import app.pistio.core.routing.SlopeChoice
import app.pistio.core.voice.VoiceAnswers
import app.pistio.core.voice.VoiceCommands
import app.pistio.core.voice.VoiceIntent
import app.pistio.core.voice.VoiceIntent.*
import app.pistio.core.voice.VoiceWishes
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What skiers say in their own words, and what Pistio answers. */
class VoiceQuestionsTest {
    private val map = SampleResort.map()
    private val router = Router(map)
    private val now = 1_800_000_000.0
    private val open = RoutingConditions(now)
    private val skier = SkierProfile.ADVANCED
    private val fortini = map.ways.values.first { it.name == "Fortini" }
    private val ursul = map.ways.values.first { it.name == "Ursul" }

    private fun ask(text: String, s: Speech = Speech.EN) = VoiceCommands.parse(text, map, s, listOf("Ana Popescu", "Ursula"))
    private fun check(s: Speech, vararg said: Pair<String, VoiceIntent>) {
        val wrong = said.mapNotNull { (t, want) -> ask(t, s).let { c -> if (c.intent == want) null else "$t: ${c.intent}, not $want" } }
        assertEquals(emptyList(), wrong)
    }

    @Test
    fun english() = check(Speech.EN,
        "which lift has the shortest queue" to SHORTEST_QUEUE, "where's a lift with no queue" to SHORTEST_QUEUE,
        "how busy is the Fortini chair" to LIFT_QUEUE, "how long is the queue at Fortini" to LIFT_QUEUE, "how long is the queue" to LIFT_QUEUE,
        "is the Fortini chair open" to IS_OPEN, "is slope 12 closed" to IS_OPEN, "what time does the last lift close" to IS_OPEN, "when do the lifts open" to IS_OPEN,
        "is there an easier way down" to EASY_WAY_DOWN, "my knee hurts, what's the gentlest way to the village" to EASY_WAY_DOWN, "take me down" to EASY_WAY_DOWN,
        "where's Ana" to FIND_FRIEND, "where is Ana now" to FIND_FRIEND, "where's Mihai" to FIND_FRIEND, "where's Ursula" to FIND_FRIEND,
        "avoid the Fortini chair" to AVOID_WAY, "avoid this lift" to AVOID_WAY, "stop avoiding the Fortini chair" to USE_WAY,
        "don't take me to any blacks today" to SET_ROUTE_PREFS,
        // As before.
        "how long" to ETA, "how far is it" to ETA, "avoid black slopes" to SET_ROUTE_PREFS, "take me to slope 12" to NAVIGATE, "where's the Fortini chair" to NAVIGATE,
        "where can we eat" to FIND_FOOD, "where's the toilet" to FIND_TOILETS, "where are the others" to GROUP_STATUS, "where am I" to WHERE_AM_I,
        "take me to a restaurant" to FIND_FOOD, "Fortini chair" to NAVIGATE, "slope 99" to NAVIGATE, "take me down to the Fortini chair" to NAVIGATE,
        "I want a long easy run" to UNKNOWN, "I'm not hungry" to UNKNOWN, "can Ana get to the same hut as me" to UNKNOWN,
    )

    @Test
    fun romanian() = check(Speech.RO,
        "unde e coada mai mică" to SHORTEST_QUEUE, "unde nu e coadă" to SHORTEST_QUEUE, "cea mai mică coadă" to SHORTEST_QUEUE,
        "cât e coada la Fortini" to LIFT_QUEUE, "e coadă la telescaunul Fortini" to LIFT_QUEUE,
        "e deschis Fortini" to IS_OPEN, "merge telescaunul Fortini" to IS_OPEN, "cât mai e deschis telescaunul" to IS_OPEN, "la ce oră se închide telescaunul Fortini" to IS_OPEN,
        "mă doare genunchiul, vreau ceva ușor până jos" to EASY_WAY_DOWN, "care e cel mai ușor drum în jos" to EASY_WAY_DOWN, "du-mă jos" to EASY_WAY_DOWN,
        "unde e Ana" to FIND_FRIEND, "unde e Mihai acum" to FIND_FRIEND,
        "evită telescaunul Fortini" to AVOID_WAY, "nu vreau pe pârtia 12" to AVOID_WAY, "nu mai evita telescaunul Fortini" to USE_WAY,
        "nu mai vreau negre azi" to SET_ROUTE_PREFS,
        "cât mai e" to ETA, "cât mai durează" to ETA, "du-mă la pârtia 12" to NAVIGATE, "du-mă jos la telescaunul Fortini" to NAVIGATE,
        "unde mâncăm" to FIND_FOOD, "unde e toaleta" to FIND_TOILETS, "unde sunt toți" to GROUP_STATUS, "mergem la Fortini" to NAVIGATE,
        "vreau o pârtie roșie lungă" to UNKNOWN,
    )

    @Test
    fun notTheWrongThing() {
        val c = ask("I'm not hungry, take me to slope 12")
        assertEquals("12" to NAVIGATE, c.way?.ref to c.intent)
        val lunch = ask("somewhere sunny for lunch but no blacks")
        assertEquals(FIND_FOOD, lunch.intent)
        assertEquals(mapOf("black" to SlopeChoice.AVOID), lunch.slopeChoices)
        assertEquals("OK, I'll keep you off black slopes. ", VoiceCommands.coloursReply(lunch, Speech.EN))
        assertEquals(mapOf("black" to SlopeChoice.AVOID), ask("du-mă la un restaurant, fără negre", Speech.RO).slopeChoices)
        assertEquals("Ana Popescu", ask("where's ana").person)
        assertEquals("12", ask("avoid slope 12").way?.ref)
    }

    private fun waits(vararg w: Pair<String, Double>) = open.copy(queueDelay = w.toMap(), liveQueues = w.map { it.first }.toSet())

    @Test
    fun queues() {
        assertEquals("Nobody has measured the queues near you yet.", VoiceAnswers.shortestQueue(router, SampleResort.top, skier, open, Speech.EN))
        val said = VoiceAnswers.shortestQueue(router, SampleResort.top, skier, waits(fortini.id to 900.0, ursul.id to 240.0), Speech.EN)
        assertTrue(said.startsWith("The shortest queue I know of is at the Ursul drag lift: about "), said)
        assertEquals("The Fortini chairlift: about 15 minutes of queue right now.", VoiceAnswers.liftQueue(fortini, skier, waits(fortini.id to 900.0), Speech.EN))
        assertTrue(VoiceAnswers.liftQueue(fortini, skier, open, Speech.EN).startsWith("I don't know the queue at the Fortini"))
        // A closed lift has no queue, but isn't an answer.
        val closed = waits(fortini.id to 900.0, ursul.id to 0.0).copy(closedWays = setOf(ursul.id))
        assertTrue("Fortini" in VoiceAnswers.shortestQueue(router, SampleResort.top, skier, closed, Speech.EN))
        assertEquals("Skiers say the Ursul drag lift is closed.", VoiceAnswers.liftQueue(ursul, skier, closed, Speech.EN))
    }

    @Test
    fun openOrNot() {
        fun at(hour: Double) = (Instant.parse("2027-01-13T00:00:00Z").epochSeconds + hour * 3600)
        val campiglio = OsmImporter.build("campiglio", "Madonna di Campiglio", javaClass.getResource("/campiglio-osm.json")!!.readText())
        val lift = campiglio.ways.values.first { it.isLift && it.name?.contains("Spinale") == true }
        // Its own site says 8:30 to 16:30.
        fun open(hour: Double) = RoutingConditions(at(hour), liftHours = LiftHours.today("madonna-di-campiglio", campiglio, at(hour), TimeZone.UTC))
        assertEquals("The Spinale Express gondola opens at 08:30.", VoiceAnswers.isOpen(lift, open(6.0), Speech.EN))
        assertEquals("The Spinale Express gondola should be running, until 16:30.", VoiceAnswers.isOpen(lift, open(11.0), Speech.EN))
        assertEquals("The Spinale Express gondola has closed for today.", VoiceAnswers.isOpen(lift, open(20.0), Speech.EN))
        assertTrue("16:30" in VoiceAnswers.liftHours(open(11.0), Speech.EN))
        assertTrue("16:30" in VoiceAnswers.liftHours(open(11.0), Speech.RO))
        assertTrue(VoiceAnswers.isOpen(fortini, open, Speech.EN).startsWith("I haven't heard that the Fortini chairlift is closed"))
        assertEquals("The Fortini chairlift has probably closed for today. I don't know its exact hours.",
            VoiceAnswers.isOpen(fortini, RoutingConditions(at(20.0), liftHours = LiftHours.today("sample", map, at(20.0), TimeZone.UTC)), Speech.EN))
    }

    @Test
    fun wayDown() {
        val top = VoiceAnswers.easiestWayDown(router, SampleResort.top, null, skier, open, Speech.EN)
        val r = assertNotNull(top.route)
        assertEquals(PisteDifficulty.EASY, top.limit)
        assertTrue(r.steps.filter { it.type == WayType.PISTE }.all { map.ways.getValue(it.wayId).difficulty == PisteDifficulty.EASY })
        assertEquals("You're already at the bottom.", VoiceAnswers.easiestWayDown(router, SampleResort.bottom, null, skier, open, Speech.EN).reply)
        // On a real mountain, from the top of every lift: a way down, and never harder than it says.
        for (f in listOf("ischgl", "campiglio", "sinaia")) {
            val m = OsmImporter.build(f, f, javaClass.getResource("/$f-osm.json")!!.readText())
            val rt = Router(m)
            val lifts = m.catalog.filter { it.isLift }
            lifts.take(25).forEach { l ->
                val d = VoiceAnswers.easiestWayDown(rt, l.geometry.last(), null, skier, open, Speech.RO)
                val route = assertNotNull(d.route, "$f, ${l.displayName}: ${d.reply}")
                assertTrue(route.steps.filter { it.type == WayType.PISTE }.all { s -> m.ways.getValue(s.wayId).difficulty?.let { it <= d.limit!! } ?: (d.limit == PisteDifficulty.EXPERT) }, d.reply)
            }
        }
    }

    @Test
    fun friends() {
        fun ana(at: Coordinate, age: Double = 20.0, paused: Boolean = false) = listOf(FriendFix("a", "Ana", at, skier, now - age, sharingPaused = paused))
        fun where(f: List<FriendFix>, who: String = "Ana", s: Speech = Speech.EN) = VoiceAnswers.friend(who, f, router, SampleResort.bottom, now, open, s)
        assertTrue(where(ana(Coordinate(45.005, 25.002))).startsWith("Ana is on red 53, Lupului, about "))
        assertEquals("Ana is here.", where(ana(SampleResort.bottom)))
        assertTrue("last seen" in where(ana(SampleResort.top, age = 900.0)))
        assertTrue(where(ana(SampleResort.top, paused = true)).contains("paused"))
        assertTrue(where(ana(SampleResort.top), "Mihai").startsWith("I can't see Mihai here."))
    }

    @Test
    fun avoidedForTheDay() {
        var kept: String? = null
        val w = VoiceWishes(null) { kept = it }
        val s53 = map.ways.values.first { it.ref == "53" }
        val to = map.nearestNode(SampleResort.bottom)!!
        fun ways(v: VoiceWishes) = router.route(SampleResort.top, to, SkierProfile.INTERMEDIATE, v.conditions(open))!!
        assertTrue(ways(w).steps.any { it.wayId == s53.id })
        w.avoid(s53, map, now)
        assertTrue(ways(w).steps.none { it.wayId == s53.id }, ways(w).summary)
        assertEquals("", VoiceAnswers.stillUses(ways(w), w.avoided(now), map, Speech.EN))
        // Also after a restart, but not tomorrow.
        assertEquals(setOf(s53.id), VoiceWishes(kept) {}.avoided(now))
        assertEquals(emptySet(), VoiceWishes(kept) {}.avoided(now + 86_400))
        w.use(s53, map, now)
        assertEquals(emptySet(), w.avoided(now))
        // The only way up is still the way up, and Pistio says so.
        w.avoid(fortini, map, now)
        val up = router.route(SampleResort.bottom, map.nearestNode(SampleResort.top)!!, skier, w.conditions(open))!!
        assertEquals(" There's no good way there without the Fortini chairlift.", VoiceAnswers.stillUses(up, w.avoided(now), map, Speech.EN))
        assertNull(w.limit)
    }
}

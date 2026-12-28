package app.pistio.core

import app.pistio.core.group.FriendFix
import app.pistio.core.group.Regroup
import app.pistio.core.group.RegroupStatus
import app.pistio.core.guidance.ManeuverBuilder
import app.pistio.core.guidance.VoiceGuide
import app.pistio.core.i18n.Lang
import app.pistio.core.i18n.Speech
import app.pistio.core.map.PointOfInterest
import app.pistio.core.routing.Router
import app.pistio.core.routing.RoutingConditions
import app.pistio.core.routing.SkierProfile
import app.pistio.core.social.AcceptOutcome
import app.pistio.core.social.AliasBook
import app.pistio.core.social.AliasScope
import app.pistio.core.social.Invites
import app.pistio.core.social.Friend
import app.pistio.core.social.SkiGroup
import app.pistio.core.social.SocialGraph
import app.pistio.core.social.SocialPoll
import app.pistio.core.voice.VoiceCommands
import app.pistio.core.voice.VoiceIntent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SocialAndLanguageTest {
    private val map = SampleResort.map()
    private val router = Router(map)
    private val now = 1_700_000_000.0
    private val fortini get() = map.catalog.first { it.name == "Fortini" }
    private val onRed53 = Coordinate(45.005, 25.002)

    private fun speech(lang: Lang, vararg aliases: Pair<String, AliasScope>, groups: List<String> = listOf("g1")) = Speech(lang, AliasBook(
        aliases.map { (phrase, scope) -> PistioCore.alias(map.id, fortini.id, phrase, scope, "g1", "me", "Me", now) }, "me", groups))

    // --- Romanian -------------------------------------------------------------------------------

    @Test
    fun romanianNamesAndCounts() {
        val ro = Speech.RO
        assertEquals("telescaunul Fortini", ro.officialName(fortini))
        val red = map.catalog.first { it.ref == "53" }
        assertEquals("pârtia roșie 53, Lupului", ro.officialName(red))
        assertEquals("Roșie 53 Lupului", ro.shortName(red))
        assertEquals("1 minut", ro.minutes(60.0))
        assertEquals("5 minute", ro.minutes(300.0))
        assertEquals("20 de minute", ro.minutes(1200.0))
        assertEquals("200 de metri", ro.distance(210.0))
        assertEquals("10 metri", ro.distance(12.0))
        assertEquals("1,5 kilometri", ro.distance(1500.0))
        assertEquals("Ana, Mihai și Ioana", ro.names(listOf("Ana", "Mihai", "Ioana")))
    }

    @Test
    fun romanianGuidance() {
        val route = router.route(SampleResort.bottom, map.nearestNode(SampleResort.ursulBottom)!!, SkierProfile.INTERMEDIATE, RoutingConditions(now))!!
        val ms = ManeuverBuilder.build(route, map, Speech.RO)
        assertEquals("Ia telescaunul Fortini, drept înainte.", ms[0].text)
        assertEquals("Sus, ia-o la dreapta pe pârtia albastră 12.", ms[1].text)
        assertEquals("Instalație în față · Telescaun Fortini", ms[0].short)
        val guide = VoiceGuide.create(route, map, "Ursul", Speech.RO)
        assertTrue(guide.start().text.startsWith("Traseu spre Ursul. Cam"), guide.start().text)
        assertEquals("Traseu nou.", VoiceGuide.rerouteIn(Speech.RO).text)
    }

    @Test
    fun romanianRegroupSaysLastSeen() {
        val r = Regroup(router, SampleResort.bottom, "baza Fortini", now, Speech.RO)
        r.update(listOf(FriendFix("d", "Dan", onRed53, SkierProfile.INTERMEDIATE, now, 40)), now, RoutingConditions(now))
        val s = r.update(listOf(FriendFix("d", "Dan", onRed53, SkierProfile.INTERMEDIATE, now, 6)), now + 660, RoutingConditions(now + 660))
        assertEquals(RegroupStatus.LAST_SEEN, s.members[0].status)
        assertEquals("Ultima locație de la Dan: acum 11 minute, pârtia roșie 53, Lupului. Avea 6% baterie.", s.news.single())
    }

    @Test
    fun pausedSharingIsNotAConcern() {
        val r = Regroup(router, SampleResort.bottom, "Fortini bottom", now)
        val s = r.update(listOf(FriendFix("i", "Ioana", onRed53, SkierProfile.INTERMEDIATE, now - 900, null, sharingPaused = true)), now, RoutingConditions(now))
        assertEquals(RegroupStatus.PAUSED, s.members[0].status)
        assertTrue(!s.members[0].concern)
        assertNull(s.allTogetherIn)
        assertEquals("Ioana paused location sharing.", s.spoken)
    }

    @Test
    fun romanianVoiceCommands() {
        val c = VoiceCommands.parse("du-mă la telescaunul Fortini", map, Speech.RO)
        assertEquals(VoiceIntent.NAVIGATE, c.intent)
        assertEquals("Sus sau jos?", c.reply)
        assertEquals("Mergem spre telescaunul Fortini.", VoiceCommands.answerEnd("jos", c.way!!, Speech.RO)!!.reply)
        assertEquals("Am oprit navigația.", VoiceCommands.parse("oprește navigarea", map, Speech.RO).reply)
    }

    // --- Nicknames ------------------------------------------------------------------------------

    @Test
    fun nicknamesAreUnderstoodAndSpoken() {
        val sp = speech(Lang.EN, "N1" to AliasScope.PERSONAL, "the chair with the yellow bubble" to AliasScope.GROUP)
        for (said in listOf("take me to n1", "let's go to N 1", "N1", "take n one", "take the chair with the yellow bubble")) {
            val c = VoiceCommands.parse(said, map, sp)
            assertEquals(VoiceIntent.NAVIGATE, c.intent, said)
            assertEquals(fortini.id, c.way?.id, said)
        }
        // Mine wins over the group's in guidance.
        assertEquals("N1, the Fortini chairlift", sp.name(fortini))
        val route = router.route(SampleResort.bottom, map.nearestNode(SampleResort.ursulBottom)!!, SkierProfile.INTERMEDIATE, RoutingConditions(now))!!
        assertEquals("Take N1, the Fortini chairlift, straight ahead.", ManeuverBuilder.build(route, map, sp)[0].text)
        assertEquals("Lift ahead · N1", ManeuverBuilder.build(route, map, sp)[0].short)
    }

    @Test
    fun groupNicknamesOnlyForItsMembers() {
        val outsider = speech(Lang.EN, "the chair with the yellow bubble" to AliasScope.GROUP, groups = emptyList())
        assertNull(outsider.nickname(fortini))
        val member = speech(Lang.EN, "the chair with the yellow bubble" to AliasScope.GROUP)
        assertEquals("the chair with the yellow bubble", member.nickname(fortini))
    }

    @Test
    fun teachingNicknamesByVoice() {
        val here = VoiceCommands.parse("call this lift N1", map, Speech.EN)
        assertEquals(VoiceIntent.TEACH_ALIAS, here.intent)
        assertEquals("N1", here.aliasPhrase)
        assertNull(here.way, "\"this\" means the lift I'm on")
        assertEquals(AliasScope.PERSONAL, here.aliasScope)

        val named = VoiceCommands.parse("N1 is the Fortini chair for the group", map, Speech.EN)
        assertEquals(VoiceIntent.TEACH_ALIAS, named.intent)
        assertEquals(fortini.id, named.way?.id)
        assertEquals(AliasScope.GROUP, named.aliasScope)
        assertEquals("Got it: N1 is the Fortini chairlift. I'll share it with your group.",
            VoiceCommands.taught("N1", named.way, named.aliasScope, Speech.EN))

        val ro = VoiceCommands.parse("N1 înseamnă telescaunul Fortini", map, Speech.RO)
        assertEquals(VoiceIntent.TEACH_ALIAS, ro.intent)
        assertEquals(fortini.id, ro.way?.id)
        assertEquals("Am ținut minte: N1 e telescaunul Fortini.", VoiceCommands.taught("N1", ro.way, ro.aliasScope, Speech.RO))

        val roHere = VoiceCommands.parse("numește telescaunul ăsta bula galbenă pentru grup", map, Speech.RO)
        assertEquals("bula galbenă", roHere.aliasPhrase)
        assertEquals(AliasScope.GROUP, roHere.aliasScope)

        // Questions are not teaching.
        assertEquals(VoiceIntent.GROUP_STATUS, VoiceCommands.parse("where is everyone", map, Speech.EN).intent)
        assertEquals(VoiceIntent.REPEAT, VoiceCommands.parse("what is next", map, Speech.EN).intent)
    }

    @Test
    fun addingTheSameNicknameReplacesIt() {
        val a = PistioCore.alias(map.id, fortini.id, "n1", AliasScope.PERSONAL, null, "me", null, now)
        val b = PistioCore.alias(map.id, "other", "N1", AliasScope.PERSONAL, null, "me", null, now + 1)
        val list = PistioCore.addAlias(PistioCore.addAlias(emptyList(), a), b)
        assertEquals(listOf("other"), list.map { it.wayId })
        assertEquals("N1", a.phrase)
    }

    // --- Invites --------------------------------------------------------------------------------

    @Test
    fun inviteMakesFriendsStraightAway() {
        val ana = SocialGraph().newGroup("Poiana weekend", "ana", now, now + 3 * 86400)
        val group = ana.groups.single()
        val sent = ana.invite("ana", "Ana", group, "poiana", now)
        assertTrue(sent.link.startsWith(Invites.WEB))
        assertTrue(Invites.message(sent.invite, sent.link, Lang.EN).contains("invited you to \"Poiana weekend\""))

        val opened = assertNotNull(Invites.parse(sent.link))
        assertEquals(sent.invite, opened)
        assertEquals(opened, Invites.parse(Invites.SCHEME + Invites.encode(opened)))
        assertTrue(sent.link.startsWith("https://pistioapp.com/i/"))
        // Links shared before the move to pistioapp.com keep working.
        assertEquals(opened, Invites.parse("https://pistio-coolify.bogdanripa.com/i/" + Invites.encode(opened)))

        val mine = SocialGraph().accept(opened, "bogdan", now + 60)
        assertEquals(AcceptOutcome.JOINED, mine.outcome)
        assertTrue(mine.graph.isFriend("ana"))
        assertEquals(listOf("ana", "bogdan"), mine.graph.groups.single().memberIds)
        assertEquals(now + 3 * 86400, mine.graph.groups.single().expiresAt)
        assertEquals("You and Ana are now friends. You've joined \"Poiana weekend\".", Invites.welcome(mine, opened, Lang.EN))
        assertEquals("Tu și Ana sunteți acum prieteni. Ai intrat în grupul „Poiana weekend”.", Invites.welcome(mine, opened, Lang.RO))

        // Opening it again changes nothing; Ana's side learns about it from the backend.
        assertEquals(AcceptOutcome.ALREADY_FRIENDS, mine.graph.accept(opened, "bogdan", now + 120).outcome)
        val anaAfter = sent.graph.inviteeJoined(opened.id, "bogdan", "Bogdan", now + 61)
        assertTrue(anaAfter.isFriend("bogdan"))
        assertEquals(listOf("ana", "bogdan"), anaAfter.groups.single().memberIds)
    }

    @Test
    fun ownExpiredAndBrokenInvites() {
        val sent = SocialGraph().invite("ana", "Ana", null, null, now)
        assertEquals(AcceptOutcome.OWN_INVITE, SocialGraph().accept(sent.invite, "ana", now).outcome)
        assertEquals(AcceptOutcome.EXPIRED, SocialGraph().accept(sent.invite, "bob", now + Invites.VALID_FOR + 1).outcome)
        assertNull(Invites.parse("https://pistio-coolify.bogdanripa.com/i/not-an-invite"))
        assertNull(Invites.parse("hello"))
    }

    @Test
    fun anInviteSurvivesTheStore() {
        val sent = SocialGraph().invite("ana", "Ana", null, null, now)
        val payload = Invites.encode(sent.invite)
        // Google Play hands over the invite page's referrer.
        assertEquals(sent.link, Invites.fromInstall("invite=$payload"))
        assertEquals(sent.link, Invites.fromInstall("utm_source=x&invite=$payload"))
        assertEquals(sent.link, Invites.fromInstall("invite%3D$payload"))
        assertNull(Invites.fromInstall("utm_source=google-play&utm_medium=organic"))
        assertNull(Invites.fromInstall("invite=broken"))
        // Pasted: the link alone, or the whole message it came in.
        assertEquals(sent.invite, Invites.parse(sent.link + "\n"))
        assertEquals(sent.invite, Invites.parse(Invites.message(sent.invite, sent.link, Lang.EN)))
        assertEquals(sent.invite, Invites.parse("Look: ${sent.link} see you there"))
        assertEquals("Ana invited you. Sign in and you're friends.", Invites.waiting(sent.link, Lang.EN))
        assertEquals("Sign in and you're in \"Crew\".", Invites.waiting(Invites.link(sent.invite.copy(groupId = "g", groupName = "Crew", link = true)), Lang.EN))
        assertNull(Invites.waiting("https://example.com", Lang.EN))
    }

    @Test
    fun serverStateWinsForFriendsAndSharedGroups() {
        val local = SocialGraph().newGroup("Just us", "me", now, null)
            .copy(friends = listOf(Friend("old", "Old", now)))
        val shared = SkiGroup("g1", "Poiana", "ana", listOf("ana", "me"), now, null)
        val merged = local.withServer(listOf(Friend("ana", "Ana", now)), listOf(shared))
        assertEquals(listOf("ana"), merged.friends.map { it.id })
        assertEquals(listOf("Just us", "Poiana"), merged.groups.map { it.name })
        val again = merged.withServer(listOf(Friend("ana", "Ana", now)), listOf(shared.copy(memberIds = listOf("ana", "me", "bob"))))
        assertEquals(2, again.groups.size)
        assertEquals(3, again.groups.last().memberIds.size)
    }

    @Test
    fun readsTheServersAnswer() {
        val json = """{"joined":true,"friend":{"id":"google:1","name":"Bogdan"},
            "friends":[{"id":"google:1","name":"Bogdan","picture":"https://x","since":1.7E9,"viaInvite":"inv"}],
            "groups":[{"id":"g","name":"Poiana","ownerId":"google:1","memberIds":["google:1","google:2"],"createdAt":1.7E9}]}"""
        val st = app.pistio.core.PistioJson.decodeServerSocial(json)
        assertEquals("Bogdan", st.friends.single().name)
        assertEquals("inv", st.friends.single().viaInvite)
        assertEquals(listOf("google:1", "google:2"), st.groups.single().memberIds)
        assertNull(st.groups.single().expiresAt)
    }

    @Test
    fun listsSayWhatThingsAreInRomanian() {
        val red = map.catalog.first { it.ref == "53" }
        assertEquals("pârtie roșie", Speech.RO.kindLabel(red))
        assertEquals("telescaun", Speech.RO.kindLabel(fortini))
        assertEquals("red slope", Speech.EN.kindLabel(red))
        val at = Coordinate(45.0, 25.0)
        val hut = PointOfInterest("h", PointOfInterest.Kind.RESTAURANT, null, at, 0)
        assertEquals("restaurant", Speech.RO.poiName(hut, null))
        assertEquals("mountain restaurant", Speech.EN.poiName(hut, null))
        val station = PointOfInterest(PointOfInterest.LIFT_BOTTOM + fortini.id, PointOfInterest.Kind.LIFT_STATION, "Chairlift Fortini (bottom)", at, 0)
        assertEquals("Telescaun Fortini (jos)", Speech.RO.poiName(station, map))
        assertEquals("Chairlift Fortini (bottom)", Speech.EN.poiName(station, map))
    }

    @Test
    fun theWatchHintsAreUnderstood() {
        assertEquals(VoiceIntent.GROUP_STATUS, VoiceCommands.parse("unde sunt toți", null, Speech.RO).intent)
        assertEquals(VoiceIntent.STOP_NAVIGATION, VoiceCommands.parse("oprește navigația", null, Speech.RO).intent)
    }

    @Test
    fun theAppLooksForNewFriendsOftenOnlyRightAfterSendingAnInvite() {
        val t = 1_000_000.0
        assertEquals(SocialPoll.CALM_S, SocialPoll.intervalS(SocialGraph(), t))
        val sent = SocialGraph().invite("google:me", "Me", null, null, t).graph
        assertEquals(SocialPoll.QUICK_S, SocialPoll.intervalS(sent, t + 60))
        assertEquals(SocialPoll.CALM_S, SocialPoll.intervalS(sent, t + SocialPoll.AFTER_INVITE_S + 1))
    }
}

package app.pistio.android

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.pistio.android.data.DemoSwitch
import app.pistio.android.data.Friend
import app.pistio.android.data.SkiAreas
import app.pistio.core.Coordinate
import app.pistio.core.PistioJson
import app.pistio.core.Time
import app.pistio.core.activity.ActivityKind
import app.pistio.core.activity.DemoDay
import app.pistio.core.live.LiveBoardCache
import app.pistio.core.map.ResortMap
import app.pistio.core.routing.PreviewSpot
import app.pistio.android.data.Ability
import app.pistio.core.social.GroupMember
import app.pistio.core.social.QuickMessage
import app.pistio.core.social.SkiGroup
import app.pistio.core.social.SkiModeState
import app.pistio.core.social.SocialGraph
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestName
import org.junit.runner.RunWith
import kotlin.math.log2

/**
 * Pictures for an ad, not a test (iPhone: PistioUITests/ReelUITests): friends with English names, a made-up morning.
 * Runs only with `-e reel ischgl` or `-e reel campiglio` and `setprop debug.pistio.reel 1`. The scenes (where the crew is, where
 * the map looks) and the real forecast come from /data/local/tmp/pistio-reel; the pictures go to its `shots` folder.
 */
@RunWith(AndroidJUnit4::class)
class ReelTest {
    @get:Rule val rule = createEmptyComposeRule()
    @get:Rule val test = TestName()

    private val place = InstrumentationRegistry.getArguments().getString("reel")
    private val campiglio get() = place == "campiglio"
    /** `-e reel sinaia`: the Romanian ad. Three friends, everything in Romanian, a made-up board (tools/reel/sinaia.py). */
    private val sinaia get() = place == "sinaia"
    private val crew get() = if (sinaia) "Gașca de la Sinaia" else if (campiglio) "Campiglio crew" else "Ischgl crew"
    private val spot get() = if (sinaia) "Apres Ski" else if (campiglio) "Chalet Fiat" else "Idalp"
    private val lift get() = if (sinaia) "Telescaun Dorului" else if (campiglio) "Rododendro express" else "Greitspitzbahn"
    private val topHeight get() = if (sinaia) 2_060.0 else if (campiglio) 2_090.0 else 2_430.0
    /** What the app says, in the language of the pictures. */
    private fun says(en: String, ro: String) = if (sinaia) ro else en
    private val dir = "/data/local/tmp/pistio-reel"
    private lateinit var scenario: ActivityScenario<MainActivity>
    private lateinit var scene: JSONObject

    private data class Person(val id: String, val name: String, val ability: Ability, val activity: ActivityKind, val battery: Int)
    private val people = if (place == "sinaia") listOf(
        Person("demo-ioana", "Ioana", Ability.ADVANCED, ActivityKind.SKIING, 82),
        Person("demo-andrei", "Andrei", Ability.ADVANCED, ActivityKind.LIFT, 64),
        Person("demo-mihai", "Mihai", Ability.INTERMEDIATE, ActivityKind.STOPPED, 76),
    ) else listOf(
        Person("demo-emma", "Emma", Ability.ADVANCED, ActivityKind.SKIING, 82),
        Person("demo-jack", "Jack", Ability.ADVANCED, ActivityKind.LIFT, 64),
        Person("demo-olivia", "Olivia", Ability.INTERMEDIATE, ActivityKind.SKIING, 71),
        Person("demo-ryan", "Ryan", Ability.INTERMEDIATE, ActivityKind.STOPPED, 57),
        Person("demo-chloe", "Chloe", Ability.INTERMEDIATE, ActivityKind.SKIING, 90),
    ) + if (place == "campiglio") listOf(Person("demo-george", "George", Ability.ADVANCED, ActivityKind.STOPPED, 76)) else emptyList()

    @Before fun onlyWhenAsked() {
        assumeTrue("pictures only when asked for", place != null)
        check(DemoSwitch.reel) { "debug.pistio.reel is off: the made-up day could be measured and sent" }
        check(!T.c.server.hasSession) { "someone is signed in here" }
        java.util.Locale.setDefault(if (sinaia) java.util.Locale.forLanguageTag("ro-RO") else java.util.Locale.UK) // 10:32, as on the iPhone
    }

    // Scene

    private fun at(s: String) = s.split(",").map { it.toDouble() }.let { Coordinate(it[0], it[1]) }
    private fun line(key: String) = scene.getString(key).split(";").map(::at)
    private fun file(name: String) = T.shell("cat $dir/$name").also { check(it.isNotBlank()) { "no $name" } }
    private fun vm(change: (AppViewModel) -> Unit) = scenario.onActivity { change(ViewModelProvider(it)[AppViewModel::class.java]) }

    private fun launch(which: String = "main") {
        scene = JSONObject(file("scenes.json")).getJSONObject(place!!).getJSONObject(which)
        // Android's cards are taller and the map's credits lie on the map: some scenes have a camera of their own.
        JSONObject(file("scenes.json")).getJSONObject("$place-android").optJSONObject(which)?.let { own -> own.keys().forEach { scene.put(it, own.getString(it)) } }
        val top = at(scene.getString("top"))
        T.ready(name = "Alex", at = top)
        T.inst.runOnMainSync { T.c.settings.update { it.copy(language = says("en", "ro")) } }
        T.grant(android.Manifest.permission.RECORD_AUDIO)
        crewHere(null)
        scenario = T.launch()
        T.at(top)
        rule.waitFor(hasTestTag("start_panel"), 120_000)
        crewHere(T.c.mapState.value?.first)
        if (sinaia) board() // 80% open in every picture, on the map too
    }

    private fun board() {
        val map = T.c.mapState.value?.first ?: error("no map open")
        T.inst.runOnMainSync { T.c.boards.show(LiveBoardCache(map.id, file("$place-board.json"), Time.now())) }
    }

    /** The crew where this picture has them, just seen. */
    private fun crewHere(map: ResortMap?) {
        val now = Time.now()
        val spots = scene.getString("people").split(";").associate { p -> p.split(":").let { it[0] to Coordinate(it[1].toDouble(), it[2].toDouble()) } }
        val me = T.c.userId
        val members = listOf(GroupMember(me, "Alex")) + people.map { GroupMember(it.id, it.name) }
        T.inst.runOnMainSync {
            T.c.friends.showForPictures(people.mapNotNull { p ->
                val c = spots[p.id] ?: return@mapNotNull null
                val stopped = p.activity == ActivityKind.STOPPED
                Friend(p.id, p.name, p.ability, c, now - 15, p.activity, if (stopped) null else map?.nearestWay(c, 60.0)?.displayName,
                    battery = p.battery, charging = false, skiing = true, stillSince = if (stopped) now - 120 else null)
            })
            T.c.social.showForPictures(SocialGraph(people.map { app.pistio.core.social.Friend(it.id, it.name, now - 300 * 86400) },
                listOf(SkiGroup("demo-group", crew, me, members.map { it.id }, now - 3 * 86400, null, members, hasLink = true))), SkiModeState("demo-group", now))
            if (map != null && T.c.messages.groupThread("demo-group").isEmpty()) T.c.messages.showForPictures(chats(me, now))
        }
    }

    private fun chats(me: String, now: Double): List<QuickMessage> {
        fun say(n: Int, from: String, text: String, ago: Int, private: String? = null) =
            QuickMessage("demo-r$n", from, if (private == null) "" else if (from == me) private else me, "text", at = now - ago,
                state = if (from == me) QuickMessage.READ else null, text = text, groupId = if (private == null) "demo-group" else null, createdAt = now - ago)
        if (sinaia) return listOf(say(1, "demo-andrei", "Zăpada e super sus! ❄️", 900), say(2, "demo-ioana", "Vin și eu, sunt în telescaun", 780), say(3, me, "Pe unde sunteți?", 420),
            say(4, "demo-mihai", "La $spot, țin o masă ☕", 360), say(5, "demo-andrei", "Două minute și ajung!", 200), say(6, "demo-ioana", "Hai, ne vedem la $spot!", 60),
            say(7, me, "Mai dăm o tură împreună?", 240, "demo-ioana"), say(8, "demo-ioana", "Da! Hai după mine 🎿", 90, "demo-ioana"))
        return listOf(say(1, "demo-jack", "Fresh snow up here! ❄️", 900), say(2, "demo-olivia", "On my way up", 780), say(3, me, "Where is everyone?", 420),
            say(4, "demo-ryan", "At $spot, getting a table 🍻", 360), say(5, "demo-chloe", "Two more minutes!", 200), say(6, "demo-emma", "Let's meet up at $spot!", 60),
            say(7, me, "One more run together?", 240, "demo-emma"), say(8, "demo-emma", "Yes! Come find me 🎿", 90, "demo-emma"))
    }

    // Skiing

    private var height = 0.0
    private fun fix(c: Coordinate, speed: Double) {
        val loc = T.location(c, 5f, height, speed = speed.toFloat())
        T.inst.runOnMainSync { T.c.tracker.ingest(listOf(loc)) }
        T.mockOnly(c)
    }

    /** A fix a second down the slope at 9.5 m/s: the panel says Skiing. */
    private fun ski(way: List<Coordinate>) = way.zipWithNext().forEach { (a, b) ->
        val d = a.distanceTo(b); val n = maxOf(1, Math.round(d / 8.5).toInt())
        for (i in 1..n) {
            val f = i.toDouble() / n
            height -= 0.18 * d / n
            fix(Coordinate(a.latitude + (b.latitude - a.latitude) * f, a.longitude + (b.longitude - a.longitude) * f), 9.5)
            Thread.sleep(850)
        }
    }

    /** START, with the morning so far; then down to where the picture is taken. The drawer at a peek. */
    private fun start() {
        val top = at(scene.getString("top"))
        rule.tapText("START")
        rule.waitFor(hasTestTag("recording_panel"))
        val map = T.c.mapState.value?.first ?: error("no map open")
        height = topHeight
        val day = DemoDay.byLifts(map, scene.getString("morning").split("|"), top, Time.now(), height, 270.0, 900.0)
        check(day.size > 10) { "no morning" }
        T.inst.runOnMainSync { T.c.tracker.loadDemo(day) }
        check(T.c.tracker.state.value.demo) { "the made-up morning passes for a real one" }
        ski(listOf(top, at(scene.getString("me"))))
        drawer(0)
    }

    /** 0 closed, 1 half open. It opens half way. */
    private var stop = 1
    private fun drawer(to: Int) {
        while (stop != to) { tapTag("drawer_handle"); stop = (stop + 1) % 3; Thread.sleep(700) }
        Thread.sleep(1_000)
    }

    /** Which of the scene's cameras: 0 the way above its open steps, 1 the way alone, 2 (Folgarida) before there is a way. The map's own tiles need a while. */
    private fun pin(n: Int, wait: Long = 9_000) {
        val p = scene.getString("pin").split("|")[n].split(",").map { it.toDouble() }
        val c = Coordinate(p[0], p[1])
        repeat(2) {
            val zoom = zoom() + log2((T.mapSpanKm(scenario) ?: error("no map")) * 1000 / p[2])
            T.panMap(scenario, c, zoom, T.device.displayHeight * 0.544f)
            Thread.sleep(600)
        }
        Thread.sleep(wait)
    }

    private fun zoom(): Double {
        var z = 0.0
        scenario.onActivity { a ->
            fun find(v: android.view.View): org.osmdroid.views.MapView? = when (v) {
                is org.osmdroid.views.MapView -> v
                is android.view.ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { find(v.getChildAt(it)) }
                else -> null
            }
            z = find(a.window.decorView)?.zoomLevelDouble ?: 0.0
        }
        return z
    }

    // Hands

    private fun tapTag(tag: String) {
        rule.waitFor(hasTestTag(tag))
        rule.onAllNodes(hasTestTag(tag), useUnmergedTree = true)[0].performClickSafe()
    }

    private fun swipe(from: Double, to: Double, steps: Int = 40) {
        val d = T.device
        d.swipe(d.displayWidth / 2, (d.displayHeight * from).toInt(), d.displayWidth / 2, (d.displayHeight * to).toInt(), steps)
        d.waitForIdle()
        Thread.sleep(800)
    }

    /** The clock at the top follows the phone's, with a full battery and good signal; then the picture. */
    private fun shot(name: String) {
        T.inst.runOnMainSync { T.c.nearby.dismiss() } // "Ryan is nearby" would cover the crew
        rule.waitForIdle()
        val t = java.text.SimpleDateFormat("HHmm", java.util.Locale.US).format(java.util.Date())
        T.shell("am broadcast -a com.android.systemui.demo -e command clock -e hhmm $t")
        Thread.sleep(500)
        T.shell("mkdir -p $dir/shots")
        T.shell("screencap -p $dir/shots/$name.png")
        nothingShared()
    }

    /** After every picture: nothing of the made-up day was measured, waits to go out, or could. */
    private fun nothingShared() {
        val c = T.c
        check(DemoSwitch.reel && !c.server.hasSession) { "the way to the server is open" }
        check(c.uploads.pending.value == 0) { "${c.uploads.pending.value} uploads are waiting" }
        check(c.contributions.all.value.isEmpty() && c.todayQueues.value.isEmpty()) { "something was measured" }
        check(c.logbook.days.value.isEmpty()) { "the made-up day is in the Logbook" }
        if (c.tracker.state.value.isRecording) check(c.tracker.state.value.demo) { "the made-up day passes for a real one" }
    }

    /** The way just asked for: the map with its steps (the main picture), all the steps, the way alone, and on the way. */
    private fun directions(no: Int, to: String) {
        rule.waitFor(hasTestTag("route_step"), 30_000)
        crewHere(T.c.mapState.value?.first)
        pin(0)
        shot("${no}a-map-and-steps-to-$to")
        swipe(0.55, 0.1)
        shot("${no}b-all-steps-to-$to")
        closeSheet()
        pin(1)
        shot("${no}c-route-to-$to")
        rule.onAllNodes(hasText(says("Go", "Du-mă")))[0].performClickSafe()
        Thread.sleep(1_500)
        crewHere(T.c.mapState.value?.first)
        ski(line("ski"))
        shot("${no}d-on-the-way-to-$to")
        rule.onAllNodes(hasText(says("arrive", "ajungi la"), substring = true))[0].performClickSafe()
        rule.waitFor(hasTestTag("route_step"))
        pin(0, 6_000)
        ski(line("ski").takeLast(2))
        shot("${no}e-on-the-way-map-and-steps-to-$to")
    }

    private fun closeSheet() {
        T.device.pressBack()
        Thread.sleep(1_500)
        rule.waitForIdle()
        if (rule.exists(hasTestTag("route_step"))) { T.device.pressBack(); Thread.sleep(1_500) }
    }

    /**
     * Before any picture: even a made-up morning that passes for a real one (not marked as a demo) measures nothing, leaves
     * nothing waiting, and no call to the server leaves the phone.
     */
    @Test fun p00_nothingIsShared() {
        launch(); start()
        T.inst.runOnMainSync {
            val day = T.c.tracker.recordedPoints()
            T.c.tracker.loadDemo(day, isDemo = false)
            T.c.uploads.add(app.pistio.core.net.UploadQueue.KIND_QUEUES, "{}", urgent = true)
        }
        check(!T.c.tracker.state.value.demo)
        ski(line("ski"))
        Thread.sleep(12_000) // the watcher looks every 10 s
        val c = T.c
        check(c.tracker.state.value.liveStats.liftTime > 0) { "no lift rides, so this shows nothing" }
        check(c.todayQueues.value.isEmpty() && c.lastQueue.value == null) { "a lift wait was measured" }
        check(c.contributions.all.value.isEmpty()) { "a report was made" }
        check(c.uploads.pending.value == 0) { "an upload waits" }
        check(!T.c.server.hasSession) { "signed in" }
        kotlinx.coroutines.runBlocking {
            check(c.server.latestBuild("apk") == null) { "a call that needs no sign-in got through" }
            check(!runCatching { c.server.postLogs("{}") }.getOrDefault(false)) { "the logs got through" }
        }
    }

    // Pictures

    @Test fun p1_map() {
        launch("day"); start()
        pin(1)
        crewHere(T.c.mapState.value?.first)
        shot("01-friends-on-the-map")
        drawer(1)
        shot("04-my-day-so-far")
    }

    /** Message banners come only while no day is being recorded. */
    @Test fun p1b_messages() {
        launch()
        vm { it.tab.value = Tab.FRIENDS }
        Thread.sleep(2_000)
        fun push(n: Int, from: Person, text: String, group: Boolean) {
            val t = Time.now().toString()
            val data = mapOf("kind" to if (group) "group_message" else "friend_message", "name" to from.name, "id" to "demo-reel-$n", "fromId" to from.id,
                "toId" to if (group) "" else T.c.userId, "code" to "text", "text" to text, "at" to t, "createdAt" to t,
                "title" to if (group) crew else from.name, "body" to if (group) "${from.name}: $text" else text) + if (group) mapOf("groupId" to "demo-group") else emptyMap()
            T.inst.runOnMainSync { T.c.push.received(data) }
            Thread.sleep(1_800)
            // Closed, a banner cuts the message off: its arrow opens it.
            T.device.click((T.device.displayWidth * 0.88).toInt(), (T.device.displayHeight * 0.111).toInt())
            Thread.sleep(700)
        }
        push(1, people[0], says("Let's meet up! I'm on the slope below you 🎿", "Ne vedem? Sunt pe pârtia de sub tine 🎿"), group = false)
        shot("02-message-from-${people[0].name.lowercase()}")
        Thread.sleep(9_000)
        push(2, people[1], says("Last one to $spot buys the drinks 🍻", "Ultimul la $spot dă un ceai 🍵"), group = true)
        shot("03-message-from-the-crew")
    }

    /** Needs `setprop debug.pistio.fakerequests 1`. Only while I'm standing still. */
    @Test fun p2_friendsStartedSkiing() {
        launch("day"); start()
        pin(1)
        val me = at(scene.getString("me"))
        val news = hasText(says("Emma and Jack", "Ioana și Andrei"), substring = true)
        val end = System.currentTimeMillis() + 180_000
        while (!rule.exists(news) && System.currentTimeMillis() < end) { fix(me, 0.0); Thread.sleep(2_000) }
        check(rule.exists(news)) { "no banner" }
        crewHere(T.c.mapState.value?.first)
        Thread.sleep(2_000)
        shot("05-friends-started-skiing")
    }

    private fun card(id: String, name: String, first: String, no: Int, to: String) {
        launch(name); start()
        vm { it.openFriendSheet.value = id }
        rule.waitFor(hasTestTag("take_me_there"), 20_000)
        Thread.sleep(2_500)
        swipe(0.6, 0.15)
        shot(first)
        tapTag("take_me_there")
        directions(no, to)
    }

    @Test fun p3_toEmma() = people[0].name.lowercase().let { card("demo-$it", it, "06-friend-card", 21, it) }

    /** The long way: George is at Rifugio Graffer; in Sinaia, Mihai is down at 1400. Not in Ischgl. */
    @Test fun p0a_toGeorge() { assumeTrue(campiglio || sinaia); people.last().name.lowercase().let { card("demo-$it", it, "51-$it-card", 52, it) } }

    @Test fun p4_chatAndMeetUp() {
        launch(if (sinaia) "meet" else "main"); start() // in Sinaia we meet at Bistro Carp: that way's own camera and crew
        vm { it.tab.value = Tab.FRIENDS }
        Thread.sleep(2_000)
        crewHere(T.c.mapState.value?.first)
        shot("09-friends")
        tapTag("group_row")
        rule.waitFor(hasTestTag("conversation"))
        Thread.sleep(1_000)
        shot("10-crew-chat")
        tapTag("back")
        rule.tapText(app.pistio.core.social.GroupChat.meetUp(T.c.speech()))
        Thread.sleep(1_500)
        shot("11-lets-meet-up")
        planMeetUp()
        shot("12-meeting-points")
        // One of them: everyone's own way, on the map and in steps.
        crewHere(T.c.mapState.value?.first)
        rule.onAllNodes(hasText(says("Everyone there in", "Toți acolo în"), substring = true))[0].performClickSafe()
        Thread.sleep(8_000)
        repeat(2) { swipe(0.4, 0.8) }
        // The map a little to the right: the meeting point is at its edge.
        T.device.let { it.swipe((it.displayWidth * 0.3).toInt(), (it.displayHeight * 0.4).toInt(), (it.displayWidth * 0.6).toInt(), (it.displayHeight * 0.4).toInt(), 40) }
        Thread.sleep(6_000)
        shot("29a-group-directions")
        for (name in people.take(2).map { it.name }) {
            val row = { rule.onAllNodes(hasText(name), useUnmergedTree = true)[0] }
            row().performScrollTo(); row().performClickSafe()
            Thread.sleep(800)
            swipe(0.75, 0.5)
            shot("30-steps-for-${name.lowercase()}")
            row().performScrollTo(); row().performClickSafe()
            Thread.sleep(500)
        }
        val go = hasText(says("Take me there", "Du-mă acolo")) and !hasTestTag("take_me_there") // not the friend card's button, which says the same
        rule.waitFor(go)
        rule.onAllNodes(go)[0].performClickSafe()
        Thread.sleep(2_000)
        closeSheet()
        stop = 1; drawer(0) // back on the map it is half open again
        if (!sinaia) scene = JSONObject(file("scenes.json")).getJSONObject(place!!).getJSONObject("day") // the card needs its room
        crewHere(T.c.mapState.value?.first)
        pin(1)
        shot("31-my-way-to-the-meeting-point")
        rule.onAllNodes(hasText(says("arrive", "ajungi la"), substring = true))[0].performClickSafe()
        rule.waitFor(hasTestTag("route_step"))
        pin(0, 6_000)
        shot("29b-map-and-steps-to-the-meeting-point")
    }

    private fun planMeetUp() {
        rule.tapText(says("Plan meet-up", "Pune la cale o întâlnire"))
        rule.waitUntil(30_000) { rule.has(says("Everyone there in", "Toți acolo în")) }
        repeat(2) { swipe(0.75, 0.25) }
    }

    @Test fun p6_toALift() {
        launch("lift"); start()
        search("24-search")
        shot("25-lift-card")
        tapTag("take_me_top")
        directions(26, "the-lift")
    }

    /** The lift found in the search, and its card. */
    private fun search(picture: String?) {
        tapTag("top_search")
        Thread.sleep(1_500)
        rule.onAllNodes(androidx.compose.ui.test.hasSetTextAction())[0].performTextInput(lift)
        Thread.sleep(2_000)
        picture?.let { shot(it) }
        rule.onAllNodes(hasTestTag("way_row"), useUnmergedTree = true)[0].performClickSafe()
        rule.waitFor(hasTestTag("take_me_top"), 20_000)
        crewHere(T.c.mapState.value?.first)
        Thread.sleep(6_000)
    }

    /** Said out loud, it starts at once: no Go. Not in Ischgl. */
    @Test fun p0b_toFolgarida() {
        assumeTrue(campiglio || sinaia)
        val to = if (sinaia) "bistro-carp" else "folgarida"
        val said = says("Take me to Folgarida", "Du-mă la Bistro Carp")
        launch(if (sinaia) "bistro" else "folgarida"); start()
        pin(if (scene.getString("pin").split("|").size > 2) 2 else 1) // no card yet: more room for the map than with the way
        vm { it.voiceInput.pretendHearing(said) }
        shot("55-saying-take-me-to-$to")
        vm { it.voiceInput.pretendHearing(null); it.navigator.handleVoice(said) }
        crewHere(T.c.mapState.value?.first)
        Thread.sleep(1_500)
        pin(1, 7_000)
        shot("56c-route-to-$to")
        rule.onAllNodes(hasText(says("arrive", "ajungi la"), substring = true))[0].performClickSafe()
        rule.waitFor(hasTestTag("route_step"))
        pin(0)
        shot("56b-map-and-steps-to-$to")
        swipe(0.55, 0.1)
        shot("57-all-steps-to-$to")
        closeSheet()
        pin(1, 5_000)
        crewHere(T.c.mapState.value?.first)
        ski(line("ski"))
        shot("58-on-the-way-to-$to")
    }

    /** The forecast and, at Campiglio, what's open: both real, read on the build Mac (build/reel/real.mjs). */
    @Test fun p8_weather() {
        launch(); start()
        pin(1, 4_000)
        val map = T.c.mapState.value?.first ?: error("no map open")
        val info = T.c.resorts.info.value ?: error("no area open")
        val c = PistioJson.decodeConditions(file("$place-weather.json")) ?: error("not a forecast")
        vm { T.c.weather.showForTest(it.conditionsQuery(info), c) }
        if (campiglio) board()
        crewHere(map)
        Thread.sleep(2_000)
        tapTag("conditions_line")
        Thread.sleep(2_500)
        shot("41-weather")
        T.device.pressBack()
        Thread.sleep(1_000)
        vm { it.resortPage.value = info }
        Thread.sleep(3_000)
        shot("42-resort-weather")
        if (campiglio || sinaia) {
            tapTag("board_list")
            Thread.sleep(1_500)
            shot("44-open-lifts-and-slopes")
            swipe(0.75, 0.3)
            shot("45-open-list")
            tapTag("board_list")
            Thread.sleep(1_000)
        }
        rule.onAllNodes(hasText(says("7 days", "7 zile"), substring = true, ignoreCase = true), useUnmergedTree = true).let { n ->
            n[n.fetchSemanticsNodes().size - 1].performScrollTo()
        }
        swipe(0.75, 0.3)
        shot("43-forecast")
    }

    /** Looking at the resort from home: the route preview (issue 227, with an X in the corner of its cards). */
    @Test fun p9_routePreview() {
        T.ready(name = "Alex", at = T.AWAY)
        T.inst.runOnMainSync { T.c.settings.update { it.copy(language = says("en", "ro")) } }
        scenario = T.launch()
        T.at(T.AWAY)
        rule.waitFor(hasTestTag("away_card"), 30_000)
        val name = if (sinaia) "Sinaia" else if (campiglio) "Campiglio Dolomiti di Brenta" else "Silvretta Arena"
        val area = SkiAreas.catalog(T.ctx).areas.first { it.name.contains(name, ignoreCase = true) }
        vm { it.visit(area) }
        rule.waitUntil(120_000) { T.c.mapState.value?.first?.id == area.id }
        Thread.sleep(8_000)
        if (sinaia) board() // or the way's card says it isn't known what's open
        val map = T.c.mapState.value!!.first
        val to = map.ways.values.first { it.isLift && it.name.orEmpty().contains(lift, ignoreCase = true) }
        vm { it.selectedWay.value = to }
        tapTag("take_me_top")
        rule.waitFor(hasTestTag("preview_ask"), 10_000)
        Thread.sleep(2_000)
        shot("61-preview-question")
        tapTag("preview_choose")
        rule.waitFor(hasTestTag("preview_pin"), 10_000)
        val from = JSONObject(file("scenes.json")).getJSONObject(place!!).getJSONObject("main").getString("me")
        val tip = rule.onNode(hasTestTag("preview_pin")).fetchSemanticsNode().boundsInRoot.bottom
        T.panMap(scenario, at(from), 14.6, tip)
        rule.waitUntil(20_000) { T.c.previews.state.value?.spot == PreviewSpot.READY }
        Thread.sleep(8_000)
        shot("62-preview-start")
        tapTag("preview_directions")
        rule.waitFor(hasTestTag("preview_time"), 40_000)
        check(rule.exists(hasTestTag("preview_close"))) { "still the old card, without the X" }
        Thread.sleep(2_000)
        // The card is taller here and would hide half the flag: both ends of the way above it.
        if (!campiglio && !sinaia) T.panMap(scenario, Coordinate(46.9738, 10.3278), zoom() - 0.3, T.device.displayHeight * 0.325f)
        Thread.sleep(8_000)
        shot("63-preview-route")
        tapTag("preview_show_steps")
        Thread.sleep(3_000)
        shot("64-preview-steps")
    }
}

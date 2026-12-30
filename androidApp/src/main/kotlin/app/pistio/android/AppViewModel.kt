package app.pistio.android

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.pistio.android.data.WaitingInvite
import app.pistio.core.Coordinate
import app.pistio.core.Time
import app.pistio.core.community.ClosedAnswer
import app.pistio.core.community.Contribution
import app.pistio.core.community.ContributionKind
import app.pistio.core.guidance.ActiveRoute
import app.pistio.core.map.MapWay
import app.pistio.core.map.ResortMap
import app.pistio.core.routing.Route
import app.pistio.core.routing.Router
import app.pistio.core.routing.RoutingConditions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class Tab { SKI, FRIENDS, LOGBOOK, EVENTS, MORE }

/** Screen-facing state. Navigation, guidance and voice live in [Navigator] so they outlive the screen. */
class AppViewModel(app: Application) : AndroidViewModel(app) {
    val container = (app as PistioApplication).container
    val settings = container.settings
    val tracker = container.tracker
    val logbook = container.logbook
    val resorts = container.resorts
    val contributions = container.contributions
    val importer = container.importer
    val friends = container.friends
    val account = container.account
    val navigator = container.navigator
    val voiceInput = navigator.voiceInput
    val regroup = container.regroup

    /**
     * Physically there: a day recording, or an area open that I'm at (not away, not exploring). Only then the
     * "do something here" actions show (START, Take me to…, Report, Toilets, Food, Wait for group); everything
     * informational stays while exploring.
     */
    val onLocation: StateFlow<Boolean> = kotlinx.coroutines.flow.combine(
        tracker.state, resorts.current, container.autoResort.away, container.autoResort.browsing,
    ) { rec, map, away, browsing -> rec.isRecording || (map != null && !away && !browsing) }
        .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.Eagerly, false)

    /** Looking at a ski area I'm not at: "Take me there" previews a route from a start picked on the map. */
    val fromAfar: StateFlow<Boolean> = kotlinx.coroutines.flow.combine(onLocation, container.autoResort.browsing) { here, browsing -> browsing || !here }
        .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.Eagerly, true)
    val preview = container.previews.preview

    /**
     * My own GPS puts me at the open ski area: only then can I report there or vote on others' reports. Stricter than
     * [onLocation], which stays true while a day records and I browse another resort.
     */
    fun canReport(): Boolean = tracker.state.value.lastPoint.let {
        app.pistio.core.community.LiveReports.onSite(map, it?.coordinate, it?.time ?: 0.0, Time.now())
    }
    val social = container.social

    /** An invite link opened before signing in, or passed on by Google Play; handled once the Google account is known. */
    private val waitingInvite = WaitingInvite(app, viewModelScope)
    val pendingInvite: StateFlow<String?> = waitingInvite.link

    /** The screen tour asks for the note about what the team can see (StaffAccessNote). */
    val demoStaffAccess = MutableStateFlow(false)
    val tab = MutableStateFlow(Tab.SKI)
    /** "Show on map" from a friend's sheet: the Ski map frames this friend, then clears it. */
    val showFriendOnMap = MutableStateFlow<String?>(null)
    /** A tapped message notification: the Ski tab opens this friend's sheet (their conversation), then clears it. */
    val openFriendSheet = MutableStateFlow<String?>(null)
    /** The group whose chat is open in Friends (full screen, no tabs). */
    val groupChat = MutableStateFlow<String?>(null)

    /** The event open on the Events tab (its address); null: the list. */
    val openEvent = MutableStateFlow<String?>(null)

    /** From a link, a notification or a chat message: that event (null or empty: the list), on its tab. */
    fun showEvent(slug: String?) {
        openEvent.value = slug?.takeIf { it.isNotEmpty() }
        tab.value = Tab.EVENTS
    }

    /** A ski area's page (conditions, forecast, webcams), from Explore, the Conditions panel or a snow notification. */
    val resortPage = MutableStateFlow<app.pistio.core.map.ResortInfo?>(null)
    /** Explore resorts (search, your areas, nearby, popular). */
    val showExplore = MutableStateFlow(false)
    /** Explore opened from the top search pill: its search field focused, keyboard up. */
    val exploreSearchFocus = MutableStateFlow(false)

    /** "Bogdan is also skiing here": the Ski map frames him once his position has come in. */
    fun showFriendSoon(id: String) {
        tab.value = Tab.SKI
        viewModelScope.launch {
            friends.refresh(map)
            kotlinx.coroutines.withTimeoutOrNull(20_000) { friends.friends.first { list -> list.any { it.id == id } } }
            showFriendOnMap.value = id
        }
    }

    /** A fresh-snow or season notification: that area's page (by name, else the catalog area at the spot). */
    fun openResortAt(lat: Double, lon: Double, area: String?) {
        val catalog = app.pistio.android.data.SkiAreas.catalog(getApplication())
        val c = if (lat.isNaN() || lon.isNaN()) null else Coordinate(lat, lon)
        val byName = area?.takeIf { it.isNotBlank() }?.let { n -> catalog.areas.filter { it.name.equals(n, ignoreCase = true) } }.orEmpty()
        val pick = (if (c != null) byName.minByOrNull { catalog.distance(it, c) } else byName.firstOrNull())
            ?: c?.let { catalog.near(it, 15_000.0).minByOrNull { a -> catalog.distance(a, it) } }
        if (pick != null) resortPage.value = pick else showExplore.value = true
    }

    /** The query for an area's conditions: highest and lowest lift stations when its map is open. */
    fun conditionsQuery(info: app.pistio.core.map.ResortInfo): app.pistio.core.conditions.ConditionsAsk =
        app.pistio.core.conditions.ConditionsAsk.of(info, map?.takeIf { resorts.info.value?.id == info.id })

    /** Explore or "Open slope map": a read-only visit. */
    fun visit(info: app.pistio.core.map.ResortInfo) {
        resortPage.value = null; showExplore.value = false; tab.value = Tab.SKI
        container.autoResort.explore(info)
    }

    /** Tapped on a resort page: that slope's or lift's card on the map, or ([way] null) the list of slopes or lifts. */
    data class WantedOnMap(val area: String, val way: String?, val lifts: Boolean, val at: Double = Time.now())

    /** Waits for the area's map to open; the Ski screen then shows it. */
    val wantedOnMap = MutableStateFlow<WantedOnMap?>(null)

    /** From [info]'s page to its map, straight to what was tapped there. */
    fun show(info: app.pistio.core.map.ResortInfo, way: String?, lifts: Boolean = false) {
        if (map?.id == info.id && !container.autoResort.away.value) {
            // Already on the map: the camera goes straight there, and being at the resort stays that (no visit from afar).
            resortPage.value = null; showExplore.value = false; tab.value = Tab.SKI
        } else visit(info)
        wantedOnMap.value = WantedOnMap(info.id, way, lifts)
    }

    /** A pistioapp.com/resorts/… link: that resort's page, or that slope or lift on its map. Without an answer, Explore. False if it isn't one. */
    fun openResort(link: String): Boolean {
        val l = app.pistio.core.map.ResortLinks.parse(link) ?: return false
        viewModelScope.launch {
            val started = Time.now()
            val place = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    val conn = java.net.URL(app.pistio.core.map.ResortLinks.address(l)).openConnection() as java.net.HttpURLConnection
                    conn.connectTimeout = 5_000; conn.readTimeout = 8_000
                    conn.setRequestProperty("User-Agent", app.pistio.android.data.ResortRepository.USER_AGENT)
                    if (conn.responseCode == 200) app.pistio.core.map.ResortLinks.place(l, conn.inputStream.bufferedReader().use { it.readText() }) else null
                }.getOrNull()
            }
            val info = place?.let { app.pistio.core.map.ResortLinks.area(it.area, app.pistio.android.data.SkiAreas.catalog(getApplication())) }
            Diag.log("explore", "resort_link", mapOf("resort" to l.resort, "way" to (place?.way ?: ""), "result" to if (place == null) "no_answer" else if (info == null) "unknown_area" else "opened",
                "wait_ms" to ((Time.now() - started) * 1000).toInt()), if (info == null) "warn" else "info")
            val way = place?.way
            if (info == null) showExplore.value = true else if (way != null) show(info, way) else resortPage.value = info
        }
        return true
    }

    /** The slope, lift or hut whose details are open on the Ski tab. */
    val selectedWay = MutableStateFlow<MapWay?>(null)
    val selectedPoi = MutableStateFlow<app.pistio.core.map.PointOfInterest?>(null)

    val mapState: StateFlow<Pair<ResortMap, Router>?> = container.mapState
    val map: ResortMap? get() = mapState.value?.first
    val router: Router? get() = mapState.value?.second
    val activeRoute: StateFlow<ActiveRoute?> = navigator.active
    val userId: String get() = container.userId

    init {
        viewModelScope.launch { selectedWay.collect { w -> if (w != null) Diag.log("ui", "way_opened", mapOf("way" to w.id, "lift" to w.isLift)) } }
        tracker.resumeIfNeeded()
        // The ski area opens from where you are (AutoResort), never from last time.
        viewModelScope.launch { mapState.collect { friends.refresh(it?.first) } }
        viewModelScope.launch { fromAfar.collect { preview.atResort(!it) } }
        viewModelScope.launch {
            kotlinx.coroutines.flow.combine(account.account, pendingInvite) { a, link -> a to link }.collect { (a, link) ->
                if (a != null) container.connectServer(null)  // a sign-in that just happened carries an ID token
                if (a != null && link != null) {
                    waitingInvite.set(null)
                    if (social.open(link, userId, container.speech().lang)) tab.value = Tab.FRIENDS
                }
            }
        }
    }

    /** A pistioapp.com/i/… (or old pistio-coolify.bogdanripa.com/i/…) or pistio://invite/… link was opened. Returns false if it isn't an invite. */
    fun openInvite(link: String): Boolean {
        if (app.pistio.core.social.Invites.parse(link) == null) return false
        waitingInvite.set(link)
        return true
    }

    fun conditions(): RoutingConditions = container.conditions()

    fun navigateTo(way: MapWay, end: app.pistio.core.routing.WayEnd) {
        if (!fromAfar.value) { navigator.navigateTo(way, end); return }
        val ends = app.pistio.core.routing.WayEnds
        preview.open(ends.coordinate(way, end), { ends.name(way, end, it) }, way.id, null, placeKnown)
    }

    /** There's a fix, or a place we knew them at: then "you're not at this resort" is a fact. */
    private val placeKnown get() = tracker.state.value.lastPoint != null || container.autoResort.lastHere() != null

    /** They arrived while planning, and asked for the real way there: from where they are, by today's closures. */
    fun navigateFromPreview() {
        val p = preview.navigate() ?: return
        navigator.navigateTo(p.destination, p.destinationName(container.speech()), overview = true)
    }

    fun follow(route: Route?, title: String) = navigator.follow(route, title)

    /** Starts waiting for the group here and says the opening summary. */
    fun waitForGroup() = navigator.reply(regroup.start())

    fun selectResort(info: app.pistio.core.map.ResortInfo, refresh: Boolean = false) {
        container.autoResort.pickedByHand()
        resorts.select(info, refresh) { loaded -> settings.update { it.copy(lastResortId = loaded.id) } }
    }

    /** "Nearest WC" / "Food" buttons: same as asking by voice. */
    fun findNearby(need: app.pistio.core.routing.Need) = navigator.reply(navigator.findNearby(need))

    fun navigateTo(poi: app.pistio.core.map.PointOfInterest) {
        val name = container.speech().poiName(poi, map)
        if (fromAfar.value) preview.open(poi.coordinate, { it.poiName(poi, map) }, null, poi.id, placeKnown)
        else navigator.navigateTo(poi.coordinate, name, overview = true)
    }
    fun startRoute() = navigator.start()

    /** "The toilets here are at slope level / down the stairs / there are none" (null level: none). */
    fun reportToilets(poi: app.pistio.core.map.PointOfInterest, level: app.pistio.core.map.ToiletLevel?) {
        val map = map ?: return
        contributions.submit(Contribution.toilets(poi, level, map.id, userId, Time.now()))
    }

    /** What a one-tap report did: [sent], what it was pinned to, or why nothing was sent ([problem]). */
    data class ReportResult(val sent: Boolean, val way: MapWay?, val problem: String?)

    /**
     * One-tap live report ("crowded", "accident", …) where I am, about [way] (the lift or slope I'm on, or the one
     * picked instead; null: just the spot).
     * Never silent: no ski area or position yet, or the same report twice in ten minutes, comes back as [ReportResult.problem].
     */
    fun report(kind: ContributionKind, way: MapWay?): ReportResult {
        val sp = container.speech()
        val map = map ?: run {
            Diag.log("report", "no_area", mapOf("kind" to kind.name), "warn")
            return ReportResult(false, null, sp.texts.reportsWorkOnceYoureAt)
        }
        val p = tracker.state.value.lastPoint ?: run {
            Diag.log("report", "no_position", mapOf("kind" to kind.name), "warn")
            return ReportResult(false, null, sp.texts.waitingForYourPositionTry)
        }
        if (!canReport()) {
            Diag.log("report", "not_on_site", mapOf("kind" to kind.name), "warn")
            return ReportResult(false, null, sp.texts.youCanReportOnceYoure)
        }
        val now = Time.now()
        if (app.pistio.core.community.LiveReports.mine(contributions.all.value, userId, map.id, way?.id, kind, now) != null) {
            Diag.log("report", "duplicate", mapOf("kind" to kind.name, "way" to way?.id))
            return ReportResult(false, way, sp.texts.alreadyReportedThanks)
        }
        contributions.submit(Contribution.create(kind, map.id, way?.id, p.coordinate, "", userId, now, p.horizontalAccuracy))
        Diag.log("report", "saved", mapOf("kind" to kind.name, "way" to way?.id))
        return ReportResult(true, way, null)
    }

    /** "Closed for good?" about [way], from anywhere. It goes to the server at once if it can, else with the next round. */
    fun closedForGood(way: MapWay, answer: ClosedAnswer) {
        val map = map ?: return
        // One I added myself is only on my map: it goes by taking it back, and nobody else has it to vote on.
        app.pistio.core.community.MapFixes.added(way, contributions.all.value)?.let {
            if (answer == ClosedAnswer.CLOSED) undoFix(it)
            return
        }
        contributions.closedForGood(way, answer, map, userId)
        Diag.log("report", "closed_for_good", mapOf("answer" to answer.name, "way" to way.id))
        container.sendReports()
    }

    /** [way] doesn't start at [spot] (the end of [from]): my routes don't send me onto it there, and the team hears. */
    fun notHere(way: MapWay, spot: Coordinate, from: MapWay?) {
        val map = map ?: return
        contributions.submit(app.pistio.core.community.MapFixes.notHere(way, spot, from, map.id, userId, Time.now()))
        Diag.log("map_fix", "not_here", mapOf("way" to way.id, "from" to from?.id))
    }

    /** The same about a line of the route's steps: the way there is planned again without it. */
    fun notHere(leg: app.pistio.core.routing.ItineraryLeg, route: Route) {
        val map = map ?: return
        val c = app.pistio.core.community.MapFixes.notHere(leg, route, map, userId, Time.now()) ?: return
        contributions.submit(c)
        Diag.log("map_fix", "not_here", mapOf("way" to c.wayId, "from" to "route"))
    }

    /** A slope or lift the map doesn't have. [start] null: they aren't there and said where in words. */
    fun addMissing(m: app.pistio.core.community.MissingWay, start: Coordinate?) {
        val map = map ?: return
        val at = start ?: map.boundingBox?.center ?: return
        contributions.submit(app.pistio.core.community.MapFixes.missing(m.copy(placed = start != null), at, map.id, userId, Time.now()))
        Diag.log("map_fix", "missing", mapOf("lift" to m.lift, "placed" to (start != null), "named" to m.label.isNotEmpty()))
    }

    /** A restaurant, bar or toilets the map doesn't have, right where I'm standing. */
    fun addPlace(m: app.pistio.core.community.MissingPlace, at: Coordinate) {
        val map = map ?: return
        contributions.submit(app.pistio.core.community.MapPlaces.missing(m, at, map.id, userId, Time.now()))
        Diag.log("map_fix", "place", mapOf("kind" to m.kind.name, "named" to m.name.isNotBlank(), "toilets" to m.toilets?.name))
    }

    /** Undo of [notHere], [addMissing] or [addPlace]. [replan]: said next to a route, which may go that way again. */
    fun undoFix(c: Contribution, replan: Boolean = false) {
        if (replan) navigator.replanOnNextMap()
        contributions.remove(c)
        container.problems.takeBack(c, container.client)
        Diag.log("map_fix", "undo", mapOf("kind" to c.kind.name, "way" to c.wayId))
    }

    fun submit(kind: ContributionKind, way: MapWay?, value: String) {
        val map = map ?: return
        val p = tracker.state.value.lastPoint
        val at: Coordinate = p?.coordinate ?: way?.geometry?.first() ?: map.boundingBox?.center ?: return
        contributions.submit(Contribution.create(kind, map.id, way?.id, at, value, userId, Time.now(), p?.horizontalAccuracy))
    }
}

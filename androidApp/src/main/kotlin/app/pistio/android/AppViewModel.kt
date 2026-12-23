package app.pistio.android

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.pistio.core.Coordinate
import app.pistio.core.Time
import app.pistio.core.community.Contribution
import app.pistio.core.community.ContributionKind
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

enum class Tab { SKI, FRIENDS, LOGBOOK, MORE }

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

    /**
     * My own GPS puts me at the open ski area: only then can I report there or vote on others' reports. Stricter than
     * [onLocation], which stays true while a day records and I browse another resort.
     */
    fun canReport(): Boolean = tracker.state.value.lastPoint.let {
        app.pistio.core.community.LiveReports.onSite(map, it?.coordinate, it?.time ?: 0.0, Time.now())
    }
    val social = container.social

    /** An invite link opened before signing in; handled once the Google account is known. */
    private val pendingInvite = MutableStateFlow<String?>(null)

    val tab = MutableStateFlow(Tab.SKI)
    /** "Show on map" from a friend's sheet: the Ski map frames this friend, then clears it. */
    val showFriendOnMap = MutableStateFlow<String?>(null)
    /** A tapped message notification: the Ski tab opens this friend's sheet (their conversation), then clears it. */
    val openFriendSheet = MutableStateFlow<String?>(null)
    /** The group whose chat is open in Friends (full screen, no tabs). */
    val groupChat = MutableStateFlow<String?>(null)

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

    /** The slope, lift or hut whose details are open on the Ski tab. */
    val selectedWay = MutableStateFlow<MapWay?>(null)
    val selectedPoi = MutableStateFlow<app.pistio.core.map.PointOfInterest?>(null)

    val mapState: StateFlow<Pair<ResortMap, Router>?> = container.mapState
    val map: ResortMap? get() = mapState.value?.first
    val router: Router? get() = mapState.value?.second
    val activeRoute: StateFlow<ActiveRoute?> = navigator.active
    val userId: String get() = container.userId

    init {
        tracker.resumeIfNeeded()
        // The ski area opens from where you are (AutoResort), never from last time.
        viewModelScope.launch { mapState.collect { friends.refresh(it?.first) } }
        viewModelScope.launch {
            kotlinx.coroutines.flow.combine(account.account, pendingInvite) { a, link -> a to link }.collect { (a, link) ->
                if (a != null) container.connectServer(null)  // a sign-in that just happened carries an ID token
                if (a != null && link != null) {
                    pendingInvite.value = null
                    if (social.open(link, userId, container.speech().lang)) tab.value = Tab.FRIENDS
                }
            }
        }
    }

    /** A pistioapp.com/i/… (or old pistio-coolify.bogdanripa.com/i/…) or pistio://invite/… link was opened. Returns false if it isn't an invite. */
    fun openInvite(link: String): Boolean {
        if (app.pistio.core.social.Invites.parse(link) == null) return false
        pendingInvite.value = link
        return true
    }

    fun conditions(): RoutingConditions = container.conditions()

    fun navigateTo(way: MapWay, end: app.pistio.core.routing.WayEnd) = navigator.navigateTo(way, end)

    fun follow(route: Route?, title: String) = navigator.follow(route, title)

    /** Starts waiting for the group here and says the opening summary. */
    fun waitForGroup() = navigator.reply(regroup.start())

    fun selectResort(info: app.pistio.core.map.ResortInfo, refresh: Boolean = false) {
        container.autoResort.pickedByHand()
        resorts.select(info, refresh) { loaded -> settings.update { it.copy(lastResortId = loaded.id) } }
    }

    /** "Nearest WC" / "Food" buttons: same as asking by voice. */
    fun findNearby(need: app.pistio.core.routing.Need) = navigator.reply(navigator.findNearby(need, list = true))

    fun navigateTo(poi: app.pistio.core.map.PointOfInterest) = navigator.navigateTo(poi.coordinate, container.speech().poiName(poi, map), overview = true)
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

    enum class ClosedAnswer { CLOSED, RUNS, UNDO }

    /** "Closed for good?" about [way], from anywhere. It goes to the server at once if it can, else with the next round. */
    fun closedForGood(way: MapWay, answer: ClosedAnswer) {
        val map = map ?: return
        val now = Time.now()
        val said = app.pistio.core.community.ClosedForGood.about(way, contributions.forResort(map.id))
        when (answer) {
            ClosedAnswer.CLOSED -> if (said != null) contributions.confirm(said.id, userId)
                else contributions.submit(app.pistio.core.community.ClosedForGood.report(way, map.id, userId, now))
            ClosedAnswer.RUNS -> said?.let { contributions.dispute(it.id, userId) }
            ClosedAnswer.UNDO -> said?.let { contributions.withdraw(it.id, userId) }
        }
        Diag.log("report", "closed_for_good", mapOf("answer" to answer.name, "way" to way.id))
        container.sendReports()
    }

    fun submit(kind: ContributionKind, way: MapWay?, value: String) {
        val map = map ?: return
        val p = tracker.state.value.lastPoint
        val at: Coordinate = p?.coordinate ?: way?.geometry?.first() ?: map.boundingBox?.center ?: return
        contributions.submit(Contribution.create(kind, map.id, way?.id, at, value, userId, Time.now(), p?.horizontalAccuracy))
    }
}

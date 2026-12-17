package app.pistio.android

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.pistio.core.Coordinate
import app.pistio.core.Time
import app.pistio.core.TrackPoint
import app.pistio.core.community.Contribution
import app.pistio.core.community.ContributionKind
import app.pistio.core.community.applying
import app.pistio.core.map.MapWay
import app.pistio.core.map.ResortMap
import app.pistio.core.routing.Route
import app.pistio.core.routing.RouteProgress
import app.pistio.core.routing.Router
import app.pistio.core.routing.RoutingConditions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ActiveRoute(val route: Route, val title: String, val state: RouteProgress.State = RouteProgress.State.ON_ROUTE)

enum class Tab { TODAY, MEET_UP, LOGBOOK, CONTRIBUTE }

class AppViewModel(app: Application) : AndroidViewModel(app) {
    val container = (app as PistioApplication).container
    val settings = container.settings
    val tracker = container.tracker
    val logbook = container.logbook
    val resorts = container.resorts
    val contributions = container.contributions
    val importer = container.importer
    val friends = container.friends

    val tab = MutableStateFlow(Tab.TODAY)

    /** Resort map with verified community corrections applied, plus its router. */
    val mapState: StateFlow<Pair<ResortMap, Router>?> =
        combine(resorts.current, contributions.all) { base, all ->
            base?.let {
                val m = it.applying(all.filter { c -> c.resortId == it.id }, Time.now())
                m to Router(m)
            }
        }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val map: ResortMap? get() = mapState.value?.first
    val router: Router? get() = mapState.value?.second

    private val _activeRoute = MutableStateFlow<ActiveRoute?>(null)
    val activeRoute: StateFlow<ActiveRoute?> = _activeRoute.asStateFlow()
    private var progress: RouteProgress? = null

    private val onFix: (TrackPoint) -> Unit = { handleFix(it) }

    init {
        tracker.listeners += onFix
        tracker.resumeIfNeeded()
        resorts.openLast(settings.current.lastResortId)
        viewModelScope.launch { mapState.collect { friends.refresh(it?.first) } }
    }

    override fun onCleared() {
        tracker.listeners -= onFix
    }

    /** Routing conditions with fresh community reports for the current resort. */
    fun conditions(): RoutingConditions =
        RoutingConditions(Time.now(), liftsCloseAt = settings.current.liftsCloseToday())
            .applying(contributions.forResort(map?.id))

    fun navigateTo(way: MapWay) {
        val map = map ?: return
        val router = router ?: return
        val me = tracker.state.value.lastPoint?.coordinate ?: return
        // A lift is joined at its bottom station, a slope at its start.
        val node = map.nearestNode(way.geometry.first()) ?: return
        follow(router.route(me, node, settings.current.ability.profile, conditions()), way.displayName)
    }

    fun follow(route: Route?, title: String) {
        progress = route?.let { RouteProgress(it) }
        _activeRoute.value = route?.let { ActiveRoute(it, title) }
    }

    fun selectResort(info: app.pistio.core.map.ResortInfo, refresh: Boolean = false) =
        resorts.select(info, refresh) { loaded -> settings.update { it.copy(lastResortId = loaded.id) } }

    fun submit(kind: ContributionKind, way: MapWay?, value: String) {
        val map = map ?: return
        val p = tracker.state.value.lastPoint
        val at: Coordinate = p?.coordinate ?: way?.geometry?.first() ?: map.boundingBox?.center ?: return
        contributions.submit(Contribution.create(kind, map.id, way?.id, at, value, settings.userId, Time.now(), p?.horizontalAccuracy))
    }

    private fun handleFix(point: TrackPoint) {
        if (settings.current.shareLiveLocation) friends.publish(point, tracker.state.value.activity)
        val p = progress ?: return
        val current = _activeRoute.value ?: return
        when (p.update(point.coordinate)) {
            RouteProgress.State.ARRIVED -> {
                progress = null
                _activeRoute.value = current.copy(state = RouteProgress.State.ARRIVED)
            }
            RouteProgress.State.OFF_ROUTE -> {
                // Reroute from where the skier is to the same destination.
                val r = router?.route(point.coordinate, current.route.destinationNode, settings.current.ability.profile, conditions())
                if (r != null) follow(r, current.title)
                else _activeRoute.value = current.copy(state = RouteProgress.State.OFF_ROUTE)
            }
            RouteProgress.State.ON_ROUTE -> {}
        }
    }
}

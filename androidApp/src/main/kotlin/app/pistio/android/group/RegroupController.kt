package app.pistio.android.group

import app.pistio.android.Navigator
import app.pistio.android.data.LiveLocationService
import app.pistio.android.data.LocationTracker
import app.pistio.core.Coordinate
import app.pistio.core.Time
import app.pistio.core.group.DemoGroup
import app.pistio.core.group.FriendFix
import app.pistio.core.group.Regroup
import app.pistio.core.group.RegroupSummary
import app.pistio.core.i18n.Speech
import app.pistio.core.map.ResortMap
import app.pistio.core.map.WayType
import app.pistio.core.routing.Router
import app.pistio.core.routing.RoutingConditions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * "Waiting for the group": started by whoever gets to the bottom first. Every few seconds it checks
 * everyone's shared position against the way they should come, and speaks only when something
 * changes (someone arrives, takes a different way, stops for long, goes silent). Ends by itself a
 * little after everyone is together.
 */
class RegroupController(
    private val scope: CoroutineScope,
    private val tracker: LocationTracker,
    private val friends: LiveLocationService,
    private val mapState: StateFlow<Pair<ResortMap, Router>?>,
    private val conditions: () -> RoutingConditions,
    private val navigator: Navigator,
    private val speech: () -> Speech,
) {
    private val _summary = MutableStateFlow<RegroupSummary?>(null)
    val summary: StateFlow<RegroupSummary?> = _summary.asStateFlow()

    private var regroup: Regroup? = null
    private var demo: DemoGroup? = null
    private var job: Job? = null

    val isActive: Boolean get() = regroup != null

    init {
        navigator.groupStatus = { status() }
    }

    /** Starts waiting here. Returns the opening summary, or why it can't start. */
    fun start(): String {
        val s = speech()
        val (map, router) = mapState.value ?: return s.t("That works once you're at a ski area.", "Merge când sunteți într-o zonă de schi.")
        val me = tracker.state.value.lastPoint?.coordinate ?: return s.t("I don't know where you are yet. Wait for GPS.", "Încă nu știu unde sunteți. Așteptați semnalul GPS.")
        stop()
        val now = Time.now()
        val r = Regroup(router, me, placeName(map, me, s), now, s)
        regroup = r
        demo = if (friends.isDemo) DemoGroup(router, me, now, conditions()) else null
        tracker.setRegrouping(true)
        val first = tick() ?: return s.t("Nobody is sharing their location with you.", "Niciun prieten nu își partajează locația cu tine.")
        job = scope.launch {
            var togetherSince: Double? = null
            while (isActive && regroup != null) {
                delay(TICK_MS)
                val s = tick() ?: break
                for (n in s.news) navigator.announce(n, important = true)
                if (s.everyoneHere) {
                    val since = togetherSince ?: Time.now().also { togetherSince = it }
                    if (Time.now() - since > 120) { stop(); break }
                } else togetherSince = null
            }
        }
        return s.t("Waiting for the group at ${r.meetingName}. ", "Așteptăm grupul la ${r.meetingName}. ") + first.spoken
    }

    fun stop() {
        job?.cancel()
        job = null
        regroup = null
        demo = null
        _summary.value = null
        tracker.setRegrouping(false)
    }

    /** "Where is everyone?" — starts waiting if not yet, otherwise reports. */
    fun status(): String = _summary.value?.let { tick()?.spoken ?: it.spoken } ?: start()

    private fun tick(): RegroupSummary? {
        val r = regroup ?: return null
        val now = Time.now()
        val fixes = demo?.fixes(now) ?: friends.friends.value.map {
            FriendFix(it.id, it.name, it.position, it.ability.profile, it.updatedAt, it.battery, it.sharingPaused)
        }
        if (fixes.isEmpty()) return null
        return r.update(fixes, now, conditions()).also { _summary.value = it }
    }

    private fun placeName(map: ResortMap, p: Coordinate, s: Speech): String {
        map.pointsOfInterest.filter { it.coordinate.distanceTo(p) < 80 }.minByOrNull { it.coordinate.distanceTo(p) }
            ?.let { return it.displayName }
        map.ways.values.filter { it.type == WayType.LIFT && it.geometry.first().distanceTo(p) < 100 }
            .minByOrNull { it.geometry.first().distanceTo(p) }
            ?.let { return s.t("the bottom of ${s.nickname(it) ?: s.shortName(it)}", "baza ${s.nickname(it) ?: s.officialName(it)}") }
        return s.t("your position", "poziția dumneavoastră")
    }

    private companion object {
        const val TICK_MS = 10_000L
    }
}

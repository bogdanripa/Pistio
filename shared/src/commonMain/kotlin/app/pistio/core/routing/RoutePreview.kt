package app.pistio.core.routing

import app.pistio.core.Coordinate
import app.pistio.core.i18n.Speech
import app.pistio.core.map.MapWay
import app.pistio.core.map.PointOfInterest
import app.pistio.core.map.ResortMap
import kotlin.math.roundToInt

/** Where a preview is: the question, choosing the start under the pin, the route. */
enum class PreviewStep { ASK, PICK, SHOW }

/** The spot under the pin: not chosen yet, the map still moves, too far from the slopes, or good to start from. */
enum class PreviewSpot { NONE, MOVING, TOO_FAR, READY }

/** Why there's no route to show. */
enum class PreviewProblem(val key: String) {
    SAME_PLACE("same_place"),
    /** There would be a way if what's closed for now were open. */
    CLOSED_NOW("closed_now"),
    NO_WAY("no_way"),
    NO_MAP("no_map"),
    FAILED("failed"),
}

/** The start under the pin, with what's next to it by name (in the language of the moment). */
data class PreviewStart(val at: Coordinate, val name: ((Speech) -> String)?, val walk: Double, internal val moved: Double)

data class PreviewState(
    val step: PreviewStep,
    val areaId: String,
    val destination: Coordinate,
    private val name: (Speech) -> String,
    /** The slope or lift, or else the place, whose card the preview was opened from. */
    val wayId: String?,
    val poiId: String?,
    /** We know where they are, and it's not here. */
    val awayForSure: Boolean,
    val ignoreClosed: Boolean = true,
    val spot: PreviewSpot = PreviewSpot.NONE,
    /** Under the pin, not confirmed. */
    val proposal: PreviewStart? = null,
    /** Confirmed: the route starts here. */
    val start: PreviewStart? = null,
    val working: Boolean = false,
    val routes: List<Route> = emptyList(),
    /** Which of [routes] is on the map. */
    val chosen: Int = 0,
    val problem: PreviewProblem? = null,
    /** What's closed for now, whether or not the route may use it. */
    internal val closed: Set<String> = emptySet(),
    /** Slopes and lifts closed for now on [route], each once however many pieces it's in. */
    val usedClosed: Int = 0,
    /** No connection, or nobody says what's open now. */
    val offline: Boolean = false,
    val liveUnknown: Boolean = false,
    /** They're at the resort now: the real way there can start. */
    val arrived: Boolean = false,
) {
    val route: Route? get() = routes.getOrNull(chosen)
    /** Where the pin starts: the last choice, else the destination. */
    val pickAt: Coordinate get() = start?.at ?: destination

    /** Whether [leg] goes over something that's closed for now. */
    fun isClosed(leg: ItineraryLeg): Boolean = leg.steps.any { it.wayId in closed }

    /** Everything that has to be in view with the route. */
    val frame: List<Coordinate> get() = listOfNotNull(start?.at, destination) + route?.geometry.orEmpty()

    fun destinationName(sp: Speech): String = name(sp)
    fun title(sp: Speech): String = sp.texts.previewRouteTo(name(sp))
    fun intro(sp: Speech): String = if (awayForSure) sp.texts.previewNotHere else sp.texts.previewIntro

    /** Above the map while choosing. */
    fun hint(sp: Speech): String = if (spot == PreviewSpot.TOO_FAR) sp.texts.previewTooFar else sp.texts.previewMoveMap

    /** "Near Chalet Kaya", "Near Chairlift Fortini · 600 m on foot"; what to do while there's no start. */
    fun startLine(sp: Speech): String = when (spot) {
        PreviewSpot.READY -> line(proposal, sp)
        PreviewSpot.MOVING -> sp.texts.previewLooking
        PreviewSpot.TOO_FAR -> sp.texts.previewNoStart
        PreviewSpot.NONE -> sp.texts.previewPickStart
    }

    /** The confirmed start, the same way. */
    fun fromLine(sp: Speech): String = line(start, sp)

    private fun line(s: PreviewStart?, sp: Speech): String {
        if (s == null) return sp.texts.previewPickStart
        val near = s.name?.let { sp.texts.previewNear(it(sp)) } ?: sp.texts.previewSpotOnMap
        return if (s.walk < 1) near else sp.texts.previewOnFoot(near, if (s.walk >= 1000) sp.km(s.walk) else metres(s.walk))
    }

    /** "This preview uses 2 temporarily closed lifts or slopes." */
    fun closedWarning(sp: Speech): String? = if (usedClosed == 0) null else sp.texts.previewUsesClosed(usedClosed)

    /** What isn't known about today; null when all is. */
    fun liveNote(sp: Speech): String? = when {
        offline -> sp.texts.previewOffline
        liveUnknown -> sp.texts.previewLiveUnknown
        else -> null
    }

    fun problemLine(sp: Speech): String? = when (problem) {
        null -> null
        PreviewProblem.SAME_PLACE -> sp.texts.previewSamePlace
        PreviewProblem.CLOSED_NOW -> sp.texts.previewClosedNow
        PreviewProblem.NO_WAY -> sp.texts.previewNoWay
        PreviewProblem.NO_MAP -> sp.texts.previewNoMap
        PreviewProblem.FAILED -> sp.texts.previewFailed
    }

    private fun metres(m: Double) = if (m >= 1000) "${(m / 100).roundToInt() / 10.0} km" else "${(m / 10).roundToInt() * 10} m"
}

/** What [RoutePreview] needs from the phone. Called on the main thread, except [work]'s job. */
interface RoutePreviewPhone {
    val now: Double
    val map: ResortMap?
    val router: Router?
    val profile: SkierProfile
    val conditions: RoutingConditions
    val online: Boolean
    /** Runs [job] off the main thread, then gives [answer] what it returned on the main thread. */
    fun work(job: () -> Any?, answer: (Any?) -> Unit)
    fun log(event: String, data: Map<String, Any?>, level: String)
    /** [RoutePreview.state] is new. */
    fun changed()
}

/**
 * "How would I get from the hotel to that restaurant?", asked from home (issue 227): the destination, a start picked on the
 * map, the route between them, with or without what's closed for now.
 *
 * It has nothing to do with guidance: it never starts one, records nothing, and its choice about closures stays in here.
 */
class RoutePreview(private val phone: RoutePreviewPhone) {
    var state: PreviewState? = null
        private set
    /** Every change that makes an answer still being worked out useless. */
    private var asked = 0
    private var moves = 0
    private var tooFar = 0
    private var retried = false

    private fun set(s: PreviewState?) { state = s; phone.changed() }

    /** "Take me there" on a card of a resort they aren't at. [placeKnown]: we know where they are. */
    fun open(destination: Coordinate, name: (Speech) -> String, wayId: String?, poiId: String?, placeKnown: Boolean) {
        val map = phone.map ?: return
        if (state != null) leave("other_destination")
        asked++; moves = 0; tooFar = 0
        set(PreviewState(PreviewStep.ASK, map.id, destination, name, wayId, poiId, placeKnown))
        phone.log("open", mapOf("from" to if (wayId != null) "way" else "place", "place_known" to placeKnown, "online" to phone.online), "info")
    }

    /** The question's switch, and the one under the route: there it plans again between the same two ends. */
    fun ignoreClosed(on: Boolean) = turn(on, "switch")

    private fun turn(on: Boolean, reason: String) {
        val s = state ?: return
        if (s.ignoreClosed == on) return
        phone.log("closures", mapOf("ignore" to on, "step" to s.step.name.lowercase(), "from" to reason), "info")
        set(s.copy(ignoreClosed = on))
        if (s.step == PreviewStep.SHOW) plan(reason)
    }

    /** "Choose starting point". */
    fun choose() {
        val s = state?.takeIf { it.step == PreviewStep.ASK } ?: return
        phone.log("ask", mapOf("choice" to "pick", "ignore" to s.ignoreClosed), "info")
        pick(s)
    }

    /** "Change start": the pin on the last choice. */
    fun changeStart() {
        val s = state?.takeIf { it.step == PreviewStep.SHOW } ?: return
        if (s.problem != null) phone.log("recover", mapOf("action" to "change_start", "problem" to s.problem.key), "info")
        pick(s)
    }

    private fun pick(s: PreviewState) {
        asked++; moves = 0; tooFar = 0
        set(s.copy(step = PreviewStep.PICK, working = false, proposal = s.start, spot = if (s.start != null) PreviewSpot.READY else PreviewSpot.NONE))
    }

    /** The map moves under the pin. */
    fun moving() {
        val s = state?.takeIf { it.step == PreviewStep.PICK } ?: return
        asked++
        if (s.spot != PreviewSpot.MOVING) set(s.copy(spot = PreviewSpot.MOVING))
    }

    /** The map came to rest with [at] under the pin. */
    fun settled(at: Coordinate) {
        val s = state?.takeIf { it.step == PreviewStep.PICK } ?: return
        val token = ++asked
        // The picker's own opening move lands on the last choice, or on the destination: no news.
        if (at.distanceTo(s.pickAt) <= LANDED) {
            set(s.copy(proposal = s.start, spot = if (s.start != null) PreviewSpot.READY else PreviewSpot.NONE))
            return
        }
        moves++
        val router = phone.router
        if (router == null) { set(s.copy(proposal = null, spot = PreviewSpot.TOO_FAR)); return }
        phone.work({ guarded { router.pickedStart(at)?.let { PreviewStart(it.at, nameOf(it, at, router.map), it.walk, it.moved) } } }) { found ->
            val now = state?.takeIf { it.step == PreviewStep.PICK }
            if (token != asked || now == null) return@work
            val start = found as? PreviewStart
            if (start == null) tooFar++
            set(when {
                start == null -> now.copy(proposal = null, spot = PreviewSpot.TOO_FAR)
                start.at.distanceTo(now.destination) <= SAME -> now.copy(proposal = null, spot = PreviewSpot.NONE)
                else -> now.copy(proposal = start, spot = PreviewSpot.READY)
            })
        }
    }

    /** "Get directions": from the start on the screen, and nothing else. */
    fun confirm() {
        val s = state?.takeIf { it.step == PreviewStep.PICK && it.spot == PreviewSpot.READY } ?: return
        val start = s.proposal ?: return
        phone.log("pick", mapOf("choice" to "confirm", "moves" to moves, "too_far" to tooFar,
            "snap" to if (start.walk > 0) "walk" else "slope", "moved" to metres(start.moved), "walk" to metres(start.walk)), "info")
        set(s.copy(step = PreviewStep.SHOW, start = start, routes = emptyList(), chosen = 0, problem = null, usedClosed = 0))
        plan("confirm")
    }

    /** Back, from any step: to the one before it. From the question it leaves ([cancel]). */
    fun back() {
        val s = state ?: return
        when (s.step) {
            PreviewStep.ASK -> cancel()
            PreviewStep.SHOW -> done()
            PreviewStep.PICK -> {
                phone.log("pick", mapOf("choice" to "back", "moves" to moves, "too_far" to tooFar), "info")
                asked++
                val before = s.copy(proposal = null, spot = PreviewSpot.NONE)
                if (s.start == null) set(before.copy(step = PreviewStep.ASK))
                else {
                    set(before.copy(step = PreviewStep.SHOW))
                    plan("back") // the map may have changed meanwhile, or the way was still being worked out
                }
            }
        }
    }

    fun cancel() {
        val s = state ?: return
        if (s.step == PreviewStep.ASK) phone.log("ask", mapOf("choice" to "cancel", "ignore" to s.ignoreClosed), "info")
        leave("cancel")
    }

    fun done() = leave("done")

    /** "Try again", after something went wrong here. */
    fun retry() {
        val s = state?.takeIf { it.step == PreviewStep.SHOW && it.problem != null } ?: return
        phone.log("recover", mapOf("action" to "retry", "problem" to s.problem!!.key), "info")
        plan("retry")
    }

    /** Offered when only what's closed for now is in the way: the skier turns the switch, never the app. */
    fun useClosed() {
        val s = state?.takeIf { it.step == PreviewStep.SHOW } ?: return
        phone.log("recover", mapOf("action" to "ignore_closures", "problem" to s.problem?.key), "info")
        turn(true, "recover")
    }

    /** Another of the ways there. */
    fun choose(way: Int) {
        val s = state?.takeIf { it.step == PreviewStep.SHOW && way in it.routes.indices && way != it.chosen } ?: return
        phone.log("other_way", mapOf("ways" to s.routes.size), "info")
        set(s.copy(chosen = way, usedClosed = used(s.routes[way], s.closed)))
    }

    /** The map, what's closed or the skier's settings changed. Another resort ends the preview. */
    fun refresh() {
        val s = state ?: return
        if (phone.map?.id != s.areaId) leave("resort_changed")
        else if (s.step == PreviewStep.SHOW) plan("refresh")
    }

    /** Whether they're at the resort. Nothing starts by itself: it only offers the real way there. */
    fun atResort(here: Boolean) {
        val s = state ?: return
        if (s.arrived == here) return
        if (here) phone.log("arrived", mapOf("step" to s.step.name.lowercase()), "info")
        set(s.copy(arrived = here))
    }

    /** "Take me there now": the preview ends, and the phone navigates from where they are, by today's closures. */
    fun navigate(): PreviewState? = state?.takeIf { it.arrived }?.also { leave("navigate") }

    private fun leave(reason: String) {
        val s = state ?: return
        asked++
        phone.log("exit", mapOf("reason" to reason, "step" to s.step.name.lowercase(), "had_route" to (s.route != null)), "info")
        set(null)
    }

    private class Planned(val routes: List<Route>, val closedInTheWay: Boolean)

    private fun plan(reason: String) {
        val s = state ?: return
        val from = s.start ?: return
        val token = ++asked
        val router = phone.router
        val conditions = phone.conditions
        val profile = phone.profile
        val online = phone.online
        val unknown = conditions.board?.saysSomething(conditions.now) != true
        val base = s.copy(working = true, closed = conditions.closedForNow, offline = !online, liveUnknown = unknown)
        phone.log("route_ask", mapOf("reason" to reason, "ignore" to s.ignoreClosed, "online" to online, "live_known" to !unknown), "info")
        if (router == null) return answered(base, null, PreviewProblem.NO_MAP, phone.now)
        // What was on the map stays until the new way is ready, unless the switch or the start changed.
        set(if (reason == "refresh" || reason == "back") base else base.copy(routes = emptyList(), chosen = 0, problem = null, usedClosed = 0))
        val t0 = phone.now
        val open = conditions.ignoringClosedForNow().copy(onFoot = true)
        val asIs = conditions.copy(onFoot = true)
        val ignore = s.ignoreClosed
        val to = s.destination
        phone.work({
            guarded {
                val node = router.map.nearestNode(to)
                if (node == null) null else {
                    val ways = router.options(from.at, null, node, profile, if (ignore) open else asIs)
                    Planned(ways, ways.isEmpty() && !ignore && router.directions(from.at, node, profile, open) != null)
                }
            }
        }) { result ->
            val now = state
            if (token != asked || now == null || now.step != PreviewStep.SHOW) {
                phone.log("skipped", mapOf("reason" to "outdated"), "info")
                return@work
            }
            val planned = result as? Planned
            answered(now, planned, when {
                result is Failed -> PreviewProblem.FAILED
                planned == null -> PreviewProblem.NO_MAP
                planned.closedInTheWay -> PreviewProblem.CLOSED_NOW
                planned.routes.isEmpty() -> PreviewProblem.NO_WAY
                planned.routes[0].steps.isEmpty() -> PreviewProblem.SAME_PLACE
                else -> null
            }, t0)
        }
    }

    private fun answered(s: PreviewState, planned: Planned?, problem: PreviewProblem?, t0: Double) {
        val routes = if (problem == null) planned!!.routes else emptyList()
        // Planned again under them: the way they were looking at, when it's still one of the ways.
        val chosen = s.route?.let { was -> routes.indexOfFirst { r -> r.steps.map { it.wayId } == was.steps.map { it.wayId } } }?.takeIf { it >= 0 } ?: 0
        val r = routes.getOrNull(chosen)
        val used = r?.let { used(it, s.closed) } ?: 0
        phone.log("route", mapOf("ok" to (r != null), "problem" to problem?.key, "ignore" to s.ignoreClosed,
            "minutes" to r?.let { minutes(it.duration) }, "distance" to r?.let { metres(it.distance) }, "ways" to routes.size,
            "closed_used" to used, "lifts_closed" to r?.liftsClosed, "ms" to ((phone.now - t0) * 1000).roundToInt()),
            if (problem == PreviewProblem.FAILED) "error" else "info")
        if (retried && r != null) phone.log("recovered", mapOf("ignore" to s.ignoreClosed), "info")
        retried = problem != null
        set(s.copy(working = false, routes = routes, chosen = chosen, problem = problem, usedClosed = used))
    }

    /** How many slopes and lifts of [route] are in [closed]: a slope drawn in pieces is one. */
    private fun used(route: Route, closed: Set<String>): Int {
        val ways = phone.map?.ways.orEmpty()
        return route.steps.filter { it.wayId in closed }.map { s -> ways[s.wayId]?.let { featureOf(it) } ?: s.wayId }.distinct().size
    }

    private fun featureOf(w: MapWay): String = "${w.isLift} " + (w.ref?.trim()?.lowercase()?.ifEmpty { null } ?: w.name?.trim()?.lowercase()?.ifEmpty { null } ?: w.id)

    /** Marks a job that broke: null is an answer too. */
    private object Failed

    private fun guarded(job: () -> Any?): Any? = try { job() } catch (e: Exception) { Failed }

    companion object {
        /** The log's category; [app.pistio.core.telemetry.Telemetry] leaves the resort out of it. */
        const val LOG = "route_preview"
        /** The picker's camera ends this close (m) to where it was sent. */
        private const val LANDED = 5.0
        /** A start this close (m) to the destination is the destination. */
        private const val SAME = 30.0
        private const val PLACE = 80.0
        private const val STATION = 100.0

        /** What people would call the spot: the hotel's restaurant, the lift, the slope; from afar the nearest lift. */
        private fun nameOf(start: PickedStart, picked: Coordinate, map: ResortMap): ((Speech) -> String)? {
            map.pointsOfInterest.filter { it.name != null && it.kind != PointOfInterest.Kind.LIFT_STATION }
                .map { it to it.coordinate.distanceTo(picked) }.minByOrNull { it.second }
                ?.takeIf { it.second <= PLACE }?.let { near -> return { sp -> sp.poiName(near.first, map) } }
            val ends = map.ways.values.filter { it.isLift && it.isNamed && !it.closedForGood && it.geometry.size > 1 }
                .flatMap { w -> WayEnd.entries.map { e -> Triple(w, e, WayEnds.coordinate(w, e).distanceTo(start.at)) } }
            val station = ends.minByOrNull { it.third }
            if (station != null && station.third <= STATION) return { sp -> WayEnds.name(station.first, station.second, sp) }
            map.waysNear(start.at, Router.PICK_SNAP).firstOrNull { !it.isLift }?.let { slope -> return { sp -> sp.nickname(slope) ?: sp.shortName(slope) } }
            return station?.takeIf { start.walk > 0 && it.third <= Router.WALK_RADIUS }?.let { far -> { sp -> WayEnds.name(far.first, far.second, sp) } }
        }

        internal fun metres(m: Double): String = when {
            m < 1 -> "0"
            m < 50 -> "<50m"
            m < 150 -> "50-150m"
            m < 500 -> "150-500m"
            m < 2_000 -> "0.5-2km"
            m < 5_000 -> "2-5km"
            m < 15_000 -> "5-15km"
            else -> ">15km"
        }

        internal fun minutes(s: Double): String = when {
            s < 600 -> "<10"
            s < 1_800 -> "10-30"
            s < 3_600 -> "30-60"
            s < 7_200 -> "60-120"
            else -> ">120"
        }
    }
}

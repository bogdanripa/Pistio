package app.pistio.core.map

import app.pistio.core.BoundingBox
import app.pistio.core.Coordinate
import app.pistio.core.social.LiveSharing
import kotlin.math.round

/** What the Ski screen shows about where I am. */
data class Whereabouts(
    /** Where I am isn't a ski area (the map may still show one I'm looking at). */
    val away: Boolean = false,
    /** The open area is one I'm exploring, not the one I'm in: the camera stays where I put it. */
    val browsing: Boolean = false,
    /** "Welcome to …", set when an area opens because I arrived there. */
    val welcome: String? = null,
    /** Away from the slopes: the nearest ski area, for the "You're not at a ski area" card. */
    val nearest: NearestArea? = null,
    /** Ski areas to name on the map, zoomed out. */
    val names: List<ResortInfo> = emptyList(),
)

/** What [AreaFinder] needs from the phone. Everything on the main thread, the answers too. */
interface AreaFinderPhone {
    /** Epoch seconds. */
    val now: Double
    /** The area whose map is on screen ([AreaMaps.openInfo]). */
    val openArea: ResortInfo?
    /** An area's map is being opened. */
    val isLoading: Boolean
    /** A day is recording: its area never closes under it. */
    val recordingDay: Boolean
    /** Areas saved on this phone. */
    val downloaded: List<ResortInfo>
    /** The bundled list of ski areas (Explore's). */
    val catalog: SkiAreaCatalog

    /** [AreaMaps.justFailed]. */
    fun justFailed(info: ResortInfo): Boolean
    /** Starts opening [info] at once ([isLoading] is true when this returns, unless it was in memory), then [AreaFinder.opened]
     *  or [AreaFinder.notOpened]. */
    fun load(info: ResortInfo, byItself: Boolean)
    /** Closes the open map, and drops what's loading. */
    fun close()
    /** Drops what's loading; the open map stays. */
    fun cancelLoading()
    /** Asks the public map servers; null when they didn't answer. */
    fun ask(query: String, answer: (String?) -> Unit)
    /** [AreaBrowser.tileQuery]'s answer for [tile]: kept on the phone, else asked for and kept. Null: no answer. */
    fun tile(tile: String, answer: (String?) -> Unit)
    fun log(category: String, event: String, data: Map<String, Any?>, level: String)
    /** [AreaFinder.state] is new. */
    fun changed()
}

/**
 * Which ski area I'm at, and which one I'm looking at: the same for both phones. No picker: where I ski is where I am.
 *
 * - A fix outside the open area finds the one I'm in: known ones, then the bundled list, then one small OpenStreetMap
 *   lookup (at most every 3 km or 30 minutes; 2 minutes when it got no answer). Picking an area by hand pauses this for
 *   two hours (planning tomorrow from the hotel).
 * - Not at one: the open map closes, unless I'm exploring it or a day is recording.
 * - Exploring (Explore, a resort page, zooming in over another area) is a visit to look around. The location button
 *   ends it, and so does moving the map well away; a fix where I am doesn't.
 *
 * Positions stay here: what's logged is an area and whole kilometres. Not thread-safe: main thread only.
 */
class AreaFinder(private val phone: AreaFinderPhone) {
    var state = Whereabouts()
        private set

    private var here: Coordinate? = null
    private var hereAt = 0.0
    /** The latest fix that came while an area was opening or being looked up: looked at again after that. */
    private var waiting: Coordinate? = null
    /** A lookup of where I am is under way. */
    private var asking = false
    private var lastLookup: Pair<Coordinate, Double>? = null
    private var lastNearest: Coordinate? = null
    private var manualUntil = 0.0
    /** Opening because I arrived there: it gets the welcome. */
    private var arrivingId: String? = null

    private var exploring: ResortInfo? = null
    /** Explore, a resort page or a notification opened [exploring], not a pan of the map. */
    private var deliberate = false
    /** The camera has come to rest over [exploring] (until then it's on its way there). */
    private var reached = false
    /**
     * The area just closed: the camera still resting over it (on its way to me) isn't a look at it, or it would open
     * again at once. Until the camera settles elsewhere.
     */
    private var closed: ResortInfo? = null
    private var holdCamera = false

    private val tiles = mutableMapOf<String, List<ResortInfo>>()
    private val wanted = ArrayDeque<String>()
    private var fetching: String? = null
    private var lastView: BoundingBox? = null

    /** Areas saved on this phone, and the presets. */
    val known: List<ResortInfo> get() = (phone.downloaded + ResortInfo.presets).distinctBy { it.id }
    private val listed: List<ResortInfo> get() = tiles.values.flatten()

    /**
     * One ski area can come under several ids: a preset's, the bundled list's, and OpenStreetMap's own ("osm-...", with an
     * outline that reaches a little further). The one to open: the preset, else the list's entry, because hours and live
     * status belong to those. An OpenStreetMap copy saved on this phone stays when the other one isn't (no signal).
     */
    private fun proper(a: ResortInfo): ResortInfo {
        if (ResortInfo.preset(a.id) != null) return a
        val entry = phone.catalog.entryOf(a) ?: return a
        ResortInfo.presets.firstOrNull { ResortInfo.presetsInCatalog[it.id] == entry.id }?.let { return it }
        if (!a.id.startsWith("osm-")) return a
        val saved = phone.downloaded
        return if (saved.any { it.id == a.id } && saved.none { it.id == entry.id }) a else entry
    }

    private fun show(new: Whereabouts) {
        if (new == state) return
        state = new
        phone.changed()
    }

    private fun log(event: String, vararg data: Pair<String, Any?>, category: String = "explore", level: String = "info") =
        phone.log(category, event, mapOf(*data), level)

    private fun ResortInfo.isAt(c: Coordinate) = box.expanded(ResortFinder.MARGIN).contains(c)

    // ---------------------------------------------------------------- where I am

    fun pickedByHand() { manualUntil = phone.now + MANUAL_S }

    fun dismissWelcome() = show(state.copy(welcome = null))

    /** Where I was last seen (any age), for Explore's distances. */
    val lastHere: Coordinate? get() = here

    /**
     * Where I am (the latest fix from the last two hours, mine or [other]'s, taken at [otherAt]: the presence check's)
     * when I'm in the open ski area: not when exploring another one or away from the slopes.
     */
    fun hereInArea(other: Coordinate?, otherAt: Double): Coordinate? {
        val (c, at) = listOfNotNull(here?.let { it to hereAt }, other?.let { it to otherAt }).maxByOrNull { it.second } ?: return null
        val open = phone.openArea ?: return null
        return c.takeIf { phone.now - at < 2 * 3600 && !state.browsing && !state.away && open.isAt(c) }
    }

    /** The ski area [c] is in, whatever the map shows (null: not at one). */
    fun areaAt(c: Coordinate): ResortInfo? = LiveSharing.areaAt(c, phone.openArea, known, phone.catalog)

    fun onLocation(c: Coordinate) {
        here = c
        hereAt = phone.now
        if (asking || phone.isLoading) { waiting = c; return }
        waiting = null
        val open = phone.openArea
        if (open != null && open.isAt(c)) {
            // Exploring another area that hasn't opened yet: this one is still on the map. Not an arrival.
            if (state.browsing && exploring?.let { it.id != open.id } == true) return
            if (state.browsing) log("exit", "reason" to "arrived", "area" to open.id)
            exploring = null
            show(state.copy(away = false, browsing = false))
            return
        }
        if (state.browsing || phone.now < manualUntil) return
        // Well away from it (driving home): the map closes. Closer, it stays until it's clear where I am.
        if (open != null && !open.box.expanded(FAR_METRES).contains(c)) leave("far")
        (ResortFinder.known(c, known) ?: phone.catalog.near(c, 5_000.0).firstOrNull { it.isAt(c) })?.let { arrive(it); return }
        lookUp(c)
    }

    private fun lookUp(c: Coordinate) {
        lastLookup?.let { (at, time) -> if (at.distanceTo(c) < 3_000 && phone.now - time < LOOKUP_EVERY_S) return }
        lastLookup = c to phone.now
        asking = true
        phone.ask(ResortFinder.query(c)) { json ->
            asking = false
            if (json == null) {
                lastLookup = c to (phone.now - LOOKUP_EVERY_S + LOOKUP_AGAIN_S)
                log("lookup_failed", category = "area", level = "warn")
            }
            // Exploring since, or another area picked: that stands.
            if (!state.browsing && !phone.isLoading && phone.now >= manualUntil) {
                val found = json?.let { ResortFinder.parse(it, c) }
                if (found != null) arrive(found) else { leave("no_area"); findNearest(c) }
            }
            lookAgain()
        }
    }

    /** Not at a ski area: which one is closest (once every 20 km). */
    private fun findNearest(c: Coordinate) {
        if (state.nearest != null && lastNearest?.let { it.distanceTo(c) < 20_000 } == true) return
        lastNearest = c
        show(state.copy(nearest = ResortFinder.nearest(null, c, known)))
        phone.ask(ResortFinder.nearestQuery(c)) { json ->
            if (json != null && state.away) show(state.copy(nearest = ResortFinder.nearest(json, c, known)))
        }
    }

    /** I'm at [info]: opens it. Also for the arrival noticed in the background. */
    fun arrive(info: ResortInfo) = open(proper(info))

    private fun open(info: ResortInfo) {
        if (closed?.id == info.id) closed = null
        if (phone.openArea?.id == info.id) { show(state.copy(away = false)); return }
        if (phone.justFailed(info)) return
        exploring = null
        arrivingId = info.id
        show(state.copy(browsing = false))
        phone.load(info, byItself = true)
    }

    /** [info]'s map is on screen now (each time one opens, from memory too). */
    fun opened(info: ResortInfo) {
        if (arrivingId == info.id && !state.browsing) {
            show(state.copy(welcome = info.name, nearest = null, away = false))
            log("arrived", "area" to info.id, category = "area")
        }
        arrivingId = null
        lookAgain()
    }

    /** The area being opened didn't. */
    fun notOpened() = lookAgain()

    /** A fix came meanwhile: I may not be here any more. */
    private fun lookAgain() { waiting?.let { onLocation(it) } }

    /**
     * Not at a ski area: the away card, and the open area closes fully (its name on top, its conditions and slopes would
     * say I'm there), and a map still loading isn't shown when it arrives. Not while exploring (that map is the point)
     * or recording.
     */
    private fun leave(reason: String) {
        show(state.copy(away = true, welcome = null))
        if (state.browsing || phone.recordingDay) return
        val open = phone.openArea
        val wasLoading = phone.isLoading
        if (open != null) closed = open
        phone.close()
        if (open != null || wasLoading) log("left", "reason" to reason, "area" to open?.id, "cancelled" to wasLoading, category = "area")
    }

    // ---------------------------------------------------------------- exploring

    /** Explore or a resort page's "Open slope map": a visit to look around [info] (no START). */
    fun explore(info: ResortInfo, from: String) {
        closed = null
        holdCamera = false
        arrivingId = null
        log("enter", "area" to info.id, "from" to from, "km" to here?.let { kmTo(info, it) })
        exploring = info
        deliberate = true
        reached = false
        show(state.copy(browsing = true, welcome = null))
        if (phone.openArea?.id != info.id) phone.load(info, byItself = false)
    }

    /** Home (the location button: "back"): stop exploring; the area I'm in opens again, or the away card. */
    fun endExplore(reason: String) {
        log("exit", "reason" to reason, "area" to phone.openArea?.id)
        goHome()
    }

    private fun goHome() {
        // The explored area still loading, or waiting for a retry: it isn't shown when it arrives.
        if (exploring != null && !phone.recordingDay) {
            if (phone.isLoading) closed = exploring
            phone.cancelLoading()
        }
        exploring = null
        deliberate = false
        // A pick by hand also holds the map: going home means where I am, now.
        manualUntil = 0.0
        // A lookup of where I am still under way answers it.
        if (!asking) lastLookup = null
        show(state.copy(browsing = false))
        val c = here
        // Still the explored area on the map: I'm not there. Before looking for mine, or that load would be dropped too.
        if (c == null || phone.openArea?.isAt(c) == false) leave("explore_back")
        if (c != null) onLocation(c)
    }

    /** [id] was opened on purpose (Explore, a resort page, a notification), not by moving the map there. */
    fun exploringOnPurpose(id: String?): Boolean = deliberate && state.browsing && id != null && id == exploring?.id

    /** The next area to open doesn't move the camera (home after the map was moved away). Read once by the Ski screen. */
    fun takeHoldCamera(): Boolean = holdCamera.also { holdCamera = false }

    /** Whole km from [c] to [info]'s box (0 inside): for logs and "You're N km away", never a position. */
    fun kmTo(info: ResortInfo, c: Coordinate): Int {
        val b = info.box
        val p = Coordinate(c.latitude.coerceIn(b.minLatitude, b.maxLatitude), c.longitude.coerceIn(b.minLongitude, b.maxLongitude))
        return round(c.distanceTo(p) / 1000).toInt()
    }

    // ---------------------------------------------------------------- moving the map

    /**
     * The map came to rest on [view], moved there by a finger ([byHand]) or by the app. Zoomed out: names the ski areas
     * in sight. Zoomed in over another area: opens its slopes and lifts.
     */
    fun cameraSettled(view: BoundingBox, byHand: Boolean) {
        lastView = view
        if (closed?.isAt(view.center) == false) closed = null
        val open = phone.openArea
        // Also while its map is still loading: the camera flies there first, and may not move again when it's in.
        if (deliberate && exploring?.isAt(view.center) == true) reached = true
        // Moved on by hand before the camera had rested there: it isn't on its way any more.
        if (byHand && exploring != null && open?.id == exploring?.id) reached = true
        if (movedAway(view)) {
            log("exit", "reason" to "pan_away", "area" to open?.id)
            goHome()
            // The camera is already elsewhere: zooming back in over that area opens it again.
            closed = null
            // My own area opening again (I'm at a resort): the camera stays where I left it.
            holdCamera = asking || phone.isLoading
        }
        if (!AreaBrowser.showsNames(view)) { show(state.copy(names = emptyList())); return }
        look(view)
        wanted.clear()
        wanted += AreaBrowser.tiles(view).filter { it !in tiles && it != fetching }.take(6)
        nextTile(view)
    }

    /**
     * Exploring, and the camera came to rest more than [PAN_AWAY_METRES] outside the explored area, and not zoomed in
     * over another one (which then opens instead).
     */
    private fun movedAway(view: BoundingBox): Boolean {
        val e = exploring ?: return false
        if (!state.browsing || phone.isLoading || phone.openArea?.id != e.id) return false
        if (deliberate && !reached) return false // still flying there
        if (e.box.expanded(PAN_AWAY_METRES).contains(view.center)) return false
        return !AreaBrowser.shouldLoad(view) || areaUnder(view.center) == null
    }

    private fun look(view: BoundingBox) {
        val open = phone.openArea
        show(state.copy(names = AreaBrowser.names(view, known, listed, open?.id)))
        if (AreaBrowser.shouldLoad(view) && open?.box?.contains(view.center) != true) areaUnder(view.center)?.let { browse(it) }
    }

    /** The ski area under [c]: known or listed ones, else the bundled list (its tile not loaded, no signal). */
    private fun areaUnder(c: Coordinate): ResortInfo? = (AreaBrowser.areaAt(c, known, listed)
        ?: phone.catalog.near(c, 5_000.0).filter { it.box.contains(c) }.minByOrNull { it.box.center.distanceTo(c) })?.let { proper(it) }

    private fun browse(info: ResortInfo) {
        if (closed?.id == info.id) return
        // Explore's pick hasn't opened yet, or the camera hasn't flown there yet: resting over my own area isn't a choice.
        if (deliberate && state.browsing && (phone.openArea?.id != exploring?.id || !reached)) return
        // Back over the area I'm in: that's not exploring.
        val mine = here?.let { info.isAt(it) } ?: false
        if (phone.openArea?.id == info.id || phone.isLoading) { if (mine) show(state.copy(browsing = false)); return }
        if (!mine && !state.browsing) log("enter", "area" to info.id, "from" to "map_pan")
        exploring = if (mine) null else info
        deliberate = false
        arrivingId = null
        show(state.copy(browsing = !mine))
        phone.load(info, byItself = false)
    }

    /** One tile at a time; after the last one, the names again if the map hasn't moved. */
    private fun nextTile(view: BoundingBox) {
        if (fetching != null) return
        val tile = wanted.removeFirstOrNull() ?: return
        fetching = tile
        phone.tile(tile) { json ->
            fetching = null
            if (json != null) tiles[tile] = AreaBrowser.parse(json)
            val now = lastView ?: view
            if (wanted.isEmpty()) { if (AreaBrowser.showsNames(now)) look(now) } else nextTile(now)
        }
    }

    companion object {
        const val MANUAL_S = 2 * 3600.0
        const val LOOKUP_EVERY_S = 30 * 60.0
        /** After a lookup without an answer. */
        const val LOOKUP_AGAIN_S = 2 * 60.0
        const val FAR_METRES = 15_000.0
        /** Exploring: the camera resting this far outside the area goes home. */
        const val PAN_AWAY_METRES = 3_000.0
    }
}

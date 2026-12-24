package app.pistio.android.data

import app.pistio.core.Coordinate
import app.pistio.core.Time
import app.pistio.core.map.AreaBrowser
import app.pistio.core.map.ResortFinder
import app.pistio.core.map.ResortInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Where you ski is where you are: no picker. On each fix outside the open map, the ski area is
 * found (known areas instantly, otherwise one small OpenStreetMap lookup, at most every 3 km / 30 min)
 * and opened. Picking an area by hand pauses this for two hours (planning tomorrow from the hotel).
 */
class AutoResort(
    private val resorts: ResortRepository, private val scope: CoroutineScope, private val dir: java.io.File,
    /** The bundled list of ski areas (Explore's): where I am when the online lookup can't answer. */
    private val catalog: () -> app.pistio.core.map.SkiAreaCatalog? = { null },
    /** A day is recording: its area never closes under it. */
    private val recording: () -> Boolean = { false },
) {
    private var busy = false
    private var lastLookup: Pair<Coordinate, Double>? = null
    private var manualUntil = 0.0
    private var browseUntil = 0.0
    private var here: Coordinate? = null
    private var hereAt = 0.0
    /** The area being explored (Explore, a resort page, panning the map), until the location button takes me home. */
    private var exploringId: String? = null
    /** The latest fix that came while an area was opening, looked at again once it's open. */
    private var dropped: Coordinate? = null
    /** Explore, a resort page or a notification opened [exploringId] on purpose: only going home (the location button) ends it, not a pan. */
    private var deliberate = false
    /** The camera has come to rest over the deliberately explored area since it opened (until then it's on its way). */
    private var reached = false

    /** "Welcome to …" for the Ski tab, set when an area opens because you arrived there. */
    private val _welcome = MutableStateFlow<String?>(null)
    val welcome: StateFlow<String?> = _welcome.asStateFlow()
    fun dismissWelcome() { _welcome.value = null }

    /** Away from the slopes: the nearest ski area, for the "You're not at a ski area" card. */
    private val _nearest = MutableStateFlow<app.pistio.core.map.NearestArea?>(null)
    val nearest: StateFlow<app.pistio.core.map.NearestArea?> = _nearest.asStateFlow()
    private var lastNearestLookup: Coordinate?= null

    /** Where you are isn't a ski area (the map may still show one you're looking at). */
    private val _away = MutableStateFlow(false)
    val away: StateFlow<Boolean> = _away.asStateFlow()
    /** The open area is one you zoomed into, not the one you're in. */
    private val _browsing = MutableStateFlow(false)
    val browsing: StateFlow<Boolean> = _browsing.asStateFlow()
    /** Ski areas to name on the map, zoomed out. */
    private val _names = MutableStateFlow<List<ResortInfo>>(emptyList())
    val names: StateFlow<List<ResortInfo>> = _names.asStateFlow()

    /** Ski areas OpenStreetMap lists, by 1° tile, kept on the phone. */
    private val tiles = java.util.concurrent.ConcurrentHashMap<String, List<ResortInfo>>()
    private val fetching = java.util.Collections.synchronizedSet(mutableSetOf<String>())
    private var lastView: app.pistio.core.BoundingBox? = null
    private val tileDir by lazy { java.io.File(dir, "areas").apply { mkdirs() } }

    fun pickedByHand() { manualUntil = Time.now() + 2 * 3600 }

    /**
     * Where I am (the latest fix from the last two hours, mine or [other]'s, e.g. the presence check's) and the open
     * ski area, only when I'm in it: not when exploring another area or away from the slopes. Null otherwise.
     */
    fun hereInArea(other: Pair<Coordinate, Double>? = null): Pair<Coordinate, String>? {
        val (c, at) = listOfNotNull(here?.let { it to hereAt }, other).maxByOrNull { it.second } ?: return null
        val open = resorts.info.value ?: return null
        if (Time.now() - at >= 2 * 3600 || _browsing.value || _away.value || !open.box.expanded(ResortFinder.MARGIN).contains(c)) return null
        return c to open.id
    }

    /** The ski area [c] is in, whatever the map shows (null: not at one). */
    fun areaAt(c: Coordinate): ResortInfo? = app.pistio.core.social.LiveSharing.areaAt(c, resorts.info.value, known(),
        runCatching { catalog() }.getOrNull() ?: app.pistio.core.map.SkiAreaCatalog.EMPTY)

    fun known(): List<ResortInfo> = (resorts.downloaded.value + ResortInfo.presets).distinctBy { it.id }
    private fun listed(): List<ResortInfo> = tiles.values.flatten()

    fun onLocation(c: Coordinate) {
        val now = Time.now()
        here = c
        hereAt = now
        // An area is opening: this fix is looked at once it's open (else the area opened says I'm there when I've left).
        if (busy || resorts.isLoading) { dropped = c; return }
        dropped = null
        val open = resorts.info.value
        if (open != null && open.box.expanded(ResortFinder.MARGIN).contains(c)) {
            // Exploring another area while I'm at this one: it's still loading, so this area is still the open one.
            // Not an arrival: Explore (its card) stays.
            if (_browsing.value && exploringId != null && open.id != exploringId) return
            if (_browsing.value) app.pistio.android.Diag.log("explore", "exit", mapOf("reason" to "arrived", "area" to open.id))
            _away.value = false; _browsing.value = false; return
        }
        // Exploring another area: only going home (the location button) leaves it; a fix doesn't.
        if (_browsing.value) return
        // Picked by hand: leave the map alone for a while.
        if (now < manualUntil || now < browseUntil) return
        // Well away from it (driving home): the map stays, the card says you're not at a ski area.
        if (open != null && !open.box.expanded(15_000.0).contains(c)) leaveArea("far")
        ResortFinder.known(c, known())?.let { open(it); return }
        // The bundled list of ski areas next (no network): the public map servers are only asked about places it lacks.
        runCatching { catalog()?.near(c, 5_000.0) }.getOrNull()
            ?.firstOrNull { it.box.expanded(ResortFinder.MARGIN).contains(c) }?.let { open(it); return }
        val last = lastLookup
        if (last != null && last.first.distanceTo(c) < 3_000 && now - last.second < 30 * 60) return
        lastLookup = c to now
        busy = true
        scope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) { ResortFinder.parse(resorts.overpass(ResortFinder.query(c)), c) }
            }
            val found = result.getOrNull()
            busy = false
            // The lookup itself failed (no signal, server busy): ask again in 2 minutes, not 30 (one request at most).
            // ...and meanwhile the bundled list says whether I'm in a ski area it knows (no network).
            val offline = if (result.isFailure) runCatching { catalog()?.near(c, 5_000.0) }.getOrNull()
                ?.firstOrNull { it.box.expanded(ResortFinder.MARGIN).contains(c) } else null
            if (result.isFailure) {
                lastLookup = c to (now - 28 * 60)
                app.pistio.android.Diag.log("area", "lookup_failed", mapOf("error" to result.exceptionOrNull()?.javaClass?.simpleName,
                    "catalog" to offline?.id), "warn")
            }
            val area = found ?: offline
            if (area != null) open(area) else { leaveArea("no_area"); findNearest(c) }
        }
    }

    /** Not at a ski area: which one is closest (once every 20 km). */
    private suspend fun findNearest(c: Coordinate) {
        val last = lastNearestLookup
        if (last != null && last.distanceTo(c) < 20_000 && _nearest.value != null) return
        lastNearestLookup = c
        _nearest.value = ResortFinder.nearest(null, c, known())
        val json = runCatching { withContext(Dispatchers.IO) { resorts.overpass(ResortFinder.nearestQuery(c)) } }.getOrNull()
        if (json != null) _nearest.value = ResortFinder.nearest(json, c, known())
    }

    /** Downloads (if needed) and opens [info]; usable from the background reminder too. */
    fun open(info: ResortInfo) {
        if (closed?.id == info.id) closed = null
        if (resorts.info.value?.id == info.id) { _away.value = false; return }
        if (resorts.justFailed(info)) return
        busy = true
        _browsing.value = false
        resorts.select(info, byItself = true) {
            _welcome.value = it.name; _nearest.value = null; _away.value = false
            // A fix that came while it loaded: I may not be here any more.
            scope.launch { kotlinx.coroutines.delay(1100); dropped?.let { d -> dropped = null; onLocation(d) } }
        }
        scope.launch { kotlinx.coroutines.delay(1000); busy = false }
    }

    /**
     * The map came to rest on [view]. Zoomed out: name the ski areas in sight. Zoomed in over another
     * area: open its slopes and lifts (the phone's copy, the server's, then OpenStreetMap).
     */
    fun cameraSettled(view: app.pistio.core.BoundingBox) {
        lastView = view
        // The camera has left the area that was just closed: panning back over it may open it again.
        closed?.takeIf { !it.box.expanded(ResortFinder.MARGIN).contains(view.center) }?.let { closed = null }
        resorts.info.value?.takeIf { deliberate && it.id == exploringId && it.box.expanded(ResortFinder.MARGIN).contains(view.center) }
            ?.let { reached = true }
        if (pannedAway(view)) {
            app.pistio.android.Diag.log("explore", "exit", mapOf("reason" to "pan_away", "area" to resorts.info.value?.id))
            endExplore(logged = true)
            // The camera is already elsewhere: zooming back in over that area opens it again.
            closed = null
            // My own area opening again (I'm at a resort): the camera stays where the pan left it.
            holdCamera = busy || resorts.isLoading
        }
        if (!AreaBrowser.showsNames(view)) { _names.value = emptyList(); return }
        refresh(view)
        val missing = AreaBrowser.tiles(view).filter { !tiles.containsKey(it) && it !in fetching }.take(6)
        if (missing.isEmpty()) return
        scope.launch {
            missing.forEach { loadTile(it) }
            if (lastView == view) refresh(view)
        }
    }

    /**
     * Exploring, and the camera came to rest with its centre more than 3 km outside the explored area (and not zoomed
     * in over another one, which then opens instead): home, without moving the camera.
     */
    /** The next area to open doesn't move the camera (home after a pan away). Read once by the Ski screen. */
    private var holdCamera = false
    fun takeHoldCamera(): Boolean = holdCamera.also { holdCamera = false }

    private fun pannedAway(view: app.pistio.core.BoundingBox): Boolean {
        if (!_browsing.value || busy || resorts.isLoading) return false
        val info = resorts.info.value ?: return false
        if (exploringId != null && info.id != exploringId) return false
        if (deliberate && !reached) return false // still flying there
        if (info.box.expanded(PAN_AWAY_METRES).contains(view.center)) return false
        if (AreaBrowser.shouldLoad(view) && browseAreaAt(view.center) != null) return false
        return true
    }

    private fun refresh(view: app.pistio.core.BoundingBox) {
        _names.value = AreaBrowser.names(view, known(), listed(), resorts.info.value?.id)
        if (AreaBrowser.shouldLoad(view) && resorts.info.value?.box?.contains(view.center) != true)
            browseAreaAt(view.center)?.let { browse(it) }
    }

    /** The ski area under [c]: known or listed ones, else the bundled catalog (its tile not loaded, no signal). */
    private fun browseAreaAt(c: Coordinate): ResortInfo? = AreaBrowser.areaAt(c, known(), listed())
        ?: runCatching { catalog()?.near(c, 5_000.0)?.filter { it.box.contains(c) }?.minByOrNull { it.box.center.distanceTo(c) } }.getOrNull()

    /** Explore or a resort page's "Open slope map": a read-only visit to [info] (no START). */
    fun explore(info: ResortInfo, from: String = "page") {
        closed = null
        holdCamera = false
        exploringInfo = info
        app.pistio.android.Diag.log("explore", "enter", mapOf("area" to info.id, "from" to from,
            "km" to here?.let { kmTo(info, it) }))
        browseUntil = Time.now() + 15 * 60
        exploringId = info.id
        deliberate = true
        reached = false
        _browsing.value = true
        _welcome.value = null
        if (resorts.info.value?.id != info.id) resorts.select(info)
    }

    /** Home (the location button): stop exploring; the area you're in opens again (or the away card). */
    fun endExplore(logged: Boolean = false) {
        if (!logged) app.pistio.android.Diag.log("explore", "exit", mapOf("reason" to "back", "area" to resorts.info.value?.id))
        browseUntil = 0.0
        // The explored area still loading, or waiting for a retry: it won't be shown when it arrives.
        if (exploringId != null && !recording()) {
            if (resorts.isLoading) exploringInfo?.takeIf { it.id == exploringId }?.let { closed = it }
            resorts.cancelLoading()
        }
        exploringId = null
        deliberate = false
        // A search pick also holds the map for 2 h: going home means where I am, now.
        manualUntil = 0.0
        _browsing.value = false
        val c = here ?: run { leaveArea("explore_back"); return }
        lastLookup = null
        val wasBusy = busy || resorts.isLoading
        onLocation(c)
        // The explored area was still loading: onLocation only noted the fix (nothing replays it unless that load
        // came from open()). Once it's done (30 s at most), look again: else the explored map stays and the card
        // says I'm not at a ski area while I'm at my own.
        if (wasBusy) scope.launch {
            kotlinx.coroutines.withTimeoutOrNull(30_000) {
                while (busy || resorts.isLoading) kotlinx.coroutines.delay(250)
            }
            if (_browsing.value) return@launch
            val now = here ?: return@launch
            lastLookup = null
            dropped = null
            onLocation(now)
        }
        // Still showing the explored area (a lookup is under way, or none is near): I'm not there.
        val open = resorts.info.value
        if (open != null && !open.box.expanded(ResortFinder.MARGIN).contains(c)) leaveArea("explore_back")
    }

    /**
     * Not at a ski area: the away card, and the open area (one I was exploring, or left) closes fully — no name in the
     * top pill, no conditions, chips or pistes — and a map still loading isn't shown when it arrives. Never while
     * exploring (that map is the point) or while a day is recording. Arriving somewhere opens that area again.
     */
    fun leaveArea(reason: String) {
        _away.value = true
        _welcome.value = null
        if (_browsing.value || recording()) return
        val info = resorts.info.value
        val open = info?.id
        val wasLoading = resorts.isLoading
        resorts.cancelLoading()
        if (info != null) { closed = info; resorts.close() }
        if (open != null || wasLoading) app.pistio.android.Diag.log("area", "left", mapOf("reason" to reason, "area" to open, "cancelled" to wasLoading))
    }

    /** Whole km from [c] to [info]'s box (0 inside): for logs and "You're N km away", never a position. */
    fun kmTo(info: ResortInfo, c: Coordinate): Int {
        val b = info.box
        val p = Coordinate(c.latitude.coerceIn(b.minLatitude, b.maxLatitude), c.longitude.coerceIn(b.minLongitude, b.maxLongitude))
        return kotlin.math.round(c.distanceTo(p) / 1000).toInt()
    }

    /** [id] was opened on purpose (Explore, a resort page, a notification), not by panning the map there. */
    fun exploringOnPurpose(id: String?): Boolean = deliberate && _browsing.value && id != null && id == exploringId

    /** Where I was last seen (any age), for Explore's distances. */
    fun lastHere(): Coordinate? = here

    /**
     * The area [leaveArea] just closed: the camera still resting over it (on its way to me) isn't a pan there, or it
     * would open again at once. Cleared once the camera settles elsewhere.
     */
    private var closed: ResortInfo? = null
    private var exploringInfo: ResortInfo? = null

    private fun browse(info: ResortInfo) {
        if (closed?.id == info.id) return
        // A deliberate explore whose area hasn't opened yet, or that the camera hasn't flown to yet: the camera resting
        // over my own area meanwhile isn't a pan.
        if (deliberate && _browsing.value && exploringId != null && (resorts.info.value?.id != exploringId || !reached)) return
        browseUntil = Time.now() + 15 * 60
        // Back over the area you're in: that's not exploring.
        val mine = here?.let { info.box.expanded(ResortFinder.MARGIN).contains(it) } ?: false
        if (resorts.info.value?.id == info.id || resorts.isLoading) { if (mine) _browsing.value = false; return }
        if (!mine && !_browsing.value) app.pistio.android.Diag.log("explore", "enter", mapOf("area" to info.id, "from" to "map_pan"))
        _browsing.value = !mine
        exploringId = if (mine) null else info.id
        deliberate = false
        resorts.select(info)
    }

    private suspend fun loadTile(tile: String) {
        fetching += tile
        try {
            val file = java.io.File(tileDir, "$tile.json")
            val text = withContext(Dispatchers.IO) {
                if (file.exists()) file.readText()
                else runCatching { resorts.overpass(AreaBrowser.tileQuery(tile)) }.getOrNull()
                    ?.takeIf { it.contains("\"elements\"") }?.also { file.writeText(it) }
            } ?: return
            tiles[tile] = AreaBrowser.parse(text)
        } finally { fetching -= tile }
    }

    companion object {
        /** Exploring: the camera resting this far outside the area goes home. */
        const val PAN_AWAY_METRES = 3_000.0
    }
}

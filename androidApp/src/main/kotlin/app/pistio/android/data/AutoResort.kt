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
class AutoResort(private val resorts: ResortRepository, private val scope: CoroutineScope, private val dir: java.io.File) {
    private var busy = false
    private var lastLookup: Pair<Coordinate, Double>? = null
    private var manualUntil = 0.0
    private var browseUntil = 0.0
    private var here: Coordinate? = null
    private var hereAt = 0.0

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

    fun known(): List<ResortInfo> = (resorts.downloaded.value + ResortInfo.presets).distinctBy { it.id }
    private fun listed(): List<ResortInfo> = tiles.values.flatten()

    fun onLocation(c: Coordinate) {
        val now = Time.now()
        here = c
        hereAt = now
        if (busy || resorts.loading.value) return
        val open = resorts.info.value
        if (open != null && open.box.expanded(ResortFinder.MARGIN).contains(c)) {
            if (_browsing.value) app.pistio.android.Diag.log("explore", "exit", mapOf("reason" to "arrived", "area" to open.id))
            _away.value = false; _browsing.value = false; return
        }
        // Exploring another area: only "Back to where I am" leaves it (a fix, e.g. the map's location button, doesn't).
        if (_browsing.value) return
        // Picked by hand: leave the map alone for a while.
        if (now < manualUntil || now < browseUntil) return
        // Well away from it (driving home): the map stays, the card says you're not at a ski area.
        if (open != null && !open.box.expanded(15_000.0).contains(c)) { _away.value = true; _welcome.value = null }
        ResortFinder.known(c, known())?.let { open(it); return }
        val last = lastLookup
        if (last != null && last.first.distanceTo(c) < 3_000 && now - last.second < 30 * 60) return
        lastLookup = c to now
        busy = true
        scope.launch {
            val found = runCatching {
                withContext(Dispatchers.IO) { ResortFinder.parse(resorts.overpass(ResortFinder.query(c)), c) }
            }.getOrNull()
            busy = false
            if (found != null) open(found) else { _away.value = true; findNearest(c) }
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
        if (resorts.info.value?.id == info.id) { _away.value = false; return }
        busy = true
        _browsing.value = false
        resorts.select(info) { _welcome.value = it.name; _nearest.value = null; _away.value = false }
        scope.launch { kotlinx.coroutines.delay(1000); busy = false }
    }

    /**
     * The map came to rest on [view]. Zoomed out: name the ski areas in sight. Zoomed in over another
     * area: open its slopes and lifts (the phone's copy, the server's, then OpenStreetMap).
     */
    fun cameraSettled(view: app.pistio.core.BoundingBox) {
        lastView = view
        if (!AreaBrowser.showsNames(view)) { _names.value = emptyList(); return }
        refresh(view)
        val missing = AreaBrowser.tiles(view).filter { !tiles.containsKey(it) && it !in fetching }.take(6)
        if (missing.isEmpty()) return
        scope.launch {
            missing.forEach { loadTile(it) }
            if (lastView == view) refresh(view)
        }
    }

    private fun refresh(view: app.pistio.core.BoundingBox) {
        _names.value = AreaBrowser.names(view, known(), listed(), resorts.info.value?.id)
        if (AreaBrowser.shouldLoad(view) && resorts.info.value?.box?.contains(view.center) != true)
            AreaBrowser.areaAt(view.center, known(), listed())?.let { browse(it) }
    }

    /** Explore or a resort page's "Open slope map": a read-only visit to [info] (no START). */
    fun explore(info: ResortInfo, from: String = "page") {
        app.pistio.android.Diag.log("explore", "enter", mapOf("area" to info.id, "from" to from,
            "km" to here?.let { kmTo(info, it) }))
        browseUntil = Time.now() + 15 * 60
        _browsing.value = true
        _welcome.value = null
        if (resorts.info.value?.id != info.id) resorts.select(info)
    }

    /** "Back to where I am": stop exploring; the area you're in opens again (or the away card). */
    fun endExplore() {
        app.pistio.android.Diag.log("explore", "exit", mapOf("reason" to "back", "area" to resorts.info.value?.id))
        browseUntil = 0.0
        _browsing.value = false
        here?.let { lastLookup = null; onLocation(it) }
    }

    /** Whole km from [c] to [info]'s box (0 inside): for logs and "You're N km away", never a position. */
    fun kmTo(info: ResortInfo, c: Coordinate): Int {
        val b = info.box
        val p = Coordinate(c.latitude.coerceIn(b.minLatitude, b.maxLatitude), c.longitude.coerceIn(b.minLongitude, b.maxLongitude))
        return kotlin.math.round(c.distanceTo(p) / 1000).toInt()
    }

    /** Where I was last seen (any age), for Explore's distances. */
    fun lastHere(): Coordinate? = here

    private fun browse(info: ResortInfo) {
        browseUntil = Time.now() + 15 * 60
        // Back over the area you're in: that's not exploring.
        val mine = here?.let { info.box.expanded(ResortFinder.MARGIN).contains(it) } ?: false
        if (resorts.info.value?.id == info.id || resorts.loading.value) { if (mine) _browsing.value = false; return }
        if (!mine && !_browsing.value) app.pistio.android.Diag.log("explore", "enter", mapOf("area" to info.id, "from" to "map_pan"))
        _browsing.value = !mine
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
}

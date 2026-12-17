package app.pistio.android.data

import app.pistio.core.Coordinate
import app.pistio.core.Time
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
class AutoResort(private val resorts: ResortRepository, private val scope: CoroutineScope) {
    private var busy = false
    private var lastLookup: Pair<Coordinate, Double>? = null
    private var manualUntil = 0.0

    /** "Welcome to …" for the Ski tab, set when an area opens because you arrived there. */
    private val _welcome = MutableStateFlow<String?>(null)
    val welcome: StateFlow<String?> = _welcome.asStateFlow()
    fun dismissWelcome() { _welcome.value = null }

    /** Away from the slopes: the nearest ski area, for the "You're not at a ski area" card. */
    private val _nearest = MutableStateFlow<app.pistio.core.map.NearestArea?>(null)
    val nearest: StateFlow<app.pistio.core.map.NearestArea?> = _nearest.asStateFlow()
    private var lastNearestLookup: Coordinate? = null

    fun pickedByHand() { manualUntil = Time.now() + 2 * 3600 }

    fun known(): List<ResortInfo> = (resorts.downloaded.value + ResortInfo.presets).distinctBy { it.id }

    fun onLocation(c: Coordinate) {
        val now = Time.now()
        if (busy || now < manualUntil || resorts.loading.value) return
        val open = resorts.info.value
        if (open != null && open.box.expanded(ResortFinder.MARGIN).contains(c)) return
        // Well away from it (driving home): close it; the ski area always follows where you are.
        if (open != null && !open.box.expanded(15_000.0).contains(c)) { resorts.close(); _welcome.value = null }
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
            if (found != null) open(found) else findNearest(c)
        }
    }

    /** Not at a ski area: which one is closest (once every 20 km). */
    private suspend fun findNearest(c: Coordinate) {
        if (resorts.info.value != null) return
        val last = lastNearestLookup
        if (last != null && last.distanceTo(c) < 20_000 && _nearest.value != null) return
        lastNearestLookup = c
        _nearest.value = ResortFinder.nearest(null, c, known())
        val json = runCatching { withContext(Dispatchers.IO) { resorts.overpass(ResortFinder.nearestQuery(c)) } }.getOrNull()
        if (json != null) _nearest.value = ResortFinder.nearest(json, c, known())
    }

    /** Downloads (if needed) and opens [info]; usable from the background reminder too. */
    fun open(info: ResortInfo) {
        if (resorts.info.value?.id == info.id) return
        busy = true
        resorts.select(info) { _welcome.value = it.name; _nearest.value = null }
        scope.launch { kotlinx.coroutines.delay(1000); busy = false }
    }
}

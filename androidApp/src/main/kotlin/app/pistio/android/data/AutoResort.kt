package app.pistio.android.data

import app.pistio.android.Diag
import app.pistio.core.BoundingBox
import app.pistio.core.Coordinate
import app.pistio.core.Time
import app.pistio.core.map.AreaBrowser
import app.pistio.core.map.AreaFinder
import app.pistio.core.map.AreaFinderPhone
import app.pistio.core.map.NearestArea
import app.pistio.core.map.ResortInfo
import app.pistio.core.map.SkiAreaCatalog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Where you ski is where you are: no picker. Which area I'm at and which one I'm exploring is the shared [AreaFinder];
 * this gives it the maps ([resorts]), the network and the files, and the screens its answers. [scope] is the main thread.
 */
class AutoResort(
    private val resorts: ResortRepository, private val scope: CoroutineScope, private val dir: File,
    /** The bundled list of ski areas (Explore's): where I am when the online lookup can't answer. */
    private val catalog: () -> SkiAreaCatalog,
    /** A day is recording: its area never closes under it. */
    private val recording: () -> Boolean,
) {
    private val _welcome = MutableStateFlow<String?>(null)
    /** "Welcome to …" for the Ski tab, set when an area opens because you arrived there. */
    val welcome: StateFlow<String?> = _welcome.asStateFlow()
    private val _nearest = MutableStateFlow<NearestArea?>(null)
    /** Away from the slopes: the nearest ski area, for the "You're not at a ski area" card. */
    val nearest: StateFlow<NearestArea?> = _nearest.asStateFlow()
    private val _away = MutableStateFlow(false)
    /** Where you are isn't a ski area (the map may still show one you're looking at). */
    val away: StateFlow<Boolean> = _away.asStateFlow()
    private val _browsing = MutableStateFlow(false)
    /** The open area is one you're exploring, not the one you're in. */
    val browsing: StateFlow<Boolean> = _browsing.asStateFlow()
    private val _names = MutableStateFlow<List<ResortInfo>>(emptyList())
    /** Ski areas to name on the map, zoomed out. */
    val names: StateFlow<List<ResortInfo>> = _names.asStateFlow()

    private val tileDir by lazy { File(dir, "areas").apply { mkdirs() } }

    private val phone = object : AreaFinderPhone {
        override val now get() = Time.now()
        override val openArea get() = resorts.info.value
        override val isLoading get() = resorts.isLoading
        override val recordingDay get() = recording()
        override val downloaded get() = resorts.downloaded.value
        override val catalog get() = this@AutoResort.catalog()
        override fun justFailed(info: ResortInfo) = resorts.justFailed(info)
        override fun load(info: ResortInfo, byItself: Boolean) { resorts.select(info, byItself = byItself) }
        override fun close() = resorts.close()
        override fun cancelLoading() = resorts.cancelLoading()
        override fun ask(query: String, answer: (String?) -> Unit) { scope.launch { answer(overpass(query)) } }
        override fun tile(tile: String, answer: (String?) -> Unit) { scope.launch { answer(readTile(tile)) } }
        override fun log(category: String, event: String, data: Map<String, Any?>, level: String) = Diag.log(category, event, data, level)
        override fun changed() = publish()
    }
    private val finder = AreaFinder(phone)

    init {
        resorts.onOpened = finder::opened
        resorts.onNotOpened = finder::notOpened
    }

    private fun publish() {
        val s = finder.state
        _nearest.value = s.nearest
        _away.value = s.away
        _browsing.value = s.browsing
        _names.value = s.names
        _welcome.value = s.welcome
    }

    private suspend fun overpass(query: String): String? = withContext(Dispatchers.IO) { runCatching { resorts.overpass(query) }.getOrNull() }

    /** The ski areas OpenStreetMap lists in a 1° tile, kept on the phone. */
    private suspend fun readTile(tile: String): String? = withContext(Dispatchers.IO) {
        val file = File(tileDir, "$tile.json")
        runCatching { file.readText() }.getOrNull()
            ?: runCatching { resorts.overpass(AreaBrowser.tileQuery(tile)) }.getOrNull()?.takeIf { "\"elements\"" in it }?.also { file.writeWhole(it) }
    }

    fun dismissWelcome() = finder.dismissWelcome()
    fun pickedByHand() = finder.pickedByHand()

    /**
     * Where I am (the latest fix from the last two hours, mine or [other]'s, e.g. the presence check's) and the open
     * ski area, only when I'm in it: not when exploring another area or away from the slopes. Null otherwise.
     */
    fun hereInArea(other: Pair<Coordinate, Double>? = null): Pair<Coordinate, String>? {
        val c = finder.hereInArea(other?.first, other?.second ?: 0.0) ?: return null
        return resorts.info.value?.let { c to it.id }
    }

    /** The ski area [c] is in, whatever the map shows (null: not at one). */
    fun areaAt(c: Coordinate): ResortInfo? = finder.areaAt(c)
    fun known(): List<ResortInfo> = finder.known
    fun onLocation(c: Coordinate) = finder.onLocation(c)

    /** I'm at [info]: downloads (if needed) and opens it. From the background check too, on any thread. */
    fun open(info: ResortInfo) { scope.launch { finder.arrive(info) } }

    fun cameraSettled(view: BoundingBox, byHand: Boolean) = finder.cameraSettled(view, byHand)
    fun takeHoldCamera(): Boolean = finder.takeHoldCamera()
    fun explore(info: ResortInfo, from: String = "page") = finder.explore(info, from)
    fun endExplore(reason: String = "back") = finder.endExplore(reason)
    fun kmTo(info: ResortInfo, c: Coordinate): Int = finder.kmTo(info, c)
    fun exploringOnPurpose(id: String?): Boolean = finder.exploringOnPurpose(id)
    fun lastHere(): Coordinate? = finder.lastHere
}

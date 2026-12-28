package app.pistio.core.map

import app.pistio.core.Coordinate
import app.pistio.core.PistioJson
import app.pistio.core.net.ServerApi
import app.pistio.core.net.ServerCall

/** Why an area's map didn't open. */
enum class LoadProblem(
    /** The map servers are full or slow: worth trying again by itself. */
    val passes: Boolean,
) {
    BUSY(true), TIMED_OUT(true), UNREACHABLE(true), OFFLINE(false), EMPTY(false), NO_ANSWER(false), UNREADABLE(false),
}

/** What the "Loading Sinaia…" chip shows. */
data class AreaLoading(
    /** The area being opened. */
    val loading: ResortInfo? = null,
    /** When that started: after [SLOW_AFTER] the chip says it's slow and offers to try again. */
    val since: Double? = null,
    /** The area that failed to open last, for "Try again". */
    val failed: ResortInfo? = null,
    /** [failed] is tried again by itself (the map servers were busy): a calm word instead of an error. */
    val keepsTrying: Boolean = false,
) {
    val isLoading: Boolean get() = loading != null
    fun isSlow(now: Double): Boolean = since != null && now - since > SLOW_AFTER

    /**
     * The area on its way (or that didn't open) in place of the open one, [openId]: the Ski screen's card and top bar are
     * about this one, never about the resort being left. Null for a new copy of the open map: that one stays in use.
     */
    fun takesOver(openId: String?): ResortInfo? = (loading ?: failed)?.takeIf { it.id != openId }

    companion object { const val SLOW_AFTER = 20.0 }
}

/**
 * Which ski area's map is open and which one is opening, the same for both phones. They read and download the files
 * (see [AreaRequests] for the addresses), build the map and draw it. The rules kept here:
 *
 * - The latest pick wins: a map that arrives after another area was picked, or after I left, is kept but not shown.
 * - The [KEPT] areas opened last show again at once, without a load.
 * - Busy map servers: [RETRIES] quiet retries, one every [RETRY_EVERY] s, while that area is still the one picked.
 * - A saved map a week old is looked up again in the background; the new one isn't swapped in under someone skiing on it.
 * - An answer with nothing in it never replaces a map already on the phone.
 *
 * [save] writes one of the two small files kept next to the maps ([DOWNLOADED], [VERSIONS]). Times are epoch seconds.
 * Not thread-safe: Android calls it under a lock, the iPhone on the main thread.
 */
class AreaMaps(downloaded: String?, versions: String?, private val save: (file: String, text: String) -> Unit) {

    /** One try at opening [info]; hand it back with the result. */
    class Ticket internal constructor(val info: ResortInfo)

    /** After a failure: [tryNumber] of [RETRIES] is due in [RETRY_EVERY] s; 0 when there's no retry. */
    data class Failure(val tryNumber: Int, val gaveUp: Boolean)

    var state = AreaLoading()
        private set
    /** The map on screen, and its area. */
    var open: ResortMap? = null
        private set
    var openInfo: ResortInfo? = null
        private set
    /** Areas saved on this phone. */
    var downloaded: List<ResortInfo> = downloaded?.let { runCatching { PistioJson.decodeResorts(it) }.getOrNull() } ?: emptyList()
        private set

    private var versions = MapFiles.decode(versions)
    private var ticket: Ticket? = null
    private var tries = 0
    private var failedAt = 0.0
    private val recent = LinkedHashMap<String, ResortMap>()
    private val lookedAt = mutableMapOf<String, Double>()
    private val keeping = mutableSetOf<String>()

    // ---------------------------------------------------------------- opening an area

    /**
     * Opens [info]: null when its map was in memory and is open now, else load it and answer with [arrived] or [failed].
     * [fresh] downloads it even if it's on the phone. [byItself]: the quiet retry after [failed], or the
     * area I'm at, not my own pick (that one starts the count of retries over).
     */
    fun pick(info: ResortInfo, now: Double, fresh: Boolean = false, byItself: Boolean = false): Ticket? {
        if (!byItself || state.failed?.id != info.id) tries = 0
        // Anything still loading is older than this pick.
        ticket = null
        if (!fresh) recalled(info.id)?.let { show(it, info); return null }
        state = AreaLoading(loading = info, since = now)
        return Ticket(info).also { ticket = it }
    }

    /** [t] failed and waits for its retry: no other pick came, and I haven't left. */
    fun stillWanted(t: Ticket): Boolean = ticket === t && state.keepsTrying

    /**
     * The area I'm at failed to open less than [RETRY_EVERY] s ago: it isn't opened again by itself yet (every fix
     * would, one a second, while there's no signal).
     */
    fun justFailed(id: String, now: Double): Boolean = state.failed?.id == id && now - failedAt in 0.0..RETRY_EVERY

    /** "Try again" on a slow or failed area: the one to [pick] again (a stuck download times out on its own). */
    val toRetry: ResortInfo? get() = state.failed ?: state.loading

    /** [t]'s map is here. False: another pick came meanwhile, or I left; it's kept for later, not shown. */
    fun arrived(t: Ticket, map: ResortMap): Boolean {
        remember(map)
        if (ticket !== t) return false
        tries = 0
        show(map, t.info)
        return true
    }

    /** [t] didn't open. Null: another pick came meanwhile, so nobody is waiting for it. */
    fun failed(t: Ticket, problem: LoadProblem, now: Double): Failure? {
        if (ticket !== t) return null
        val retry = problem.passes && tries < RETRIES
        val gaveUp = problem.passes && !retry
        if (retry) tries++
        failedAt = now
        state = AreaLoading(failed = t.info, keepsTrying = retry)
        return Failure(if (retry) tries else 0, gaveUp)
    }

    /** Whatever is loading, failed or waiting for a retry isn't wanted any more; the open map stays. */
    fun cancel() {
        ticket = null
        state = AreaLoading()
    }

    /** Left the ski area: the map closes until the next one. */
    fun close() {
        cancel()
        open = null
        openInfo = null
    }

    private fun show(map: ResortMap, info: ResortInfo) {
        ticket = null
        open = map
        openInfo = info
        state = AreaLoading()
    }

    // ---------------------------------------------------------------- maps in memory

    /** Keeps [map] ready to show again at once. */
    fun remember(map: ResortMap) {
        recent.remove(map.id)
        recent[map.id] = map
        while (recent.size > KEPT) recent.remove(recent.keys.first())
    }

    /** [id]'s map if it's open or was opened lately. */
    fun inMemory(id: String): ResortMap? = open?.takeIf { it.id == id } ?: recent[id]

    private fun recalled(id: String): ResortMap? = recent[id]?.also { remember(it) }

    /** The map [c] is on, if it's in memory: the open one first (2 km around it count). */
    fun inMemoryAt(c: Coordinate): ResortMap? = (listOfNotNull(open) + recent.values.reversed())
        .firstOrNull { it.boundingBox?.expanded(2_000.0)?.contains(c) == true }

    /** The area to load for a day skied at [c]: one saved here or a preset, else ≈ 7 × 7 km around it. */
    fun areaAt(c: Coordinate): ResortInfo =
        (downloaded + ResortInfo.presets).firstOrNull { it.box.contains(c) } ?: ResortInfo.around(c)

    // ---------------------------------------------------------------- maps on the phone

    /** Whether a downloaded [map] goes on the phone, over the one that may be there. */
    fun replaces(map: ResortMap, hasSaved: Boolean): Boolean = map.ways.isNotEmpty() || !hasSaved

    /** [info]'s map was written to the phone; [etag] is its version when it came as a ready-made file. */
    fun saved(info: ResortInfo, etag: String?, now: Double) {
        checked(info.id, etag, now)
        if (downloaded.any { it.id == info.id }) return
        downloaded = downloaded + info
        save(DOWNLOADED, PistioJson.encodeResorts(downloaded))
    }

    /** An event I'm going to is here: true to download its map now (once), then call [kept]. */
    fun keep(info: ResortInfo, hasSaved: Boolean, online: Boolean): Boolean = !hasSaved && online && keeping.add(info.id)
    fun kept(info: ResortInfo) { keeping.remove(info.id) }

    /** The version of [id]'s saved map, to ask only for a newer one. */
    fun etag(id: String): String? = versions.etag(id)

    /**
     * Time to look for a newer map of [id], saved at [savedAt] (null: not saved). A true counts as a look: the next
     * one waits [MapFiles.RETRY_AFTER] unless this one gets an answer.
     */
    fun refreshDue(id: String, savedAt: Double?, online: Boolean, now: Double): Boolean {
        if (!online || savedAt == null || !versions.due(id, savedAt, now)) return false
        lookedAt[id]?.let { if (now - it in 0.0..MapFiles.RETRY_AFTER) return false }
        lookedAt[id] = now
        return true
    }

    /** The saved map of [id] is still the latest. */
    fun unchanged(id: String, now: Double) = checked(id, etag(id), now)

    /**
     * A newer [map] of [info] was written to the phone. True: it's on screen now. Someone at the ski area or recording
     * ([inUse]) keeps the map they have (a route may be running on it) and gets the new one the next time it opens.
     */
    fun refreshed(info: ResortInfo, map: ResortMap, etag: String?, inUse: Boolean, now: Double): Boolean {
        checked(info.id, etag, now)
        if (info.id in recent) recent[info.id] = map
        if (openInfo?.id != info.id || state.isLoading || inUse) return false
        open = map
        return true
    }

    private fun checked(id: String, etag: String?, now: Double) {
        versions = versions.checked(id, etag, now)
        save(VERSIONS, MapFiles.encode(versions))
    }

    companion object {
        const val DOWNLOADED = "downloaded.json"
        const val VERSIONS = "versions.json"
        /** Areas kept in memory. */
        const val KEPT = 4
        const val RETRIES = 10
        const val RETRY_EVERY = 60.0
    }
}

/**
 * Where an area's map comes from, in this order: its ready-made file ([MapFiles]), Pistio's server, and the public
 * OpenStreetMap servers as the last resort (their usage policies: few requests, one at a time).
 */
object AreaRequests {
    /** Tried in turn, [ROUNDS] times, with [PAUSE_S] between rounds. */
    val publicServers = listOf(
        "https://overpass-api.de/api/interpreter",
        "https://overpass.private.coffee/api/interpreter", // overpass.kumi.systems is the same machine
    )
    const val ROUNDS = 2
    const val PAUSE_S = 4
    /** How long to wait for one answer: the ready-made file, a whole area, a small question (which area is this?). */
    const val FILE_TIMEOUT_S = 15
    const val AREA_TIMEOUT_S = 180
    const val QUESTION_TIMEOUT_S = 30

    fun query(info: ResortInfo): String = OsmImporter.overpassQuery(info.box)

    /** Pistio's server; it keeps trying the public ones for a while when they're full. */
    fun server(info: ResortInfo): ServerCall = ServerApi.area(info, query(info))

    /** The form a public server takes. */
    fun publicBody(query: String): String = "data=" + ServerApi.enc(query)

    /** A map, not the HTML page a busy server answers with. */
    fun isMap(text: String): Boolean = text.trimStart().startsWith("{")
}

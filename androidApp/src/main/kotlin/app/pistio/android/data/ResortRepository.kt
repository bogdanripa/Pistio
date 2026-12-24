package app.pistio.android.data

import android.content.Context
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import app.pistio.android.Diag
import app.pistio.core.Coordinate
import app.pistio.core.Time
import app.pistio.core.map.AreaLoading
import app.pistio.core.map.AreaMaps
import app.pistio.core.map.AreaRequests
import app.pistio.core.map.LoadProblem
import app.pistio.core.map.MapFiles
import app.pistio.core.map.OsmImporter
import app.pistio.core.map.ResortInfo
import app.pistio.core.map.ResortMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * The ski areas' maps: downloads OpenStreetMap's slopes and lifts, keeps them on the phone and builds the routing graph.
 * Which map is open, what loads and what is retried is the shared [AreaMaps]; this does the files and the network.
 */
class ResortRepository(context: Context, private val scope: CoroutineScope) {
    private val appContext = context.applicationContext
    /** I'm at the open area or recording a day: its map isn't swapped under me. */
    var inUse: () -> Boolean = { false }
    /** A picked area's map is on screen now (also after a quiet retry), or it didn't open. */
    var onOpened: (ResortInfo) -> Unit = {}
    var onNotOpened: () -> Unit = {}
    private val dir = File(context.filesDir, "resorts").apply { mkdirs() }

    private val maps = AreaMaps(textOf(AreaMaps.DOWNLOADED), textOf(AreaMaps.VERSIONS)) { file, text -> File(dir, file).writeWhole(text) }
    private val _current = MutableStateFlow<ResortMap?>(null)
    val current: StateFlow<ResortMap?> = _current.asStateFlow()
    private val _info = MutableStateFlow<ResortInfo?>(null)
    val info: StateFlow<ResortInfo?> = _info.asStateFlow()
    private val _downloaded = MutableStateFlow(maps.downloaded)
    val downloaded: StateFlow<List<ResortInfo>> = _downloaded.asStateFlow()
    private val _loading = MutableStateFlow(maps.state)
    /** What's opening, or didn't open, for the "Loading Paganella…" chip. */
    val loading: StateFlow<AreaLoading> = _loading.asStateFlow()
    val isLoading: Boolean get() = _loading.value.isLoading

    /** Every use of [maps] goes through here: one at a time (loads finish on other threads), then the screens see it. */
    private fun <T> area(use: AreaMaps.() -> T): T = synchronized(maps) {
        maps.use().also {
            _current.value = maps.open
            _info.value = maps.openInfo
            _downloaded.value = maps.downloaded
            _loading.value = maps.state
        }
    }

    private fun textOf(name: String): String? = runCatching { File(dir, name).readText() }.getOrNull()
    private fun fileOf(id: String) = File(dir, "$id.json")

    /** This area's slopes and lifts are on the phone: it opens, routes and guides with no signal. */
    fun isSaved(id: String): Boolean = fileOf(id).exists()

    // ---------------------------------------------------------------- opening an area

    /** Opens [info]; [byItself]: the area I'm at, or a quiet retry, not my own pick. */
    fun select(info: ResortInfo, forceRefresh: Boolean = false, byItself: Boolean = false, onLoaded: (ResortInfo) -> Unit = {}) = scope.launch {
        val ticket = area { pick(info, Time.now(), forceRefresh, byItself) }
        if (ticket == null) {
            Diag.log("area", "load", mapOf("id" to info.id, "source" to "memory", "ms" to 0))
            onLoaded(info)
            onOpened(info)
            refreshIfOld(info)
            return@launch
        }
        val t0 = System.currentTimeMillis()
        try {
            val got = withContext(Dispatchers.IO) {
                if (forceBusyLoads > 0) { forceBusyLoads--; throw NoMap(LoadProblem.BUSY) } // debug hook (tests)
                load(info, fresh = forceRefresh)
            }
            if (got.map.ways.isEmpty()) throw NoMap(LoadProblem.EMPTY)
            Diag.log("area", "load", mapOf("id" to info.id, "name" to info.name, "source" to got.source,
                "downloadMs" to got.downloadMs, "ms" to System.currentTimeMillis() - t0, "ways" to got.map.ways.size))
            if (!area { arrived(ticket, got.map) }) {
                Diag.log("area", "load_superseded", mapOf("id" to info.id))
                return@launch
            }
            onLoaded(info)
            onOpened(info)
            refreshIfOld(info)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val why = problem(e)
            Diag.error("area", "load_failed", e, mapOf("id" to info.id, "name" to info.name, "why" to why.name.lowercase(),
                "ms" to System.currentTimeMillis() - t0))
            val failure = area { failed(ticket, why, Time.now()) } ?: return@launch
            if (failure.gaveUp) Diag.log("area", "busy_gave_up", mapOf("id" to info.id), "warn")
            if (failure.tryNumber > 0) retryLater(ticket, failure.tryNumber, onLoaded)
            onNotOpened()
        }
    }

    private fun retryLater(ticket: AreaMaps.Ticket, number: Int, onLoaded: (ResortInfo) -> Unit) {
        Diag.log("area", "busy_retry_scheduled", mapOf("id" to ticket.info.id, "try" to number))
        scope.launch {
            delay(busyRetryMs)
            // On screen only: no polling in the background (it resumes when the app comes back).
            ProcessLifecycleOwner.get().lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.STARTED) }
            // Another area picked, or this one left, meanwhile: nothing to retry.
            if (area { stillWanted(ticket) }) select(ticket.info, byItself = true, onLoaded = onLoaded)
        }
    }

    /** "Try again" on a slow or failed area: starts over. */
    fun retry() {
        val info = area { toRetry } ?: return
        Diag.log("area", "retry", mapOf("id" to info.id, "name" to info.name, "waited" to loading.value.since?.let { (Time.now() - it).toInt() }))
        select(info)
    }

    /** The area I'm at didn't open a moment ago: not again for every fix. */
    fun justFailed(info: ResortInfo): Boolean = area { justFailed(info.id, Time.now()) }

    /** Left the ski area: the map closes until the next one. */
    fun close() { area { close() } }

    /** Left the area: a map still loading is not shown when it arrives (it's kept for later). */
    fun cancelLoading() { area { cancel() } }

    // ---------------------------------------------------------------- maps for other uses

    /**
     * [id]'s map if it's on the phone (open, lately opened, or saved): never downloaded. For the lift-base
     * geofences, armed from the background.
     */
    suspend fun cached(id: String, name: String): ResortMap? {
        area { inMemory(id) }?.let { return it }
        if (!isSaved(id)) return null
        return runCatching { withContext(Dispatchers.IO) { build(id, name, fileOf(id).readText()) } }.getOrNull()
            ?.takeIf { it.ways.isNotEmpty() }?.also { m -> area { remember(m) } }
    }

    /** An event I'm going to is here: its map comes down now, quietly, so it opens with no signal when I'm there. */
    suspend fun keep(info: ResortInfo) {
        if (!area { keep(info, isSaved(info.id), Connectivity.isOnline) }) return
        try {
            val got = withContext(Dispatchers.IO) { load(info) }
            Diag.log("area", "kept", mapOf("id" to info.id, "source" to got.source, "downloadMs" to got.downloadMs))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Diag.log("area", "keep_failed", mapOf("id" to info.id, "why" to problem(e).name.lowercase()), "warn")
        } finally {
            area { kept(info) }
        }
    }

    /**
     * The ski area a past day was skied in, for the Logbook: one in memory, on this phone, else downloaded once
     * (≈ 7 × 7 km around the day's first fix). The open map stays as it is.
     */
    suspend fun mapContaining(c: Coordinate): ResortMap? {
        area { inMemoryAt(c) }?.let { return it }
        val info = area { areaAt(c) }
        area { inMemory(info.id) }?.let { return it }
        return try {
            // An area known to have no slopes or lifts isn't downloaded again for every day skied there.
            val map = withContext(Dispatchers.IO) { load(info, emptyIsFine = true).map }
            if (map.ways.isEmpty()) return null
            area { remember(map) }
            Diag.log("area", "load_for_day", mapOf("id" to info.id))
            map
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Diag.error("area", "load_for_day_failed", e, mapOf("id" to info.id, "why" to problem(e).name.lowercase()))
            null
        }
    }

    // ---------------------------------------------------------------- files and network

    private class Loaded(val map: ResortMap, val source: String, val downloadMs: Long)

    private fun build(id: String, name: String, text: String): ResortMap =
        OsmImporter.build(id, name, text, skiAreas = SkiAreas.catalog(appContext)).prepared()

    /**
     * The area's map from this phone, else downloaded and saved. Only a map that opens is ever saved, and a saved one
     * that doesn't open any more is thrown away and downloaded again. Blocking: call it off the main thread.
     */
    private fun load(info: ResortInfo, fresh: Boolean = false, emptyIsFine: Boolean = false): Loaded {
        val file = fileOf(info.id)
        if (!fresh && file.exists()) {
            val text = file.readText()
            try {
                val map = build(info.id, info.name, text)
                if (emptyIsFine || map.ways.isNotEmpty()) return Loaded(map, "disk", 0)
            } catch (e: Exception) {
                Diag.error("area", "saved_map_unusable", e, mapOf("id" to info.id, "bytes" to file.length()))
                file.delete()
            }
        }
        val t = System.currentTimeMillis()
        val got = download(info)
        val downloadMs = System.currentTimeMillis() - t
        val map = build(info.id, info.name, got.text)
        if (area { replaces(map, file.exists()) } && file.writeWhole(got.text)) area { saved(info, got.etag, Time.now()) }
        return Loaded(map, got.from, downloadMs)
    }

    /** A downloaded map, where it came from, and the version of the ready-made file if it was one. */
    private class Download(val text: String, val from: String, val etag: String?)

    /** In [AreaRequests]' order: the ready-made file, Pistio's server, the public OpenStreetMap servers. */
    private fun download(info: ResortInfo): Download {
        (fromFiles(info, null) as? FileAnswer.Map)?.let { return Download(it.text, "file", it.etag) }
        fromPistio(info)?.let { return Download(it, "server", null) }
        Diag.log("area", "server_miss", mapOf("id" to info.id), "warn")
        return Download(overpass(AreaRequests.query(info), AreaRequests.AREA_TIMEOUT_S), "overpass", null)
    }

    private sealed interface FileAnswer {
        class Map(val text: String, val etag: String?) : FileAnswer
        data object Unchanged : FileAnswer
        data object NoFile : FileAnswer
        data object Failed : FileAnswer
    }

    /** The ready-made map ([MapFiles]), only if it isn't the version the phone has. */
    private fun fromFiles(info: ResortInfo, etag: String?): FileAnswer {
        val url = MapFiles.url(info.id) ?: return FileAnswer.NoFile
        if (Connectivity.forcedOffline) return FileAnswer.Failed
        return runCatching {
            val conn = connect(url, 5_000, AreaRequests.FILE_TIMEOUT_S)
            conn.useCaches = false
            if (etag != null) conn.setRequestProperty("If-None-Match", etag)
            when (conn.responseCode) {
                200 -> conn.text().takeIf(AreaRequests::isMap)?.let { FileAnswer.Map(it, conn.getHeaderField("ETag")) } ?: FileAnswer.Failed
                304 -> FileAnswer.Unchanged
                404 -> FileAnswer.NoFile
                else -> FileAnswer.Failed
            }
        }.getOrDefault(FileAnswer.Failed)
    }

    private fun fromPistio(info: ResortInfo): String? = if (Connectivity.forcedOffline) null else runCatching {
        val call = AreaRequests.server(info)
        val conn = connect(PistioServer.BASE + call.path, 5_000, call.timeoutS)
        conn.post(call.body.orEmpty(), "application/json")
        if (conn.responseCode == 200) conn.text().takeIf(AreaRequests::isMap) else null
    }.getOrNull()

    /** Asks the public servers in turn, twice, waiting a little when they're busy (blocking; call off the main thread). */
    fun overpass(query: String, timeoutS: Int = AreaRequests.QUESTION_TIMEOUT_S): String {
        if (Connectivity.forcedOffline) throw NoMap(LoadProblem.OFFLINE)
        val body = AreaRequests.publicBody(query)
        var last: Exception = NoMap(LoadProblem.BUSY)
        repeat(AreaRequests.ROUNDS) { round ->
            if (round > 0) Thread.sleep(AreaRequests.PAUSE_S * 1000L)
            for (server in AreaRequests.publicServers) {
                try {
                    val conn = connect(server, 20_000, timeoutS)
                    conn.setRequestProperty("Accept", "application/json")
                    conn.post(body, "application/x-www-form-urlencoded")
                    if (conn.responseCode == 200) conn.text().takeIf(AreaRequests::isMap)?.let { return it }
                    last = NoMap(LoadProblem.BUSY)
                } catch (e: Exception) {
                    last = e
                }
            }
        }
        throw last
    }

    private fun connect(url: String, connectMs: Int, timeoutS: Int) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = connectMs
        readTimeout = timeoutS * 1000
        setRequestProperty("User-Agent", USER_AGENT)
    }

    private fun HttpURLConnection.post(body: String, type: String) {
        requestMethod = "POST"
        doOutput = true
        setRequestProperty("Content-Type", type)
        outputStream.use { it.write(body.toByteArray()) }
    }

    private fun HttpURLConnection.text(): String = inputStream.bufferedReader().use { it.readText() }

    /**
     * A saved map a week old, or from before the maps had what this version shows: looks for a newer one, quietly.
     * Explored from afar it shows at once; at the ski area it shows the next time the area opens.
     */
    private fun refreshIfOld(info: ResortInfo) {
        val id = info.id
        val file = fileOf(id)
        val savedAt = file.takeIf { it.exists() }?.let { it.lastModified() / 1000.0 }
        if (!area { refreshDue(id, savedAt, Connectivity.isOnline, Time.now()) }) return
        fun log(result: String, level: String = "info") = Diag.log("area", "refresh", mapOf("id" to id, "result" to result), level)
        scope.launch(Dispatchers.IO) {
            val found = when (val a = fromFiles(info, area { etag(id) })) {
                is FileAnswer.Map -> a
                FileAnswer.Unchanged -> { area { unchanged(id, Time.now()) }; log("same"); return@launch }
                FileAnswer.NoFile -> fromPistio(info)?.let { FileAnswer.Map(it, null) }
                FileAnswer.Failed -> null
            } ?: run { log("failed", "warn"); return@launch }
            // Only a map that opens and has slopes or lifts replaces the saved one.
            val map = runCatching { build(id, info.name, found.text) }.getOrNull()?.takeIf { it.ways.isNotEmpty() }
            if (map == null || !file.writeWhole(found.text)) { log("unusable", "warn"); return@launch }
            withContext(Dispatchers.Main) { area { refreshed(info, map, found.etag, inUse(), Time.now()) } }
            log("new")
        }
    }

    /** No map, and [why]. */
    class NoMap(val why: LoadProblem) : IOException(why.name.lowercase())

    companion object {
        const val USER_AGENT = "Pistio-Android/1.0.0 (support@pistioapp.com)"
        /** Between quiet retries of an area whose map servers were busy. Debug builds can shorten it (tests). */
        @Volatile var busyRetryMs = (AreaMaps.RETRY_EVERY * 1000).toLong()
        /** Debug hook: the next N area loads fail as "busy". */
        @Volatile var forceBusyLoads = 0

        private fun problem(e: Exception): LoadProblem = when (e) {
            is NoMap -> e.why
            is java.net.SocketTimeoutException -> LoadProblem.TIMED_OUT
            is java.net.ConnectException -> LoadProblem.UNREACHABLE
            is java.net.UnknownHostException -> LoadProblem.OFFLINE
            is IOException -> LoadProblem.NO_ANSWER
            else -> LoadProblem.UNREADABLE
        }
    }
}

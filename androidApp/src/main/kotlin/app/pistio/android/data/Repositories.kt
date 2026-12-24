package app.pistio.android.data

import kotlinx.coroutines.flow.first
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import app.pistio.core.PistioJson
import app.pistio.core.Time
import app.pistio.core.TrackPoint
import app.pistio.core.activity.ActivityKind
import app.pistio.core.activity.DaySummary
import app.pistio.core.activity.Logbook
import app.pistio.core.activity.SkiDay
import app.pistio.core.community.Contribution
import app.pistio.core.community.ContributionBook
import app.pistio.core.importing.ImportFile
import app.pistio.core.importing.ImportItemResult
import app.pistio.core.importing.ImportStatus
import app.pistio.core.importing.TrackImporter
import app.pistio.core.map.MapFiles
import app.pistio.core.map.OsmImporter
import app.pistio.core.map.ResortInfo
import app.pistio.core.map.ResortMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Day index plus one JSON file per day (full points), so 15 seasons stay fast to list. The day files are the truth: a day
 * missing from the index is listed again from its file. All writes go one at a time, whole or not at all.
 */
class LogbookRepository(filesDir: File, private val scope: CoroutineScope) {
    private val dir = File(filesDir, "logbook").apply { mkdirs() }
    private val index = File(dir, "index.json")
    private val _days = MutableStateFlow<List<DaySummary>>(emptyList())
    val days: StateFlow<List<DaySummary>> = _days.asStateFlow()
    /** The backup follows what the skier adds and deletes here ([DayBackupStore]). Called on the main thread. */
    var onAdded: (List<DaySummary>) -> Unit = {}
    var onDeleted: (DaySummary) -> Unit = {}

    private val lock = Mutex()
    private var loaded = false

    init { scope.launch { ready() } }

    /** Waits until the index was read. */
    suspend fun ready() = lock.withLock { load() }

    /** Inside [lock], before anything else: writing the index first would hide the days not read yet. */
    private suspend fun load() {
        if (loaded) return
        _days.value = withContext(Dispatchers.IO) {
            val text = if (index.exists()) runCatching { index.readText() }.getOrNull() else null
            val saved = text?.let { runCatching { PistioJson.decodeSummaries(it) }.getOrNull() }
            val known = saved.orEmpty().map { it.id }.toSet()
            val found = dir.listFiles().orEmpty()
                .filter { it.name.endsWith(".json") && it.name != index.name && it.name.removeSuffix(".json") !in known }
                .mapNotNull { f -> runCatching { DaySummary.of(PistioJson.decodeDay(f.readText())) }.getOrNull() }
            val all = (saved.orEmpty() + found).sortedByDescending { it.start }
            val broken = index.exists() && saved == null
            if (broken || found.isNotEmpty()) {
                app.pistio.android.Diag.log("logbook", "index_repaired", mapOf("unreadable" to broken, "recovered" to found.size), "warn")
                index.writeWhole(PistioJson.encodeSummaries(all))
            }
            all
        }
        loaded = true
    }

    private suspend fun set(list: List<DaySummary>) {
        _days.value = list.sortedByDescending { it.start }
        val snapshot = _days.value
        withContext(Dispatchers.IO) { index.writeWhole(PistioJson.encodeSummaries(snapshot)) }
    }

    /** The day's file as it is on disk (JSON). */
    fun file(id: String) = File(dir, "$id.json")

    val fingerprints: Set<String> get() = _days.value.map { it.fingerprint }.toSet()

    /** Files new days. False when one couldn't be saved: the caller keeps its copy and tries again. */
    suspend fun add(new: List<SkiDay>): Boolean {
        val added = mutableListOf<DaySummary>()
        var ok = true
        lock.withLock {
            load()
            var list = _days.value
            for (d in new) {
                if (list.any { it.fingerprint == d.fingerprint }) continue
                val summary = withContext(Dispatchers.IO) {
                    // A recording started again after a restart continues the day (and the run) it was cut from.
                    val prev = Logbook.continued(list, d)
                        ?.let { p -> runCatching { PistioJson.decodeDay(file(p.id).readText()) }.getOrNull() }
                    val full = if (prev != null) Logbook.join(prev, d) else d
                    if (file(full.id).writeWhole(PistioJson.encodeDay(full))) DaySummary.of(full) else null
                }
                if (summary == null) { ok = false; continue }
                list = list.filter { it.id != summary.id } + summary
                added += summary
            }
            if (added.isNotEmpty()) set(list)
        }
        if (added.isNotEmpty()) withContext(Dispatchers.Main.immediate) { onAdded(added) }
        return ok
    }

    /** A day from the backup, exactly as it was saved (replaces a shorter version of itself). */
    suspend fun restore(d: SkiDay): Boolean = lock.withLock {
        load()
        val summary = withContext(Dispatchers.IO) { if (file(d.id).writeWhole(PistioJson.encodeDay(d))) DaySummary.of(d) else null }
            ?: return@withLock false
        set(_days.value.filter { it.id != d.id } + summary)
        true
    }

    suspend fun day(id: String): SkiDay? = withContext(Dispatchers.IO) {
        runCatching { PistioJson.decodeDay(file(id).readText()) }.getOrNull()
    }

    fun delete(id: String) {
        val gone = _days.value.firstOrNull { it.id == id } ?: return
        // Off the list at once; the files follow.
        _days.update { list -> list.filter { it.id != id } }
        onDeleted(gone)
        scope.launch { remove(id) }
    }

    /** Takes a day off this phone without telling the backup (it was deleted on another phone). */
    suspend fun remove(id: String) = lock.withLock {
        load()
        withContext(Dispatchers.IO) { file(id).delete() }
        set(_days.value.filter { it.id != id })
    }

    /**
     * Re-derive stats for every day with the current algorithms; original points untouched. Days in [map]'s ski
     * area also get their lift queues measured again. A day that can't be read stays as it is.
     */
    suspend fun recomputeAll(map: ResortMap? = null) {
        ready()
        for (id in _days.value.map { it.id }) lock.withLock {
            // Deleted meanwhile.
            if (_days.value.none { it.id == id }) return@withLock
            val fresh = withContext(Dispatchers.Default) {
                val day = runCatching { PistioJson.decodeDay(file(id).readText()) }.getOrNull()?.recomputed()
                    ?.let { if (map != null) it.withLiftQueues(map) else it } ?: return@withContext null
                if (file(id).writeWhole(PistioJson.encodeDay(day))) DaySummary.of(day) else null
            } ?: return@withLock
            _days.update { list -> list.map { if (it.id == id) fresh else it } }
        }
        lock.withLock { set(_days.value) }
    }

    /** Writes every day as GPX into [target] (a folder chosen by the user). */
    suspend fun exportAll(context: Context, target: Uri): Int = withContext(Dispatchers.IO) {
        val folder = DocumentFile.fromTreeUri(context, target) ?: return@withContext 0
        var n = 0
        for (s in _days.value) {
            val day = day(s.id) ?: continue
            val name = java.time.Instant.ofEpochMilli((s.start * 1000).toLong()).toString().replace(':', '-')
            val file = folder.createFile("application/gpx+xml", "$name.gpx") ?: continue
            context.contentResolver.openOutputStream(file.uri)?.use { it.write(Logbook.toGpx(day).toByteArray()) }
            n++
        }
        n
    }
}

data class ImportState(
    val isImporting: Boolean = false,
    val processed: Int = 0,
    val total: Int = 0,
    val results: List<ImportItemResult> = emptyList(),
) {
    val imported: Int get() = results.sumOf { it.dayCount }
    val duplicates: Int get() = results.count { it.status == ImportStatus.DUPLICATE }
    val failed: Int get() = results.count { it.status == ImportStatus.FAILED }
}

/** Bulk import of hundreds of .skiz/.gpx files in batches, off the main thread. */
class ImportRepository(private val context: Context, private val logbook: LogbookRepository, private val scope: CoroutineScope) {
    private val _state = MutableStateFlow(ImportState())
    val state: StateFlow<ImportState> = _state.asStateFlow()
    private val inbox = File(context.filesDir, "inbox").apply { mkdirs() }

    fun importUris(uris: List<Uri>) = scope.launch {
        val files = withContext(Dispatchers.IO) { uris.mapNotNull(::copyToInbox) }
        run(files)
    }

    /** A folder picked with OpenDocumentTree: scanned recursively for track files. */
    fun importTree(tree: Uri) = scope.launch {
        val files = withContext(Dispatchers.IO) {
            val root = DocumentFile.fromTreeUri(context, tree) ?: return@withContext emptyList()
            val found = mutableListOf<Uri>()
            fun walk(d: DocumentFile) {
                for (f in d.listFiles()) {
                    if (f.isDirectory) walk(f)
                    else if (f.name?.substringAfterLast('.')?.lowercase() in setOf("gpx", "skiz")) found += f.uri
                }
            }
            walk(root)
            found.mapNotNull(::copyToInbox)
        }
        run(files)
    }

    fun retryFailed() = scope.launch {
        val failed = _state.value.results.filter { it.status == ImportStatus.FAILED }.map { it.fileName }.toSet()
        _state.update { s -> s.copy(results = s.results.filterNot { it.fileName in failed }) }
        run(failed.map { File(inbox, it) }.filter { it.exists() })
    }

    fun clear() = _state.update { ImportState() }

    private fun copyToInbox(uri: Uri): File? = runCatching {
        val name = displayName(uri) ?: "track-${System.nanoTime()}"
        val dest = File(inbox, name)
        context.contentResolver.openInputStream(uri)!!.use { input -> dest.outputStream().use { input.copyTo(it) } }
        dest
    }.getOrNull()

    private fun displayName(uri: Uri): String? =
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: uri.lastPathSegment?.substringAfterLast('/')

    private suspend fun run(files: List<File>) {
        if (files.isEmpty()) return
        _state.update { it.copy(isImporting = true, processed = 0, total = files.size) }
        val importer = TrackImporter()
        for (batch in files.chunked(10)) {
            val known = logbook.fingerprints
            val results = withContext(Dispatchers.Default) {
                importer.importFiles(batch.map { ImportFile(it.name, it.readBytes()) }, known, Time.now())
            }
            for (r in results) {
                val saved = logbook.add(r.days)
                if (saved && r.status != ImportStatus.FAILED) File(inbox, r.fileName).delete() // keep failures for retry
            }
            _state.update { it.copy(processed = it.processed + batch.size, results = it.results + results.map { r -> r.withoutPoints() }) }
        }
        _state.update { it.copy(isImporting = false) }
    }
}

/** Downloads OpenStreetMap piste/lift data, caches it for offline use and builds the graph. */
class ResortRepository(context: Context, private val scope: CoroutineScope) {
    private val appContext = context.applicationContext
    /** I'm at the open area or recording a day: its map isn't swapped under me. */
    var inUse: () -> Boolean = { false }
    private val dir = File(context.filesDir, "resorts").apply { mkdirs() }
    private val downloadedFile = File(dir, "downloaded.json")

    /** This area's slopes and lifts are on the phone: it opens, routes and guides with no signal. */
    fun isSaved(id: String): Boolean = File(dir, "$id.json").exists()

    private val _current = MutableStateFlow<ResortMap?>(null)
    val current: StateFlow<ResortMap?> = _current.asStateFlow()
    private val _info = MutableStateFlow<ResortInfo?>(null)
    val info: StateFlow<ResortInfo?> = _info.asStateFlow()
    private val _downloaded = MutableStateFlow(
        runCatching { PistioJson.decodeResorts(downloadedFile.readText()) }.getOrDefault(emptyList()),
    )
    val downloaded: StateFlow<List<ResortInfo>> = _downloaded.asStateFlow()
    val loading = MutableStateFlow(false)
    /** The area being opened, for "Loading Paganella…". */
    val loadingName = MutableStateFlow<String?>(null)
    val error = MutableStateFlow<String?>(null)
    /** When the current load started: after ~20 s the chip says it's slow and offers to try again. */
    val loadingSince = MutableStateFlow<Long?>(null)
    /** The area that failed to open last, for "Try again". */
    val failed = MutableStateFlow<ResortInfo?>(null)
    private var pending: ResortInfo? = null
    private var loadSeq = 0
    /**
     * The map servers were busy (or didn't answer) for this area: "Map servers are busy. We'll keep trying X." and a
     * quiet retry every [busyRetryMs] while it's still the area picked and the app is on screen, [BUSY_TRIES] at most.
     */
    val busy = MutableStateFlow<ResortInfo?>(null)
    private var busyJob: kotlinx.coroutines.Job? = null
    private var busyTries = 0
    private var busyId: String? = null

    private fun stopBusy() { busyJob?.cancel(); busyJob = null; busy.value = null }

    private fun isBusy(e: Exception) = e is OverpassBusy || e is java.net.SocketTimeoutException || e is java.net.ConnectException

    private fun scheduleBusyRetry(info: ResortInfo, onLoaded: (ResortInfo) -> Unit) {
        if (busyId != info.id) { busyId = info.id; busyTries = 0 }
        if (busyTries >= BUSY_TRIES) {
            busy.value = null
            app.pistio.android.Diag.log("area", "busy_gave_up", mapOf("id" to info.id, "tries" to busyTries), "warn")
            return
        }
        busyTries++
        busy.value = info
        val seq = loadSeq
        app.pistio.android.Diag.log("area", "busy_retry_scheduled", mapOf("id" to info.id, "try" to busyTries))
        busyJob?.cancel()
        busyJob = scope.launch {
            kotlinx.coroutines.delay(busyRetryMs)
            // On screen only: no polling in the background (it resumes when the app comes back).
            withContext(Dispatchers.Main) {
                androidx.lifecycle.ProcessLifecycleOwner.get().lifecycle.currentStateFlow
                    .first { it.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED) }
            }
            // Another area picked, or this one left, meanwhile: nothing to retry.
            if (seq != loadSeq || failed.value?.id != info.id) { busy.value = null; return@launch }
            select(info, retrying = true, onLoaded = onLoaded)
        }
    }

    /** "Try again" on a slow or failed area: starts over. */
    fun retry() {
        val info = failed.value ?: pending?.takeIf { loadingName.value != null } ?: return
        app.pistio.android.Diag.log("area", "retry", mapOf("id" to info.id, "name" to info.name,
            "waited" to loadingSince.value?.let { (System.currentTimeMillis() - it) / 1000 }))
        select(info)
    }
    /** Areas opened lately, ready to show again at once (panning back and forth). */
    private val recent = object : LinkedHashMap<String, ResortMap>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ResortMap>?) = size > 4
    }

    /** Public Overpass instances, tried in order. Production should use Pistio's own data service. */
    private val endpoints = listOf(
        "https://overpass-api.de/api/interpreter",
        "https://maps.mail.ru/osm/tools/overpass/api/interpreter",
        "https://overpass.kumi.systems/api/interpreter",
    )

    /**
     * [id]'s map if it's on the phone (open, lately opened, or saved): never downloaded. For the lift-base
     * geofences, armed from the background.
     */
    suspend fun cached(id: String, name: String): ResortMap? {
        _current.value?.takeIf { it.id == id }?.let { return it }
        synchronized(recent) { recent[id] }?.let { return it }
        val file = File(dir, "$id.json")
        if (!file.exists()) return null
        return runCatching { withContext(Dispatchers.IO) { OsmImporter.build(id, name, file.readText(), skiAreas = SkiAreas.catalog(appContext)).prepared() } }.getOrNull()
            ?.takeIf { it.ways.isNotEmpty() }?.also { m -> synchronized(recent) { recent[id] = m } }
    }

    private val keeping = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** An event I'm going to is here: its map comes down now, quietly, so it opens with no signal when I'm there. */
    suspend fun keep(info: ResortInfo) {
        if (isSaved(info.id) || !Connectivity.isOnline || !keeping.add(info.id)) return
        try {
            val loaded = withContext(Dispatchers.IO) { load(info) }
            app.pistio.android.Diag.log("area", "kept", mapOf("id" to info.id, "source" to loaded.source, "downloadMs" to loaded.downloadMs))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            app.pistio.android.Diag.log("area", "keep_failed", mapOf("id" to info.id, "why" to describe(e)), "warn")
        } finally {
            keeping.remove(info.id)
        }
    }

    /** Left the ski area: the map closes until the next one. */
    fun close() { _current.value = null; _info.value = null; stopBusy(); failed.value = null }

    /** Left the area: a map still loading is not shown when it arrives (it's kept for later). */
    fun cancelLoading() {
        if (busy.value != null) { stopBusy(); failed.value = null; loadSeq++ }
        if (!loading.value) return
        loadSeq++
        pending = null
        loading.value = false
        loadingName.value = null
        loadingSince.value = null
    }

    fun select(info: ResortInfo, forceRefresh: Boolean = false, retrying: Boolean = false, onLoaded: (ResortInfo) -> Unit = {}) = scope.launch {
        if (!retrying) { busyJob?.cancel(); busyJob = null; if (busyId != info.id) busyTries = 0 }
        if (!forceRefresh) synchronized(recent) { recent[info.id] }?.let { map ->
            app.pistio.android.Diag.log("area", "load", mapOf("id" to info.id, "source" to "memory", "ms" to 0))
            failed.value = null
            _current.value = map
            _info.value = info
            onLoaded(info)
            refreshIfOld(info)
            return@launch
        }
        loading.value = true
        loadingName.value = info.name
        val t0 = System.currentTimeMillis()
        loadingSince.value = t0
        pending = info
        failed.value = null
        val seq = ++loadSeq
        error.value = null
        var source = "disk"
        var downloadMs = 0L
        try {
            val map = withContext(Dispatchers.IO) {
                if (forceBusyLoads > 0) { forceBusyLoads--; throw OverpassBusy() } // debug hook (tests)
                val loaded = load(info, fresh = forceRefresh)
                source = loaded.source
                downloadMs = loaded.downloadMs
                loaded.map
            }
            if (map.ways.isEmpty()) throw IllegalStateException("no slopes or lifts found here")
            synchronized(recent) { recent[info.id] = map }
            // Cancelled (I left the area, or another one was asked for since): kept for later, not shown.
            if (seq != loadSeq) {
                app.pistio.android.Diag.log("area", "load_dropped", mapOf("id" to info.id))
                return@launch
            }
            app.pistio.android.Diag.log("area", "load", mapOf("id" to info.id, "name" to info.name, "source" to source,
                "downloadMs" to downloadMs, "ms" to System.currentTimeMillis() - t0, "ways" to map.ways.size))
            _current.value = map
            _info.value = info
            busy.value = null
            busyTries = 0
            onLoaded(info)
            refreshIfOld(info)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            error.value = texts.couldntLoad + " ${info.name}. ${describe(e)}"
            failed.value = info
            if (seq == loadSeq && isBusy(e)) scheduleBusyRetry(info, onLoaded) else busy.value = null
            app.pistio.android.Diag.error("area", "load_failed", e, mapOf("id" to info.id, "name" to info.name, "source" to source,
                "ms" to System.currentTimeMillis() - t0))
        } finally {
            if (seq == loadSeq) {
                loading.value = false
                loadingName.value = null
                loadingSince.value = null
            }
        }
    }

    /**
     * The ski area a past day was skied in, for the Logbook: the open one if the day is in it, else one already in
     * memory or on this phone, else downloaded once (≈ 7 × 7 km around the day's first fix). The open map stays as it is.
     */
    suspend fun mapContaining(c: app.pistio.core.Coordinate): ResortMap? {
        val near = { m: ResortMap -> m.boundingBox?.expanded(2000.0)?.contains(c) == true }
        _current.value?.takeIf(near)?.let { return it }
        synchronized(recent) { recent.values.firstOrNull(near) }?.let { return it }
        val info = (_downloaded.value + ResortInfo.presets).firstOrNull { it.box.contains(c) } ?: ResortInfo.around(c)
        synchronized(recent) { recent[info.id] }?.let { return it }
        return try {
            // An area known to have no slopes or lifts isn't downloaded again for every day skied there.
            val map = withContext(Dispatchers.IO) { load(info, emptyIsFine = true).map }
            if (map.ways.isEmpty()) return null
            synchronized(recent) { recent[info.id] = map }
            app.pistio.android.Diag.log("area", "load_for_day", mapOf("id" to info.id))
            map
        } catch (e: Exception) {
            app.pistio.android.Diag.error("area", "load_for_day_failed", e, mapOf("id" to info.id))
            null
        }
    }

    private class Loaded(val map: ResortMap, val source: String, val downloadMs: Long)

    /**
     * The area's map from this phone, else downloaded and saved. Only a map that opens is ever saved, and a saved one
     * that doesn't open any more is thrown away and downloaded again. Blocking: call it off the main thread.
     */
    private fun load(info: ResortInfo, fresh: Boolean = false, emptyIsFine: Boolean = false): Loaded {
        val file = File(dir, "${info.id}.json")
        if (!fresh && file.exists()) {
            val text = file.readText()
            try {
                val map = OsmImporter.build(info.id, info.name, text, skiAreas = SkiAreas.catalog(appContext)).prepared()
                if (emptyIsFine || map.ways.isNotEmpty()) return Loaded(map, "disk", 0)
            } catch (e: Exception) {
                app.pistio.android.Diag.error("area", "saved_map_unusable", e, mapOf("id" to info.id, "bytes" to file.length()))
                file.delete()
            }
        }
        val t = System.currentTimeMillis()
        val (text, source, etag) = download(info)
        val downloadMs = System.currentTimeMillis() - t
        val map = OsmImporter.build(info.id, info.name, text, skiAreas = SkiAreas.catalog(appContext)).prepared()
        // An answer with nothing in it never replaces a map I have.
        if ((map.ways.isNotEmpty() || !file.exists()) && file.writeWhole(text)) {
            checked(info.id, etag)
            if (_downloaded.value.none { it.id == info.id }) {
                _downloaded.value = _downloaded.value + info
                downloadedFile.writeWhole(PistioJson.encodeResorts(_downloaded.value))
            }
        }
        return Loaded(map, source, downloadMs)
    }

    /** A downloaded map, where it came from, and the version of the ready-made file if it was one. */
    private data class Download(val text: String, val from: String, val etag: String?)

    /** The area's ready-made file first, then Pistio's server; the public OpenStreetMap servers are the last resort. */
    private fun download(info: ResortInfo): Download {
        (fromFiles(info, null) as? FileAnswer.Map)?.let { return Download(it.text, "file", it.etag) }
        val query = OsmImporter.overpassQuery(info.box)
        fromPistio(info, query)?.let { return Download(it, "server", null) }
        app.pistio.android.Diag.log("area", "server_miss", mapOf("id" to info.id), "warn")
        return Download(overpass(query, 180_000), "overpass", null)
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
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 5_000
            conn.readTimeout = 15_000
            conn.useCaches = false
            conn.setRequestProperty("User-Agent", USER_AGENT)
            if (etag != null) conn.setRequestProperty("If-None-Match", etag)
            when (conn.responseCode) {
                200 -> conn.inputStream.bufferedReader().use { it.readText() }.takeIf { it.startsWith("{") }
                    ?.let { FileAnswer.Map(it, conn.getHeaderField("ETag")) } ?: FileAnswer.Failed
                304 -> FileAnswer.Unchanged
                404 -> FileAnswer.NoFile
                else -> FileAnswer.Failed
            }
        }.getOrDefault(FileAnswer.Failed)
    }

    private val versionsFile = File(dir, "versions.json")
    @Volatile private var versions = MapFiles.decode(runCatching { versionsFile.readText() }.getOrNull())

    @Synchronized private fun checked(id: String, etag: String?) {
        versions = versions.checked(id, etag, Time.now())
        versionsFile.writeWhole(MapFiles.encode(versions))
    }

    /** When a newer map was last looked for without an answer. */
    private val lookedAt = java.util.concurrent.ConcurrentHashMap<String, Double>()

    /**
     * A saved map a week old, or from before the maps had what this version shows: looks for a newer one, quietly.
     * Explored from afar it shows at once; at the ski area the map stays as it is (a route may be running on it) and
     * the new one shows the next time the area opens.
     */
    private fun refreshIfOld(info: ResortInfo) {
        val id = info.id
        val file = File(dir, "$id.json")
        val now = Time.now()
        if (!Connectivity.isOnline || !file.exists() || !versions.due(id, file.lastModified() / 1000.0, now) ||
            now - (lookedAt[id] ?: 0.0) < MapFiles.RETRY_AFTER) return
        lookedAt[id] = now
        fun log(result: String, level: String = "info") = app.pistio.android.Diag.log("area", "refresh", mapOf("id" to id, "result" to result), level)
        scope.launch(Dispatchers.IO) {
            val etag = versions.etag(id)
            val found = when (val a = fromFiles(info, etag)) {
                is FileAnswer.Map -> a
                FileAnswer.Unchanged -> { checked(id, etag); log("same"); return@launch }
                FileAnswer.NoFile -> fromPistio(info, OsmImporter.overpassQuery(info.box))?.let { FileAnswer.Map(it, null) }
                FileAnswer.Failed -> null
            } ?: run { log("failed", "warn"); return@launch }
            // Only a map that opens and has slopes or lifts replaces the saved one.
            val map = runCatching { OsmImporter.build(id, info.name, found.text, skiAreas = SkiAreas.catalog(appContext)).prepared() }.getOrNull()?.takeIf { it.ways.isNotEmpty() }
            if (map == null || !file.writeWhole(found.text)) { log("unusable", "warn"); return@launch }
            checked(id, found.etag)
            synchronized(recent) { if (recent.containsKey(id)) recent[id] = map }
            withContext(Dispatchers.Main) { if (_info.value?.id == id && !loading.value && !inUse()) _current.value = map }
            log("new")
        }
    }

    private fun fromPistio(info: ResortInfo, query: String): String? = if (Connectivity.forcedOffline) null else runCatching {
        val b = info.box
        val body = kotlinx.serialization.json.buildJsonObject {
            put("id", kotlinx.serialization.json.JsonPrimitive(info.id))
            put("name", kotlinx.serialization.json.JsonPrimitive(info.name))
            put("bbox", kotlinx.serialization.json.JsonArray(listOf(b.minLatitude, b.minLongitude, b.maxLatitude, b.maxLongitude).map { kotlinx.serialization.json.JsonPrimitive(it) }))
            put("query", kotlinx.serialization.json.JsonPrimitive(query))
        }.toString()
        val conn = URL("${PistioServer.BASE}/api/area").openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.connectTimeout = 5_000
        conn.readTimeout = 60_000 // a big area built on a busy Overpass takes a while; the fallback is no faster
        conn.doOutput = true
        conn.setRequestProperty("User-Agent", USER_AGENT)
        conn.setRequestProperty("Content-Type", "application/json")
        conn.outputStream.use { it.write(body.toByteArray()) }
        if (conn.responseCode != 200) return@runCatching null
        conn.inputStream.bufferedReader().use { it.readText() }.takeIf { it.trimStart().startsWith("{") }
    }.getOrNull()

    /** Runs an Overpass query on the public endpoints in turn, twice, backing off when servers are busy
     *  (blocking; call off the main thread). */
    fun overpass(query: String, readTimeout: Int = 30_000): String {
        if (Connectivity.forcedOffline) throw java.io.IOException("offline (debug.pistio.offline)")
        val body = "data=" + URLEncoder.encode(query, "UTF-8")
        var last: Exception = OverpassBusy()
        repeat(2) { attempt ->
            if (attempt > 0) Thread.sleep(4_000)
            for (endpoint in endpoints) {
                try {
                    val conn = URL(endpoint).openConnection() as HttpURLConnection
                    conn.requestMethod = "POST"
                    conn.connectTimeout = 20_000
                    conn.readTimeout = readTimeout // big linked areas (Campiglio–Folgarida–Pinzolo) take a while
                    conn.doOutput = true
                    conn.setRequestProperty("User-Agent", USER_AGENT)
                    conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                    conn.setRequestProperty("Accept", "application/json")
                    conn.outputStream.use { it.write(body.toByteArray()) }
                    if (conn.responseCode == 200) {
                        val text = conn.inputStream.bufferedReader().use { it.readText() }
                        if (text.trimStart().startsWith("{")) return text
                    }
                    last = OverpassBusy()
                } catch (e: Exception) {
                    last = e
                }
            }
        }
        throw last
    }

    class OverpassBusy : Exception("busy")

    companion object {
        const val USER_AGENT = "Pistio-Android/1.0.0 (support@pistioapp.com)"
        const val BUSY_TRIES = 10
        /** Between quiet retries of an area whose map servers were busy. Debug builds can shorten it (tests). */
        @Volatile var busyRetryMs = 60_000L
        /** Debug hook: the next N area loads fail as "busy". */
        @Volatile var forceBusyLoads = 0

        /** Words for people, not exception class names. */
        fun describe(e: Exception): String = when (e) {
            is OverpassBusy -> texts.theMapServerIsBusy
            is java.net.UnknownHostException, is java.net.ConnectException -> texts.youreOfflineConnectToThe
            is java.net.SocketTimeoutException -> texts.theMapServerTookToo
            is IllegalStateException -> texts.noSlopesOrLiftsWere
            is java.io.IOException -> texts.theMapServerDidntAnswer
            else -> texts.somethingWentWrongReadingThe
        }
    }
}

/** Community reports and map corrections made or received on this phone. */
class ContributionRepository(filesDir: File, private val scope: CoroutineScope) {
    private val file = File(filesDir, "community/contributions.json").apply { parentFile?.mkdirs() }
    private val book = ContributionBook(runCatching { PistioJson.decodeContributions(file.readText()) }.getOrDefault(emptyList()))
    private val _all = MutableStateFlow(book.all)
    val all: StateFlow<List<Contribution>> = _all.asStateFlow()

    // Above init, which already writes: declared below it, it is still null then and the app crashes at launch.
    private val writer = Dispatchers.IO.limitedParallelism(1)

    init { change { refresh(Time.now()) } }

    fun pending(resortId: String?) = book.pending(resortId)
    fun activeReports(resortId: String?) = book.activeReports(resortId)
    fun forResort(resortId: String?) = book.forResort(resortId)

    fun submit(c: Contribution) {
        app.pistio.android.Diag.log("contribute", "submit", mapOf("kind" to c.kind.name, "way" to c.wayId))
        change { submit(c, Time.now()) }
        onSubmit(c)
    }
    fun confirm(id: String, user: String) = change { confirm(id, user, Time.now()) }
    /** Takes back a "not here" or a slope I added: as if it was never said. */
    fun remove(c: Contribution) = change { remove(c.id) }
    /** The slopes and lifts I added that [track] has now been down or up: on my map from here on. */
    suspend fun drawAdded(track: List<app.pistio.core.TrackPoint>, map: ResortMap) {
        val mine = _all.value
        if (app.pistio.core.community.MapFixes.waiting(mine, map.id).isEmpty()) return
        val drawn = kotlinx.coroutines.withContext(Dispatchers.Default) { app.pistio.core.community.MapFixes.drawn(mine, track, map) }
        for (c in drawn) {
            if (_all.value.none { it.id == c.id }) continue // taken back meanwhile
            change { replace(c, Time.now()) }
            val m = app.pistio.core.community.MapFixes.missing(c)
            app.pistio.android.Diag.log("map_fix", "drawn", mapOf("lift" to m?.lift, "points" to m?.line?.size,
                "length" to m?.line?.let { app.pistio.core.Geo.pathLength(it).toInt() }))
            onSubmit(c)
        }
    }
    fun dispute(id: String, user: String) = change { dispute(id, user, Time.now()) }
    /** What [user] says about a slope or lift that may be closed for good. */
    fun closedForGood(way: app.pistio.core.map.MapWay, answer: app.pistio.core.community.ClosedAnswer, map: ResortMap, user: String) =
        change { app.pistio.core.community.ClosedForGood.say(answer, way, map, this, user, Time.now()) }

    /** Every report or correction made on this phone. */
    var onSubmit: (Contribution) -> Unit = {}

    private val pacer = app.pistio.core.community.ReportPacer()
    private var syncing = false

    /**
     * Runs right after each friends poll (see ReportPacer): waiting votes go at once, the resort's reports come down
     * at most once a minute and only while the app is on screen.
     */
    suspend fun syncReports(map: ResortMap, currentUser: () -> String, server: PistioServer, foreground: Boolean) {
        if (syncing) return
        syncing = true
        try { exchangeReports(map, currentUser, server, foreground) } finally { syncing = false }
    }

    private suspend fun exchangeReports(map: ResortMap, currentUser: () -> String, server: PistioServer, foreground: Boolean) {
        val user = currentUser()
        book.refresh(Time.now())
        if (book.all != _all.value) change {}
        if (!server.hasSession) return
        suspend fun exchange(vote: app.pistio.core.community.WayVote?): Boolean {
            val start = android.os.SystemClock.elapsedRealtime()
            fun elapsed() = (android.os.SystemClock.elapsedRealtime() - start).toInt()
            try {
                val body = server.wayReports(map.id, vote)
                if (book.mergeReports(body, map, user, vote, Time.now(), elapsed())) change {}
                return true
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (vote != null) book.retryLater(vote, PistioServer.status(e), Time.now())
                book.diagnostics.failed(vote, PistioServer.status(e), (e as? PistioServer.Error)?.code ?: "transport", elapsed())
                return false
            } finally { logEvents() }
        }
        var received = false
        for (vote in book.nextVotes(map.id, user, Time.now())) {
            if (user != currentUser()) return
            if (exchange(vote)) received = true
        }
        // Said from home about a ski area that isn't open any more: the answer isn't about this map.
        for (vote in book.nextVotesElsewhere(map.id, user, Time.now())) {
            if (user != currentUser()) return
            try {
                server.wayReports(vote.area, vote)
                change { delivered(vote, Time.now()) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                book.retryLater(vote, PistioServer.status(e), Time.now())
            }
        }
        // A vote's answer is the whole list, so it counts as a fetch.
        if (received) { pacer.asked(map.id, Time.now()); return }
        if (user != currentUser() || !pacer.fetchDue(map.id, foreground, Time.now())) return
        pacer.asked(map.id, Time.now())
        exchange(null)
    }

    private fun logEvents() {
        book.diagnostics.drain().forEach { app.pistio.android.Diag.log("community", it.event, it.data, it.level) }
    }


    private fun change(block: ContributionBook.() -> Unit) {
        book.block()
        book.diagnostics.transitions(_all.value, book.all)
        logEvents()
        _all.value = book.all
        val json = PistioJson.encodeContributions(book.all)
        scope.launch(writer) { file.writeWhole(json) }
    }
}

/** A friend on the group screen. */
data class Friend(
    val id: String,
    val name: String,
    val ability: Ability,
    val position: app.pistio.core.Coordinate,
    val updatedAt: Double,
    val activity: ActivityKind,
    val currentWay: String?,
    /** When their phone was last in touch, if that's after [updatedAt]. Only for the words "last seen": the position is as old as [updatedAt]. */
    val seenAt: Double? = null,
    /** Battery % at [updatedAt], if they share it. */
    val battery: Int? = null,
    /** Their phone was plugged in at [updatedAt], when known. */
    val charging: Boolean? = null,
    /** They turned sharing off on purpose (Life360's "location paused"), as opposed to losing signal. */
    val sharingPaused: Boolean = false,
    /** Recording a day right now, as the server says (null: an older server, or demo friends). */
    val skiing: Boolean? = null,
    /** Where they're navigating to and when they should get there, while it can still be true. */
    val heading: app.pistio.core.social.HeadingTo? = null,
    /** Standing on the same spot since (epoch s, the server's `stillSince`), null while moving. */
    val stillSince: Double? = null,
    /** A friend, or someone only in a group with me (shown in group mode only). */
    val isFriend: Boolean = true,
) {
    fun isStale(now: Double = Time.now()) = now - updatedAt > 180
    fun participant() = app.pistio.core.routing.Participant(id, name, position, ability.profile, updatedAt)
}

/**
 * Live location sharing: opt-in, only with the chosen group. Needs the Pistio backend; the demo
 * implementation lets the UI and meet-up logic be exercised on the mountain or in an emulator.
 */
interface LiveLocationService {
    val friends: StateFlow<List<Friend>>
    val isDemo: Boolean
    fun publish(point: TrackPoint, activity: ActivityKind)
    fun refresh(map: ResortMap?)
}

/** Demo friends exist only for guests ("Continue without an account"), never for a signed-in user. */
class DemoFriendsService(private val enabled: () -> Boolean = { false }) : LiveLocationService {
    private val _friends = MutableStateFlow<List<Friend>>(emptyList())
    override val friends: StateFlow<List<Friend>> = _friends.asStateFlow()
    override val isDemo: Boolean get() = enabled()

    private var map: ResortMap? = null
    private var placedAt: app.pistio.core.Coordinate? = null

    /** My fixes (replays included): once I'm on the map, the demo friends stand around me (see DemoFriendSpots). */
    override fun publish(point: TrackPoint, activity: ActivityKind) {
        val m = map ?: return
        if (!enabled()) return
        val at = placedAt
        if (at != null && at.distanceTo(point.coordinate) < app.pistio.core.social.DemoFriendSpots.REPLACE_AFTER_M) return
        place(m, point.coordinate)
    }

    override fun refresh(map: ResortMap?) {
        this.map = map
        place(map, placedAt)
    }

    private fun place(map: ResortMap?, me: app.pistio.core.Coordinate?) {
        val catalog = map?.catalog.orEmpty()
        if (!enabled() || map == null || catalog.isEmpty()) { _friends.value = emptyList(); return }
        val now = Time.now()
        val spots = app.pistio.core.social.DemoFriendSpots.around(map, me)
        if (spots != null) placedAt = me
        val demo = listOf("Ana" to Ability.ADVANCED, "Mihai" to Ability.INTERMEDIATE, "Ioana" to Ability.BEGINNER)
        _friends.value = demo.mapIndexed { i, (name, ability) ->
            val way = catalog[(i * 7 + 3) % catalog.size]
            val spot = spots?.at(i)
            Friend("demo-$i", "$name (demo)", ability, spot?.position ?: way.geometry[way.geometry.size / 2],
                updatedAt = now - if (i == 2 && spot == null) 400 else 20,
                activity = spot?.activity ?: if (way.isLift) ActivityKind.LIFT else if (i == 1) ActivityKind.STOPPED else ActivityKind.SKIING,
                currentWay = spot?.let { it.way?.displayName } ?: if (spot == null) way.displayName else null,
                // Demo batteries: one charging, one in the amber band, one low and old.
                battery = listOf(64, 38, 12)[i], charging = i == 0,
                // Ana is navigating somewhere, so tapping her shows "Heading to … · ETA ~7 min".
                heading = if (i == 0) catalog[(i * 7 + 14) % catalog.size].let { d ->
                    app.pistio.core.social.HeadingTo(d.displayName, d.geometry.last().latitude, d.geometry.last().longitude, etaAt = now + 420)
                } else null,
                // Mihai has stood on his slope for 4 minutes: his sheet offers "You OK?".
                stillSince = spot?.stillForS?.let { now - it } ?: if (i == 1) now - 240 else null)
        }
    }
}

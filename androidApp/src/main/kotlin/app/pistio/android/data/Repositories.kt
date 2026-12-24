package app.pistio.android.data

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

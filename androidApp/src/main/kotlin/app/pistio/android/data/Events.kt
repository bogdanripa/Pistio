package app.pistio.android.data

import android.content.Context
import android.content.res.Resources
import android.util.AtomicFile
import androidx.core.util.writeText
import app.pistio.android.Diag
import app.pistio.core.Time
import app.pistio.core.TrackPoint
import app.pistio.core.events.Countries
import app.pistio.core.events.DemoEvents
import app.pistio.core.events.EventBook
import app.pistio.core.events.EventPhase
import app.pistio.core.events.EventWords
import app.pistio.core.events.SkiEvent
import app.pistio.core.events.Whereabouts
import app.pistio.core.events.likelyHome
import app.pistio.core.events.of
import app.pistio.core.i18n.Lang
import app.pistio.core.map.ResortInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.TimeZone

/**
 * The Events tab's data (shared [EventBook], kept in one file): the list is the same for everyone and this phone picks
 * what fits me, so where I am never leaves it. Asked when the app opens, at most every half hour; never polled.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class EventsRepository(private val context: Context, private val server: PistioServer, private val scope: CoroutineScope,
                       private val lastPoint: () -> TrackPoint?, private val keepMap: suspend (ResortInfo) -> Unit) {
    /** [failed]: the last try to get the list didn't work. [who]: where I may be, only on this phone. */
    data class State(val book: EventBook, val loading: Boolean = false, val failed: Boolean = false, val who: Whereabouts = Whereabouts(book.home))

    private val file = AtomicFile(File(context.filesDir, "events.json"))
    /** One at a time, so an older version never lands on a newer one. */
    private val disk = Dispatchers.IO.limitedParallelism(1)
    private val _state: MutableStateFlow<State>
    val state: StateFlow<State>
    /** Made-up events for screenshots ([DemoSwitch.events]); nothing is asked or sent. */
    private var demo = DemoSwitch.events()
    private var outlines: Countries? = null
    private var readingOutlines = false
    private var syncing = false
    private var syncedAt = 0.0
    private var placedAt = 0.0

    init {
        val scene = demo
        val book = if (scene != null) DemoEvents.book(scene, Time.now())
            else EventBook.parse(runCatching { file.readFully().decodeToString() }.getOrNull())
        _state = MutableStateFlow(State(book, loading = scene == "loading", failed = scene == "failed"))
        state = _state.asStateFlow()
    }

    private val book get() = _state.value.book

    fun words(lang: Lang): EventWords = EventWords(lang, Time.now(), TimeZone.getDefault().id) { countryName(it, lang) }

    /** Instrumented UI tests only: a scene of [DemoEvents] from here on. */
    @androidx.annotation.VisibleForTesting
    fun showForTest(scene: String) {
        demo = scene
        _state.value = State(DemoEvents.book(scene, Time.now()), loading = scene == "loading", failed = scene == "failed")
    }

    // Getting it

    suspend fun load(force: Boolean = false) {
        if (demo != null || _state.value.loading || !force && book.isFresh(Time.now())) return
        _state.value = _state.value.copy(loading = true)
        val start = Time.now()
        try {
            val body = server.events()
            if (demo != null) return // the made-up events came while this was on its way
            val next = book.withFeed(body, Time.now()) ?: throw PistioServer.Error(0, "bad_reply")
            keep(next)
            _state.value = _state.value.copy(failed = false)
            relocate()
            Diag.log("events", "loaded", mapOf("listed" to next.events.size, "mine" to next.forMe(_state.value.who, Time.now()).size, "ms" to ((Time.now() - start) * 1000).toInt()))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (demo != null) return
            _state.value = _state.value.copy(failed = true)
            Diag.log("events", "load_failed", mapOf("status" to PistioServer.status(e), "cached" to (book.fetchedAt > 0)), "warn")
        } finally {
            if (demo == null) _state.value = _state.value.copy(loading = false)
        }
        syncAccount(force)
        keepMaps()
    }

    /** The map of every resort I'm going to an event at, on this phone. One that didn't come (no signal) is tried again with the next list. */
    private suspend fun keepMaps() {
        if (demo != null) return
        val coming = book.saved.filter { it.phase(Time.now()) != EventPhase.ENDED }
        if (coming.isEmpty()) return
        withContext(Dispatchers.IO) { coming.mapNotNull { SkiAreas.catalog(context).of(it) }.distinctBy { it.id } }.forEach { keepMap(it) }
    }

    /** One event by its address, the newest word on it. Null with gone = true: it isn't listed any more. */
    suspend fun event(slug: String): Pair<SkiEvent?, Boolean> {
        if (demo != null) return book.find(slug).let { it to (it == null) }
        return try {
            val found = EventBook.one(server.event(slug))
            // What the organizer wrote comes with where I'm going, not with the public page.
            if (found != null && book.isSaved(found.id)) scope.launch { syncAccount(force = true) }
            found to false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val status = PistioServer.status(e)
            Diag.log("events", "open_failed", mapOf("status" to status), "warn")
            null to (status == 404)
        }
    }

    /** What this phone has to tell the server goes first; then what I saved and where I live come from my account. */
    suspend fun syncAccount(force: Boolean = false) {
        if (demo != null || !server.hasSession || syncing) return
        if (!force && book.unsent.isEmpty() && !book.homeUnsent && Time.now() - syncedAt < EventBook.FRESH_S) return
        syncing = true
        try {
            for ((id, on) in book.unsent) {
                try { server.saveEvent(id, on, friends = book.isGoing(id)) } catch (e: PistioServer.Error) {
                    if (e.status != 404) throw e
                    Diag.log("events", "save_gone") // taken down meanwhile
                }
                keep(book.sent(id, on))
            }
            if (book.homeUnsent) {
                val home = book.home
                server.setHomeCountry(home)
                keep(book.homeSent(home))
            }
            book.withSaved(server.savedEvents())?.let(::keep)
            keep(book.withHome(server.homeCountry()))
            syncedAt = Time.now()
            relocate()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Diag.log("events", "sync_failed", mapOf("status" to PistioServer.status(e)), "warn")
        } finally {
            syncing = false
        }
    }

    // What I do

    fun toggle(e: SkiEvent) {
        keep(book.toggled(e))
        Diag.log("events", "save", mapOf("on" to book.isGoing(e.id)))
        scope.launch { syncAccount(); keepMaps() }
    }

    /** "Report" on a message from an organizer: staff look at it. False: it didn't get there. */
    suspend fun report(messageId: String): Boolean {
        if (demo != null) return true
        return try {
            server.reportEventMessage(messageId)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Diag.log("events", "report_failed", mapOf("status" to PistioServer.status(e)), "warn")
            false
        }
    }

    /** The list is on screen: no dot for these, and no notice about them any more. */
    fun saw(mine: List<SkiEvent>) {
        val new = mine.map { it.id }.filter { it !in book.seen }
        if (new.isEmpty()) return
        keep(book.seeing(mine))
        if (demo == null && server.hasSession) scope.launch { runCatching { server.sawEvents(new) } }
    }

    /** I live in [country] (null: I'd rather not say, or not now). */
    fun liveIn(country: String?, from: String) {
        keep(book.livingIn(country))
        relocate()
        Diag.log("events", "home_country", mapOf("set" to (country != null), "from" to from))
        scope.launch { syncAccount() }
    }

    /** What to fill in under "Where do you live?". */
    suspend fun likelyHome(): String? {
        val phone = Resources.getSystem().configuration.locales[0].toLanguageTag()
        val here = _state.value.who.countries
        // What the phone itself knows is enough most of the time.
        likelyHome(phone, here, null)?.let { return it }
        if (demo != null || !server.hasSession) return null
        return likelyHome(phone, here, server.connectionCountry())
    }

    // Where I am

    /** The app has a new fix: looked at again every five minutes at most. */
    fun moved() { if (Time.now() - placedAt > 5 * 60) relocate() }

    fun relocate() {
        val p = lastPoint()
        if (p != null) placedAt = Time.now()
        // The outlines are read once, off the main thread, and only when some event asks for a country.
        if (book.needsCountry && outlines == null && p != null && !readingOutlines) {
            readingOutlines = true
            scope.launch {
                outlines = withContext(Dispatchers.IO) {
                    runCatching { Countries.parse(context.assets.open("countries.tsv").bufferedReader().use { it.readText() }) }.getOrNull()
                }
                readingOutlines = false
                if (outlines != null) relocate() else Diag.log("events", "outlines_missing", level = "error")
            }
        }
        _state.value = _state.value.copy(who = Whereabouts.of(book.home, p?.coordinate, p?.horizontalAccuracy, p?.time ?: 0.0, Time.now(), if (book.needsCountry) outlines else null))
    }

    /** Signed out: what I saved and where I live belong to the account. */
    fun clear() {
        if (demo != null) return
        syncedAt = 0.0
        keep(EventBook())
        relocate()
    }

    private fun keep(b: EventBook) {
        if (b == book) return
        _state.value = _state.value.copy(book = b)
        if (demo == null) scope.launch(disk) { runCatching { file.writeText(b.toJson()) } }
    }

    companion object {
        /** A country by its name in the app's language. */
        fun countryName(code: String, lang: Lang): String = Locale("", code).getDisplayCountry(Locale.forLanguageTag(lang.tag)).ifEmpty { code }
    }
}

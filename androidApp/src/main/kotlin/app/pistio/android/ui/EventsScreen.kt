package app.pistio.android.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.CalendarContract
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pistio.android.AppViewModel
import app.pistio.android.Diag
import app.pistio.android.Usage
import app.pistio.android.data.EventsRepository
import app.pistio.android.data.SkiAreas
import app.pistio.android.data.rememberPhoto
import app.pistio.core.Coordinate
import app.pistio.core.Time
import app.pistio.core.events.Countries
import app.pistio.core.events.EventLinks
import app.pistio.core.events.EventPhase
import app.pistio.core.events.EventWords
import app.pistio.core.events.SkiEvent
import app.pistio.core.events.of
import app.pistio.core.i18n.Speech
import app.pistio.core.map.ResortInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.Collator
import java.util.Locale

/** The Events tab: the list, or the event that's open. */
@Composable
fun EventsScreen(vm: AppViewModel) {
    val slug by vm.openEvent.collectAsStateWithLifecycle()
    slug?.let { EventScreen(vm, it) { vm.openEvent.value = null } } ?: ListScreen(vm)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ListScreen(vm: AppViewModel) {
    TrackScreen("events")
    val store = vm.container.events
    val s by store.state.collectAsStateWithLifecycle()
    val sp = vm.container.speech()
    val scope = rememberCoroutineScope()
    val uri = LocalUriHandler.current
    val location = rememberLocationAsk(vm, "events")
    var pulled by remember { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }
    val graph by vm.social.graph.collectAsStateWithLifecycle()
    val friends = remember(s, graph) { s.book.friends.keys.associateWith { s.book.friendsGoing(it, graph.friends) } }
    val words = remember(s, sp.lang) { store.words(sp.lang) }
    val page = remember(s, words) { s.book.page(s.who, words, Time.now(), s.loading, s.failed) }
    val likely by produceState<String?>(null, page.askCountry) { if (page.askCountry) value = store.likelyHome() }
    LaunchedEffect(Unit) { store.relocate(); store.load() }
    // Only what's really in front of me counts as seen.
    LaunchedEffect(page.next, page.sections) { page.next?.let { next -> store.saw(listOf(next) + page.sections.flatMap { it.events }) } }
    val again: () -> Unit = { scope.launch { store.load(force = true) } }
    val scroll = rememberScrollState()
    PullToRefreshBox(isRefreshing = pulled, onRefresh = { Usage.tap("pull_to_refresh"); pulled = true; scope.launch { store.load(force = true); pulled = false } }, modifier = Modifier.fillMaxSize().background(Brand.Powder)) {
        Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
            EventsList(EventsTab(page, s.book.saved.filter { it.shown }.mapTo(HashSet()) { it.id }, friends, s.book.home, likely, s.loading, canFindMe = !location.granted), words, sp,
                { EventsRepository.countryName(it, sp.lang) }, Cover, EventsActions(
                    open = { vm.openEvent.value = it.slug }, retry = again,
                    add = { Diag.log("events", "action", mapOf("what" to "add")); runCatching { uri.openUri(EventLinks.ADD_YOURS) } },
                    chooseCountry = { choosing = true },
                    liveIn = { store.liveIn(it, if (it == null) "not_now" else "question") },
                    findMe = { location.ask {} }))
        }
        NightStatusBar(scroll)
    }
    if (choosing) CountrySheet(sp, s.book.home, clear = s.book.home != null, { choosing = false }) { store.liveIn(it, "events") }
}

/** An event's own picture; nothing in its place without signal: the words are all there. */
private val Cover: EventCover = { e, height, modifier ->
    rememberPhoto(e.cover)?.let { Image(it, e.coverAlt.of(app.pistio.android.data.AppLanguage.lang).ifEmpty { null }, modifier.fillMaxWidth().height(height), contentScale = ContentScale.Crop) }
}

/** It also opens from a link, after the event started or was cancelled. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EventScreen(vm: AppViewModel, slug: String, back: () -> Unit) {
    TrackScreen("event")
    BackHandler(onBack = back)
    val store = vm.container.events
    val s by store.state.collectAsStateWithLifecycle()
    val sp = vm.container.speech()
    val context = LocalContext.current
    val uri = LocalUriHandler.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val askNotifications = rememberNotificationsAsk("event_saved", once = true)
    var asked by remember(slug) { mutableStateOf<SkiEvent?>(null) }
    var problem by remember(slug) { mutableStateOf<String?>(null) }
    var gone by remember(slug) { mutableStateOf(false) }
    var tries by remember(slug) { mutableIntStateOf(0) }
    var groups by remember(slug) { mutableStateOf(false) }
    var sent by remember(slug) { mutableStateOf(false) }
    var showFriends by remember(slug) { mutableStateOf(false) }
    var reported by remember(slug) { mutableStateOf(emptySet<String>()) }
    // What the list says is shown at once; the newest word on it (cancelled, sold out) replaces it.
    LaunchedEffect(slug, tries) {
        problem = null
        val (found, missing) = store.event(slug)
        if (found != null) asked = found
        else { gone = missing; problem = if (missing) sp.texts.eventNotFound else sp.texts.eventsNotLoaded }
    }
    val e = asked ?: s.book.find(slug)
    if (e == null) { EventMissing(problem, sp, back, if (problem != null && !gone) ({ tries++ }) else null); return }
    val words = remember(e, sp.lang) { store.words(sp.lang) }
    val going = s.book.isGoing(e.id)
    val resort by produceState<ResortInfo?>(null, e) { value = withContext(Dispatchers.Default) { SkiAreas.catalog(context).of(e) } }
    val graph by vm.social.graph.collectAsStateWithLifecycle()
    val mine = remember(graph) { graph.activeGroups(Time.now()).sortedBy { it.name } }
    val friends = remember(s.book, graph, e.id) { s.book.friendsGoing(e.id, graph.friends) }
    fun send(id: String) {
        if (!vm.container.messages.sendGroupText(words.message(e), id)) return
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        sent = true
        // Another group can have it too, in a moment.
        scope.launch { delay(3_000); sent = false }
    }
    fun did(what: String) = Diag.log("events", "action", mapOf("what" to what))
    val scroll = rememberScrollState()
    Box(Modifier.fillMaxSize().background(Brand.Powder)) {
        Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
            LightStatusBarIcons()
            EventPage(e, EventExtras(going, s.book.canGo(e, Time.now()), e.phase(Time.now()) == EventPhase.ENDED, resort?.name, mine.isNotEmpty(), sent, s.book.messages(e.id), reported, friends), words, sp, Cover, EventPageActions(
                back = back,
                save = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); store.toggle(e); if (!going) askNotifications() },
                calendar = { did("calendar"); addToCalendar(context, e, words, sp) },
                group = { did("group"); if (mine.size == 1) send(mine[0].id) else groups = true },
                share = {
                    did("share")
                    val share = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, words.share(e)).putExtra(Intent.EXTRA_SUBJECT, words.title(e))
                    Usage.shareOpened("event")
                    context.startActivity(Intent.createChooser(share, sp.texts.shareEvent))
                },
                site = { did("site"); if (it.startsWith("https://") || it.startsWith("http://")) runCatching { uri.openUri(it) } },
                map = { did("map"); openMap(context, it, e.venue ?: words.title(e)) },
                resort = { did("resort"); vm.resortPage.value = resort },
                report = { id -> scope.launch { if (store.report(id)) reported = reported + id else Toast.makeText(context, sp.texts.couldntSendItTryAgain, Toast.LENGTH_LONG).show() } },
                friends = { did("friends"); showFriends = true }))
        }
        NightStatusBar(scroll)
    }
    if (showFriends) ModalBottomSheet(onDismissRequest = { showFriends = false }, containerColor = Color.White) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 16.dp).testTag("friends_going")) {
            Text(sp.texts.eventFriendsGoingTitle, Modifier.padding(horizontal = 20.dp, vertical = 8.dp), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Brand.Navy)
            friends.forEach { FriendGoing(it) }
        }
    }
    if (groups) ModalBottomSheet(onDismissRequest = { groups = false }) {
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 16.dp)) {
            Text(sp.texts.sendToAGroup, Modifier.padding(horizontal = 20.dp, vertical = 8.dp), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Brand.Navy)
            mine.forEach { g ->
                Text(g.name, Modifier.fillMaxWidth().clickable(role = Role.Button) { Usage.tap("event_to_group"); groups = false; send(g.id) }.heightIn(min = 52.dp).padding(horizontal = 20.dp, vertical = 14.dp),
                    style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = Brand.Navy)
            }
        }
    }
}

/** The calendar app's own "new event" screen, filled in: Pistio never reads or asks for the calendar. */
private fun addToCalendar(context: Context, e: SkiEvent, words: EventWords, sp: Speech) {
    val c = words.calendar(e)
    val from = if (c.allDay) c.firstDayUtc else c.startsAt
    val to = if (c.allDay) c.afterLastDayUtc else c.endsAt
    val add = Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
        .putExtra(CalendarContract.Events.TITLE, c.title).putExtra(CalendarContract.Events.EVENT_LOCATION, c.place).putExtra(CalendarContract.Events.DESCRIPTION, c.notes)
        .putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, c.allDay)
        .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, (from * 1000).toLong()).putExtra(CalendarContract.EXTRA_EVENT_END_TIME, (to * 1000).toLong())
        .apply { if (!c.allDay) putExtra(CalendarContract.Events.EVENT_TIMEZONE, c.tz) }
    runCatching { context.startActivity(add) }.onFailure { Toast.makeText(context, sp.texts.noCalendarApp, Toast.LENGTH_LONG).show() }
}

private fun openMap(context: Context, at: Coordinate, name: String) {
    val spot = "${at.latitude},${at.longitude}"
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:$spot?q=$spot(${Uri.encode(name)})"))) }
        .recoverCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/maps/search/?api=1&query=$spot"))) }
}

/** Every country by its name in the app's language. [pick]: its code; null for "Don't set a country". */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CountrySheet(sp: Speech, chosen: String?, clear: Boolean, close: () -> Unit, pick: (String?) -> Unit) {
    TrackScreen("country_picker")
    val countries = remember(sp.lang) {
        val order = Collator.getInstance(Locale.forLanguageTag(sp.lang.tag))
        Countries.CODES.map { it to EventsRepository.countryName(it, sp.lang) }.sortedWith { a, b -> order.compare(a.second, b.second) }
            // The one chosen and the phone's own region first.
            .let { all -> val near = listOfNotNull(chosen, android.content.res.Resources.getSystem().configuration.locales[0]?.country); all.sortedBy { c -> near.indexOf(c.first).let { if (it < 0) near.size else it } } }
    }
    ModalBottomSheet(onDismissRequest = close, modifier = Modifier.statusBarsPadding(), sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Color.White) {
        CountryList(countries, chosen, sp, clear, close) { pick(it); close() }
    }
}

/** Settings > You. */
@Composable
internal fun HomeCountryRow(vm: AppViewModel) {
    val s by vm.container.events.state.collectAsStateWithLifecycle()
    val sp = vm.container.speech()
    var choosing by remember { mutableStateOf(false) }
    ListItem(headlineContent = { Text("${sp.texts.homeCountry}: ${s.book.home?.let { EventsRepository.countryName(it, sp.lang) } ?: sp.texts.homeCountryNotSet}") },
        supportingContent = { Text(sp.texts.homeCountryDetail) }, trailingContent = { Icon(Icons.AutoMirrored.Filled.ArrowForward, null) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent), modifier = Modifier.clickable(role = Role.Button) { Usage.tap("home_country"); choosing = true }.testTag("home_country"))
    if (choosing) CountrySheet(sp, s.book.home, clear = s.book.home != null, { choosing = false }) { vm.container.events.liveIn(it, "settings") }
}

/** The first screen's "Where do you live?": filled in when something says, kept only with Done ([set]). */
@Composable
internal fun WhereDoYouLive(vm: AppViewModel, country: String?, set: (String?) -> Unit) {
    val sp = vm.container.speech()
    var choosing by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { if (country == null) (vm.container.events.state.value.book.home ?: vm.container.events.likelyHome())?.let(set) }
    Text(sp.texts.whereDoYouLive, style = MaterialTheme.typography.titleMedium, color = Brand.Navy)
    ListItem(headlineContent = { Text(country?.let { EventsRepository.countryName(it, sp.lang) } ?: sp.texts.chooseCountry, color = Brand.Navy) },
        trailingContent = { Icon(Icons.AutoMirrored.Filled.ArrowForward, null, tint = Brand.Navy) }, colors = ListItemDefaults.colors(containerColor = Brand.Powder),
        modifier = Modifier.background(Brand.Powder, RoundedCornerShape(16.dp)).clickable(role = Role.Button) { Usage.tap("where_do_you_live"); choosing = true }.testTag("where_do_you_live"))
    Text(sp.texts.doYouLiveInWhy, style = MaterialTheme.typography.bodyMedium, color = Color(0xFF5B6475))
    if (choosing) CountrySheet(sp, country, clear = false, { choosing = false }, set)
}

package app.pistio.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.DownhillSkiing
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pistio.android.Usage
import app.pistio.core.Coordinate
import app.pistio.core.events.Availability
import app.pistio.core.events.EventMessage
import app.pistio.core.events.EventWords
import app.pistio.core.events.EventsPage
import app.pistio.core.events.EventsState
import app.pistio.core.events.SkiEvent
import app.pistio.core.i18n.Texts
import app.pistio.core.i18n.Speech
import app.pistio.core.social.Friend
import app.pistio.core.map.Fuzzy
import app.pistio.core.social.FriendCard
import kotlin.math.roundToInt

/* How the Events tab looks. It only draws: [EventsScreen] works out what to show and does what the taps ask. */

private val Soft: Color @Composable get() = Look.muted
private val Shade: Color @Composable get() = Look.line
private val HeaderCard = Color(0xFF22376B)
private val BadNews = Color(0xFFD3260C)

/** The picture of an event, this high; nothing when it has none or it didn't come. */
typealias EventCover = @Composable (SkiEvent, Dp, Modifier) -> Unit

@Composable
private fun Words(text: String, size: Int, weight: FontWeight = FontWeight.SemiBold, color: Color = Look.ink, modifier: Modifier = Modifier,
                  align: TextAlign? = null, spacing: TextUnit = TextUnit.Unspecified) =
    Text(text, modifier, color = color, fontFamily = PistioType.Body, fontWeight = weight, fontSize = size.sp, lineHeight = (size * 1.35f).sp, textAlign = align, letterSpacing = spacing)

/** A title in capitals, whole however long: it shrinks before a word would be split. */
@Composable
private fun Poster(text: String, size: Int, modifier: Modifier = Modifier, onFit: (Float) -> Unit = {}) = FitText(text.uppercase(), modifier.semantics { heading() }, color = Color.White, fontFamily = PistioType.Display,
    fontSize = size.sp, style = TextStyle(lineHeight = (size * 1.2f).sp), maxLines = 12, minScale = 0.4f, onFit = onFit)

@Composable
private fun WideButton(control: String, text: String, modifier: Modifier = Modifier, fill: Color = Brand.Blue, ink: Color = Color.White, icon: ImageVector? = null, busy: Boolean = false, onClick: () -> Unit) =
    Row(modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(fill).clickable(enabled = !busy, role = Role.Button) { Usage.tap(control); onClick() }
        .heightIn(min = 56.dp).padding(horizontal = 18.dp, vertical = 10.dp), Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
        if (busy) CircularProgressIndicator(Modifier.size(20.dp), color = ink, strokeWidth = 2.dp)
        else if (icon != null) Icon(icon, null, Modifier.size(24.dp), tint = ink)
        Words(text, 17, FontWeight.ExtraBold, ink, align = TextAlign.Center)
    }

@Composable
private fun White(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Box(modifier.fillMaxWidth().background(Shade, RoundedCornerShape(20.dp)).padding(bottom = 2.dp)) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Look.card).padding(18.dp), Arrangement.spacedBy(12.dp), content = content)
}

/** A row that leads somewhere. */
@Composable
private fun Link(control: String, icon: ImageVector, title: String, detail: String?, modifier: Modifier = Modifier, onClick: () -> Unit) =
    Row(modifier.fillMaxWidth().clickable(role = Role.Button) { Usage.tap(control); onClick() }.heightIn(min = 64.dp).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(38.dp).background(Look.iconBox, RoundedCornerShape(12.dp)), Alignment.Center) { Icon(icon, null, Modifier.size(22.dp), tint = Look.icon) }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Words(title, 16, FontWeight.ExtraBold)
            if (detail != null) Words(detail, 14, color = Soft)
        }
        Icon(Icons.Filled.ChevronRight, null, Modifier.size(22.dp), tint = Soft)
    }

@Composable
private fun Note(text: String, icon: ImageVector) = Row(verticalAlignment = Alignment.CenterVertically) {
    Icon(icon, null, Modifier.size(22.dp), tint = Soft)
    Words(text, 15, color = Soft, modifier = Modifier.padding(start = 10.dp))
}

/** Sold out, Cancelled, On now… */
@Composable
private fun Tag(e: SkiEvent, words: EventWords) {
    val label = words.label(e) ?: return
    val bad = e.status != "published" || e.availability == Availability.SOLD_OUT
    Words(label, 13, FontWeight.ExtraBold, if (bad) Color.White else Brand.Night,
        Modifier.background(if (bad) BadNews else Brand.Teal, RoundedCornerShape(14.dp)).padding(horizontal = 10.dp, vertical = 3.dp))
}

/** The faces of up to three friends and "Ana is going" or "5 friends going"; nothing when none is. */
@Composable
private fun FriendsGoing(friends: List<Friend>, words: EventWords, color: Color, modifier: Modifier = Modifier, big: Boolean = false) {
    val text = words.friendsGoing(friends) ?: return
    val size = if (big) 36 else 26
    Row(modifier.padding(top = if (big) 0.dp else 4.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Row(horizontalArrangement = Arrangement.spacedBy((-size / 4).dp)) { friends.take(3).forEach { PersonAvatar(it.name, it.picture, size, Color.White, 2) } }
        Words(text, if (big) 16 else 14, FontWeight.ExtraBold, color)
    }
}

/** One friend in the list of who's going. */
@Composable
fun FriendGoing(f: Friend) = Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 20.dp, vertical = 6.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
    PersonAvatar(f.name, f.picture, 40)
    Words(f.name, 17, FontWeight.ExtraBold)
}

/** What the Events tab shows. [going]: my events; [friends]: my friends' events. [likely]: the country to offer in "Do you live in…?", by code. */
data class EventsTab(val page: EventsPage, val going: Set<String>, val friends: Map<String, List<Friend>>, val home: String?, val likely: String?, val refreshing: Boolean, val canFindMe: Boolean)

class EventsActions(val open: (SkiEvent) -> Unit, val retry: () -> Unit, val add: () -> Unit, val chooseCountry: () -> Unit, val liveIn: (String?) -> Unit, val findMe: () -> Unit)

/** The next event large on the header, the others by when they are, where I'm going, and "Add a new community event". */
@Composable
fun EventsList(s: EventsTab, words: EventWords, sp: Speech, countryName: (String) -> String, cover: EventCover, on: EventsActions) {
    val t = sp.texts; val page = s.page
    HeroHeader(t.eventsEyebrow, t.events) {
        page.next?.let { e -> NextUp(e, words, s.friends[e.id].orEmpty(), cover) { on.open(e) } }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 20.dp), Arrangement.spacedBy(20.dp)) {
        if (page.askCountry) CountryQuestion(s.likely, sp, countryName, on)
        if (page.old) Note(t.eventsOffline, Icons.Filled.CloudOff)
        when (page.state) {
            EventsState.LOADING -> Column(Modifier.fillMaxWidth().padding(vertical = 40.dp), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
                CircularProgressIndicator(color = Look.link)
                Words(t.eventsLoading, 16, color = Soft, align = TextAlign.Center)
            }
            EventsState.FAILED -> {
                Nothing(Icons.Filled.CloudOff, t.eventsNotLoaded)
                WideButton("events_try_again", t.tryAgain, Modifier.testTag("events_try_again"), busy = s.refreshing, onClick = on.retry)
            }
            EventsState.NOTHING -> Nothing(Icons.Filled.Event, t.eventsNone)
            EventsState.LISTED -> page.sections.forEach { Part(it.title, it.events, s, words, sp, on.open) }
        }
        if (page.saved.isNotEmpty()) Part(t.eventsGoing, page.saved, s, words, sp, on.open)
        if (page.nearbyHint && s.canFindMe) Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Note(t.eventsNearby, Icons.Filled.MyLocation)
            WideButton("find_me", t.findMe, onClick = on.findMe)
        }
        RowCard {
            Link("add_community_event", Icons.Filled.Add, t.addCommunityEvent, null, Modifier.testTag("add_community_event"), on.add)
            if (!page.askCountry && s.home == null) { // set, it's changed in Settings
                RowLine()
                Link("home_country", Icons.Filled.Home, t.chooseCountry, null, Modifier.testTag("choose_home_country"), on.chooseCountry)
            }
        }
    }
}

@Composable
private fun Nothing(icon: ImageVector, text: String) = Column(Modifier.fillMaxWidth().padding(vertical = 24.dp), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
    Icon(icon, null, Modifier.size(48.dp), tint = Look.link)
    Words(text, 19, FontWeight.ExtraBold, align = TextAlign.Center)
}

@Composable
private fun NextUp(e: SkiEvent, words: EventWords, friends: List<Friend>, cover: EventCover, open: () -> Unit) =
    Column(Modifier.padding(top = 14.dp, end = 8.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(HeaderCard)
        .clickable(role = Role.Button, onClick = { Usage.tap("next_event"); open() }).testTag("next_event")) {
        cover(e, 150.dp, Modifier)
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(6.dp)) {
            Words(words.headline(e).uppercase(), 13, FontWeight.ExtraBold, Brand.Teal, spacing = 1.2.sp)
            Poster(words.title(e), 30)
            Words(words.whenLine(e), 16, FontWeight.ExtraBold, Color.White)
            Words(words.place(e), 15, color = OnNight)
            if (words.label(e) != words.headline(e)) Tag(e, words)
            FriendsGoing(friends, words, Color.White)
        }
    }

@Composable
private fun Part(title: String, events: List<SkiEvent>, s: EventsTab, words: EventWords, sp: Speech, open: (SkiEvent) -> Unit) =
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        FriendCardHeading(title)
        events.forEach { e ->
            Row(Modifier.fillMaxWidth().background(Shade, RoundedCornerShape(20.dp)).padding(bottom = 2.dp).clip(RoundedCornerShape(20.dp)).background(Look.card)
                .clickable(role = Role.Button) { Usage.tap("event_row", mapOf("event" to e.slug)); open(e) }.testTag("event_row").padding(16.dp)) {
                Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
                    Words(words.whenLine(e), 14, FontWeight.ExtraBold, Look.link)
                    Words(words.title(e), 18, FontWeight.ExtraBold)
                    Words(words.place(e), 14, color = Soft)
                    Tag(e, words)
                    FriendsGoing(s.friends[e.id].orEmpty(), words, Look.ink)
                }
                if (e.id in s.going) Icon(Icons.Filled.CheckCircle, sp.texts.eventGoing, Modifier.padding(start = 10.dp).size(24.dp), tint = Look.link)
            }
        }
    }

/** "Do you live in Romania?" Asked once, of people who had Pistio before it was part of the first screen. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CountryQuestion(likely: String?, sp: Speech, countryName: (String) -> String, on: EventsActions) = White(Modifier.testTag("country_question")) {
    val t = sp.texts
    Words(likely?.let { t.doYouLiveIn(country = countryName(it)) } ?: t.whereDoYouLive, 19, FontWeight.ExtraBold)
    Words(t.doYouLiveInWhy, 15, color = Soft)
    if (likely != null) WideButton("live_there_yes", t.yesILiveThere) { on.liveIn(likely) } else WideButton("home_country", t.chooseCountry, onClick = on.chooseCountry)
    FlowRow(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly) {
        if (likely != null) Small("live_there_another", t.anotherCountry, on.chooseCountry)
        Small("live_there_not_now", t.notNow) { on.liveIn(null) }
    }
}

@Composable
private fun Small(control: String, text: String, onClick: () -> Unit) = Box(Modifier.clip(RoundedCornerShape(24.dp)).clickable(role = Role.Button) { Usage.tap(control); onClick() }
    .heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 10.dp), Alignment.Center) { Words(text, 15, FontWeight.ExtraBold, Look.link, align = TextAlign.Center) }

/** What an event's page knows besides the event. [going]: I'm going, and friends see it. [canGo]: "I'm going" is offered. [resort]: the ski area it's at. [sent]: a group just got it. */
data class EventExtras(val going: Boolean, val canGo: Boolean, val over: Boolean, val resort: String?, val hasGroups: Boolean, val sent: Boolean, val messages: List<EventMessage> = emptyList(), val reported: Set<String> = emptySet(), val friends: List<Friend> = emptyList())

class EventPageActions(val back: () -> Unit, val save: () -> Unit, val calendar: () -> Unit, val group: () -> Unit, val share: () -> Unit,
                       val site: (String) -> Unit, val map: (Coordinate) -> Unit, val resort: () -> Unit, val report: (String) -> Unit, val friends: () -> Unit)

/** Where an event's name starts: after Back's 6 + 48 dp. The lines under it start there too. */
private val TitleStart = 54.dp

/** How tall Anton's capitals are, as a part of the text size (from the font file: 1760 / 2048). */
private const val ANTON_CAPS = 0.86f

/** One event: when, where, what, and what to do about it. */
@Composable
fun EventPage(e: SkiEvent, x: EventExtras, words: EventWords, sp: Speech, cover: EventCover, on: EventPageActions) {
    val t = sp.texts
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(bottomStart = 28.dp, bottomEnd = 28.dp)).background(Brand.hero).statusBarsPadding().padding(bottom = 22.dp)) {
        Column(Modifier.padding(start = TitleStart, end = 20.dp, top = 6.dp)) { Tag(e, words) }
        // Back beside the first line of the name, however many lines it takes and however large the text is.
        // A very long word makes the name smaller ([fit]): the button follows the letters as drawn.
        var fit by remember { mutableFloatStateOf(1f) }
        val halfCaps = with(LocalDensity.current) { ((36 * fit).sp.toPx() * ANTON_CAPS / 2).roundToInt() } // in px first: Android enlarges small sizes more than big ones
        Row(Modifier.fillMaxWidth().padding(end = 20.dp)) {
            Back(sp, on.back, Modifier.alignBy { it.measuredHeight / 2 + halfCaps })
            Poster(words.title(e), 36, Modifier.weight(1f).alignBy(FirstBaseline)) { fit = it }
        }
        Column(Modifier.padding(start = TitleStart, end = 20.dp, top = 8.dp), Arrangement.spacedBy(8.dp)) {
            Words(words.whenLine(e), 18, FontWeight.ExtraBold, Brand.Teal)
            // The resort itself, in one tap: its weather, webcams and lifts.
            if (x.resort == null) Words(words.place(e), 16, color = OnNight)
            else Row(Modifier.clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClickLabel = x.resort, onClick = { Usage.tap("event_place"); on.resort() }).heightIn(min = 48.dp).testTag("event_place"),
                Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                Words(words.place(e), 16, FontWeight.ExtraBold, Color.White, Modifier.weight(1f, fill = false))
                Icon(Icons.Filled.ChevronRight, null, Modifier.size(24.dp), tint = Brand.Teal)
            }
        }
    }
    Column(Modifier.fillMaxWidth().padding(16.dp), Arrangement.spacedBy(16.dp)) {
        if (x.friends.isNotEmpty()) RowCard {
            Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = { Usage.tap("event_friends"); on.friends() }).heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 10.dp).testTag("event_friends"), verticalAlignment = Alignment.CenterVertically) {
                FriendsGoing(x.friends, words, Look.ink, Modifier.weight(1f), big = true)
                Icon(Icons.Filled.ChevronRight, null, Modifier.size(24.dp), tint = Soft)
            }
        }
        if (x.canGo) WideButton("event_going", if (x.going) t.eventGoing else t.eventImGoing, Modifier.testTag("im_going").semantics { selected = x.going },
            if (x.going) Brand.Teal else Brand.Blue, if (x.going) Brand.Night else Color.White, if (x.going) Icons.Filled.CheckCircle else Icons.Filled.DownhillSkiing, onClick = on.save)
        if (x.canGo && !x.going) Words(t.eventFriendsWillSee, 14, color = Soft, modifier = Modifier.fillMaxWidth(), align = TextAlign.Center)
        val tiles = listOfNotNull(
            Triple(Icons.Filled.Event, t.addToCalendar, { Usage.tap("event_calendar"); on.calendar() }).takeIf { !x.over && e.status == "published" },
            if (!x.hasGroups) null else if (x.sent) Triple(Icons.Filled.Check, t.sentToGroup, {}) else Triple(Icons.Filled.Groups, t.sendToAGroup, { Usage.tap("event_group"); on.group() }),
            Triple(Icons.Filled.Share, t.shareEvent, { Usage.tap("event_share"); on.share() }))
        Column(Modifier.testTag("event_tiles"), Arrangement.spacedBy(10.dp)) {
            val rows = if (LocalDensity.current.fontScale > BIG_TEXT) tiles.indices.map { listOf(it) } else FriendCard.tileRows(tiles.map { it.second })
            rows.forEach { row ->
                Row(Modifier.height(IntrinsicSize.Min), Arrangement.spacedBy(10.dp)) {
                    row.map { tiles[it] }.forEach { (icon, label, tap) -> Tile(null, icon, label, false, Modifier.weight(1f).fillMaxHeight(), tap) }
                }
            }
        }
        cover(e, 200.dp, Modifier.clip(RoundedCornerShape(20.dp)))
        words.about(e).takeIf { it.isNotEmpty() }?.let { androidx.compose.foundation.text.selection.SelectionContainer { Words(it, 17) } }
        val price = words.price(e)
        if (e.organizer.isNotEmpty() || price != null) RowCard {
            if (e.organizer.isNotEmpty()) Fact(t.eventOrganizer, e.organizer)
            if (e.organizer.isNotEmpty() && price != null) RowLine()
            if (price != null) Fact(t.eventPrice, price)
        }
        val url = e.url; val pin = e.pin
        if (url != null || pin != null || x.resort != null) RowCard {
            if (url != null) Link("event_website", Icons.Filled.Public, t.eventWebsite, t.eventWebsiteOutside) { on.site(url) }
            if (url != null && pin != null) RowLine()
            if (pin != null) Link("open_in_maps", Icons.Filled.Place, t.openInMaps, words.place(e)) { on.map(pin.coordinate) }
            if (x.resort != null) {
                if (url != null || pin != null) RowLine()
                Link("event_explore_resort", Icons.Filled.Map, t.exploreResortAt(name = x.resort), t.slopeMapWeatherWebcams, Modifier.testTag("event_resort"), on.resort)
            }
        }
        // At the end of the page, newest first.
        if (x.messages.isNotEmpty()) RowCard(Modifier.testTag("event_messages")) {
            Words(t.eventFromOrganizer, 13, FontWeight.ExtraBold, Soft, Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp))
            x.messages.forEachIndexed { i, m ->
                if (i > 0) RowLine()
                Column(Modifier.fillMaxWidth().padding(start = 16.dp, top = 11.dp)) {
                    Words(m.text, 16, modifier = Modifier.padding(end = 16.dp))
                    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                        Words(words.sentAt(m), 13, color = Soft, modifier = Modifier.weight(1f))
                        if (m.id in x.reported) Words(t.reportedTitle, 15, FontWeight.ExtraBold, Soft, Modifier.padding(horizontal = 16.dp, vertical = 14.dp))
                        else MessageMenu(t) { on.report(m.id) }
                    }
                }
            }
        }
    }
}

/** Reporting a message is hardly ever used, so it's behind the dots. */
@Composable
private fun MessageMenu(t: Texts, onReport: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Box(Modifier.clip(CircleShape).clickable(role = Role.Button) { Usage.tap("message_more"); open = true }.testTag("message_more").size(48.dp), Alignment.Center) {
            Icon(Icons.Filled.MoreHoriz, t.moreTab, Modifier.size(22.dp), tint = Soft)
        }
        DropdownMenu(open, { open = false }, border = Look.menuEdge) {
            DropdownMenuItem(text = { Text(t.reportMessage) }, leadingIcon = { Icon(Icons.Filled.Flag, null) }, onClick = { Usage.tap("event_report_message"); open = false; onReport() })
        }
    }
}

@Composable
private fun Back(sp: Speech, onClick: () -> Unit, modifier: Modifier = Modifier) = Box(modifier.padding(start = 6.dp, top = 6.dp, bottom = 6.dp).clip(CircleShape).clickable(role = Role.Button, onClick = { Usage.tap("event_back"); onClick() })
    .testTag("back").size(48.dp), Alignment.Center) { Icon(Icons.AutoMirrored.Filled.ArrowBack, sp.texts.back, Modifier.size(26.dp), tint = Color.White) }

@Composable
private fun Fact(name: String, value: String) = Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 11.dp).semantics(mergeDescendants = true) {}) {
    Words(name, 13, FontWeight.ExtraBold, Soft)
    Words(value, 16, FontWeight.ExtraBold)
}

/** A link's event that isn't on the phone: on its way, not found, or not loaded ([retry]). */
@Composable
fun EventMissing(text: String?, sp: Speech, back: () -> Unit, retry: (() -> Unit)?) = Column(Modifier.fillMaxSize().background(Look.page)) {
    Column(Modifier.fillMaxWidth().background(Brand.Night).statusBarsPadding()) { Back(sp, back) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), Arrangement.spacedBy(20.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        if (text == null) CircularProgressIndicator(color = Look.link) else Words(text, 19, FontWeight.ExtraBold, align = TextAlign.Center)
        if (retry != null) WideButton("events_try_again", sp.texts.tryAgain, onClick = retry)
    }
}

/** Every country ([countries]: code and name, in order), with a search that ignores accents. [clear]: "Don't set a country". */
@Composable
fun CountryList(countries: List<Pair<String, String>>, chosen: String?, sp: Speech, clear: Boolean, close: () -> Unit, pick: (String?) -> Unit) {
    val t = sp.texts
    var search by remember { mutableStateOf("") }
    val plain = remember(countries) { countries.map { it to Fuzzy.stripAccents(it.second).lowercase() } }
    val found = Fuzzy.stripAccents(search.trim()).lowercase().let { q -> plain.filter { q in it.second }.map { it.first } }
    Column(Modifier.fillMaxSize().background(Look.paper)) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 6.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Words(t.homeCountry, 20, FontWeight.ExtraBold, modifier = Modifier.weight(1f).semantics { heading() })
            Box(Modifier.clip(CircleShape).clickable(role = Role.Button, onClick = { Usage.tap("country_cancel"); close() }).size(48.dp), Alignment.Center) { Icon(Icons.Filled.Close, t.close, tint = Look.ink) }
        }
        OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag("country_search"), singleLine = true,
            leadingIcon = { Icon(Icons.Filled.Search, null) }, label = { Text(t.searchCountries) }, shape = RoundedCornerShape(16.dp))
        LazyColumn(Modifier.fillMaxSize()) {
            if (clear && search.isBlank()) item { CountryRow(t.clearCountry, false, BadNews) { pick(null) } }
            items(found, key = { it.first }) { (code, name) -> CountryRow(name, code == chosen, Look.ink) { pick(code) } }
        }
    }
}

@Composable
private fun CountryRow(name: String, chosen: Boolean, ink: Color, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { Usage.tap("country_pick"); onClick() }.semantics { selected = chosen }.heightIn(min = 52.dp).padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Words(name, 17, if (chosen) FontWeight.ExtraBold else FontWeight.SemiBold, ink, Modifier.weight(1f))
        if (chosen) { Spacer(Modifier.width(10.dp)); Icon(Icons.Filled.Check, null, tint = Look.link) }
    }

@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package app.pistio.android.ui

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.runtime.CompositionLocalProvider
import app.pistio.android.Usage
import app.pistio.android.data.texts
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.DownhillSkiing
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarDefaults
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pistio.android.AppViewModel
import app.pistio.android.Tab
import app.pistio.core.Time
import androidx.compose.material.icons.filled.Event

/** How tall the tab bar without words is, above the phone's own strip. */
private val TAB_BAR = 56.dp

/** Five tabs: the map is home; friends, the logbook, events and everything else are one tap away. */
@Composable
fun PistioRoot(vm: AppViewModel) {
    val tab by vm.tab.collectAsStateWithLifecycle()
    val account by vm.account.account.collectAsStateWithLifecycle()
    if (account == null) { SignInScreen(vm); return }
    val settingsState by vm.settings.state.collectAsStateWithLifecycle()
    // The first questions were on screen just now: the app under them ignores the second half of a double tap.
    val questions = remember { booleanArrayOf(false) }
    if (!settingsState.askedLevel) { questions[0] = true; LevelScreen(vm); return }
    // Existing users, once after this update: confirm the name friends see (never mid-day).
    val recordingNow by vm.tracker.state.collectAsStateWithLifecycle()
    if (!settingsState.nameConfirmed && !recordingNow.isRecording) { questions[0] = true; ConfirmNameScreen(vm); return }
    if (!settingsState.askedSport && !recordingNow.isRecording) { questions[0] = true; SportScreen(vm); return }
    val sp = vm.container.speech()
    val requests by vm.social.requests.collectAsStateWithLifecycle()
    // The Friends number: requests to answer and messages I haven't seen.
    val messages by vm.container.messages.version.collectAsStateWithLifecycle()
    val unread = remember(messages) { vm.container.messages.unread().values.sum() }
    val groupChat by vm.groupChat.collectAsStateWithLifecycle()
    // Events I haven't seen yet: a dot, no number.
    val events by vm.container.events.state.collectAsStateWithLifecycle()
    val newEvents = remember(events, tab) { events.book.hasNew(events.book.forMe(events.who, Time.now())) }
    // A day finished on the screen opens in the Logbook.
    val finishedDay by vm.container.finishedDay.collectAsStateWithLifecycle()
    LaunchedEffect(finishedDay) { if (finishedDay != null) vm.tab.value = Tab.LOGBOOK }
    CompositionLocalProvider(LocalOpenEvent provides vm::showEvent) { Scaffold(
        modifier = Modifier.ignoreLeftoverTap(questions[0]),
        contentWindowInsets = WindowInsets(0),
        bottomBar = {
            // A group's chat has the whole screen.
            // On a short phone icons without words, 24 dp more for the map; the names are still said by TalkBack. Else with
            // words (Bogdan, 30 Dec 2026).
            val short = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp < 700
            if (tab != Tab.FRIENDS || groupChat == null) NavigationBar(if (!short) Modifier else
                Modifier.height(TAB_BAR + NavigationBarDefaults.windowInsets.asPaddingValues().calculateBottomPadding())) {
                val tabs = listOf(
                    Triple(Tab.SKI, sp.texts.ski, Icons.Filled.DownhillSkiing),
                    Triple(Tab.FRIENDS, sp.texts.friends, Icons.Filled.Groups),
                    Triple(Tab.LOGBOOK, sp.texts.logbook, Icons.Filled.Book),
                    Triple(Tab.EVENTS, sp.texts.eventsTab, Icons.Filled.Event),
                    Triple(Tab.MORE, sp.texts.moreTab, Icons.Filled.Menu),
                )
                val labelStyle = MaterialTheme.typography.labelMedium.copy(letterSpacing = androidx.compose.ui.unit.TextUnit(0f, androidx.compose.ui.unit.TextUnitType.Sp))
                val labelSize = tabLabelSize(tabs.map { it.second }, labelStyle, androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp)
                tabs.forEach { (t, label, icon) ->
                    val said = label.takeIf { short }
                    val badge = if (t == Tab.FRIENDS) requests.incoming.size + unread else 0
                    NavigationBarItem(selected = tab == t, onClick = { Usage.tap("tab", mapOf("tab" to t.name.lowercase())); vm.tab.value = t },
                        icon = {
                            if (badge > 0) androidx.compose.material3.BadgedBox(badge = { RedBadge(badge, sp, grows = false) }) { Icon(icon, said) }
                            else if (t == Tab.EVENTS && newEvents) androidx.compose.material3.BadgedBox(badge = { androidx.compose.material3.Badge(containerColor = Brand.Signal) }) { Icon(icon, said) }
                            else Icon(icon, said)
                        },
                        // One line, always whole, all the same size ([tabLabelSize]).
                        label = if (short) null else { { Text(label, maxLines = 1, softWrap = false, style = labelStyle.copy(fontSize = labelSize)) } })
                }
            }
        },
    ) { padding ->
        InviteWelcomeDialog(vm)
        FriendRequestDialog(vm)
        NewSlopesNote(vm)
        StaffAccessNote(vm)
        AfterDayFriendsSheet(vm)
        BackgroundLocationOnce(vm)
        val explore by vm.showExplore.collectAsStateWithLifecycle()
        val page by vm.resortPage.collectAsStateWithLifecycle()
        if (explore) ExploreScreen(vm) { vm.showExplore.value = false }
        page?.let { ResortPage(vm, it) { vm.resortPage.value = null } }
        TrackScreen("tab_" + tab.name.lowercase())
        Box(Modifier.padding(bottom = padding.calculateBottomPadding())) {
            when (tab) {
                Tab.SKI -> CardsStayOffTheMap { SkiScreen(vm) }
                Tab.FRIENDS -> FriendsScreen(vm)
                Tab.LOGBOOK -> LogbookScreen(vm)
                Tab.EVENTS -> EventsScreen(vm)
                Tab.MORE -> MoreScreen(vm)
            }
            AcceptedBanner(vm, Modifier.align(androidx.compose.ui.Alignment.TopCenter).then(Modifier.windowInsetsPadding(WindowInsets.statusBars)))
            FriendDayBanner(vm, Modifier.align(androidx.compose.ui.Alignment.TopCenter).then(Modifier.windowInsetsPadding(WindowInsets.statusBars)))
            UpdateBanner(vm, Modifier.align(androidx.compose.ui.Alignment.TopCenter).then(Modifier.windowInsetsPadding(WindowInsets.statusBars)))
        }
    } }
}

/**
 * On a short phone the cards on the map stop growing at 1.3: bigger, they covered the whole map, with Report, the weather
 * and the microphone under them. Sheets and questions are windows of their own and follow every size (iPhone: the same).
 */
@Composable
private fun CardsStayOffTheMap(content: @Composable () -> Unit) {
    val density = LocalDensity.current
    val short = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp < 700
    CompositionLocalProvider(
        LocalDensity provides if (short) Density(density.density, density.fontScale.coerceAtMost(1.3f)) else density, content = content)
}

/** "Pistio 1.0.2 (26) is out · Update": opens Google Play or the website's APK, whichever this came from. */
@Composable
fun UpdateBanner(vm: AppViewModel, modifier: Modifier = Modifier) {
    val available by vm.container.update.available.collectAsStateWithLifecycle()
    val a = available ?: return
    val sp = vm.container.speech()
    val context = androidx.compose.ui.platform.LocalContext.current
    Row(
        modifier.padding(horizontal = 12.dp, vertical = 8.dp).fillMaxWidth()
            .background(Brand.Navy, RoundedCornerShape(16.dp)).padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.CloudDownload, null, tint = Brand.Teal)
        Spacer(Modifier.width(10.dp))
        Text(sp.texts.pistioIsOut(version = a.version, build = a.build),
            color = Color.White, style = MaterialTheme.typography.titleSmall, maxLines = 2,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        androidx.compose.material3.Button(onClick = {
            Usage.tap("update_open")
            app.pistio.android.Diag.log("update", "open", mapOf("build" to a.build))
            val url = if (app.pistio.android.data.AppUpdate.channel(context) == "play") "https://play.google.com/store/apps/details?id=app.pistio.android" else a.url
            runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))) }
        }, colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = Brand.Teal, contentColor = Brand.Navy)) {
            Text(sp.texts.update)
        }
        IconButton(onClick = { Usage.tap("update_not_now"); vm.container.update.dismiss() }) { Icon(androidx.compose.material.icons.Icons.Filled.Close, sp.texts.notNow, tint = Color.White.copy(alpha = 0.7f)) }
    }
}

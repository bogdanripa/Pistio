@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package app.pistio.android.ui

import kotlinx.coroutines.tasks.await
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.produceState
import androidx.compose.runtime.key

import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.heightIn

import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.heightIn

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.DownhillSkiing
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.animateFloat
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Wc
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Terrain
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pistio.android.AppViewModel
import app.pistio.android.R
import app.pistio.android.Tab
import app.pistio.core.BoundingBox
import app.pistio.core.Time
import app.pistio.core.community.ContributionKind
import app.pistio.core.i18n.Speech
import app.pistio.core.map.MapWay
import app.pistio.core.map.OsmImporter
import app.pistio.core.map.PointOfInterest
import app.pistio.core.map.Provenance
import app.pistio.core.map.ResortInfo
import app.pistio.core.map.WayDetails
import app.pistio.core.routing.Need
import app.pistio.core.community.LiveReportStyle
import app.pistio.core.community.QueueTimes
import androidx.compose.material.icons.filled.Campaign

/** Four tabs: the map is home; friends, the logbook and everything else are one tap away. */
@Composable
fun PistioRoot(vm: AppViewModel) {
    val tab by vm.tab.collectAsStateWithLifecycle()
    val account by vm.account.account.collectAsStateWithLifecycle()
    if (account == null) { SignInScreen(vm); return }
    val settingsState by vm.settings.state.collectAsStateWithLifecycle()
    if (!settingsState.askedLevel) { LevelScreen(vm); return }
    // Existing users, once after this update: confirm the name friends see (never mid-day).
    val recordingNow by vm.tracker.state.collectAsStateWithLifecycle()
    if (!settingsState.nameConfirmed && !recordingNow.isRecording) { ConfirmNameScreen(vm); return }
    val sp = vm.container.speech()
    val requests by vm.social.requests.collectAsStateWithLifecycle()
    // The Friends number: requests to answer and messages I haven't seen.
    val messages by vm.container.messages.version.collectAsStateWithLifecycle()
    val unread = remember(messages) { vm.container.messages.unread().values.sum() }
    val groupChat by vm.groupChat.collectAsStateWithLifecycle()
    Scaffold(
        contentWindowInsets = WindowInsets(0),
        bottomBar = {
            // A group's chat has the whole screen.
            if (tab != Tab.FRIENDS || groupChat == null) NavigationBar {
                listOf(
                    Triple(Tab.SKI, sp.t("Ski", "Schi"), Icons.Filled.DownhillSkiing),
                    Triple(Tab.FRIENDS, sp.t("Friends", "Prieteni"), Icons.Filled.Groups),
                    Triple(Tab.LOGBOOK, sp.t("Logbook", "Jurnal"), Icons.Filled.Book),
                    Triple(Tab.MORE, sp.t("More", "Mai mult"), Icons.Filled.Menu),
                ).forEach { (t, label, icon) ->
                    val badge = if (t == Tab.FRIENDS) requests.incoming.size + unread else 0
                    NavigationBarItem(selected = tab == t, onClick = { vm.tab.value = t },
                        icon = {
                            if (badge > 0) androidx.compose.material3.BadgedBox(badge = { RedBadge(badge, sp) }) { Icon(icon, null) }
                            else Icon(icon, null)
                        }, label = { Text(label) })
                }
            }
        },
    ) { padding ->
        InviteWelcomeDialog(vm)
        FriendRequestDialog(vm)
        AfterDayFriendsSheet(vm)
        BackgroundLocationOnce(vm)
        val explore by vm.showExplore.collectAsStateWithLifecycle()
        val page by vm.resortPage.collectAsStateWithLifecycle()
        if (explore) ExploreScreen(vm) { vm.showExplore.value = false }
        page?.let { ResortPage(vm, it) { vm.resortPage.value = null } }
        TrackScreen("tab_" + tab.name.lowercase())
        Box(Modifier.padding(bottom = padding.calculateBottomPadding())) {
            when (tab) {
                Tab.SKI -> SkiScreen(vm)
                Tab.FRIENDS -> FriendsScreen(vm)
                Tab.LOGBOOK -> LogbookScreen(vm)
                Tab.MORE -> MoreScreen(vm)
            }
            AcceptedBanner(vm, Modifier.align(androidx.compose.ui.Alignment.TopCenter).then(Modifier.windowInsetsPadding(WindowInsets.statusBars)))
            FriendDayBanner(vm, Modifier.align(androidx.compose.ui.Alignment.TopCenter).then(Modifier.windowInsetsPadding(WindowInsets.statusBars)))
            UpdateBanner(vm, Modifier.align(androidx.compose.ui.Alignment.TopCenter).then(Modifier.windowInsetsPadding(WindowInsets.statusBars)))
        }
    }
}

/**
 * Home: the piste map edge to edge, a search bar on top, and one big Start button at the bottom.
 * While recording, the Start button becomes the day's live stats. Tap any slope, lift or hut for details.
 */
@Composable
fun SkiScreen(vm: AppViewModel) {
    val mapState by vm.mapState.collectAsStateWithLifecycle()
    val rec by vm.tracker.state.collectAsStateWithLifecycle()
    val route by vm.activeRoute.collectAsStateWithLifecycle()
    val friends by vm.friends.friends.collectAsStateWithLifecycle()
    val contributions by vm.contributions.all.collectAsStateWithLifecycle()
    val group by vm.regroup.summary.collectAsStateWithLifecycle()
    val shareView by vm.container.rideShares.view.collectAsStateWithLifecycle()
    // Following a friend's shared ride: their marker stands out.
    val leaderId = shareView.following?.takeIf { !it.ended }?.owner?.id
    val sp = vm.container.speech()
    var showSearch by remember { mutableStateOf(false) }
    var showRoute by remember { mutableStateOf(false) }
    var focus by remember { mutableStateOf<BoundingBox?>(null) }
    /** The location button's pending fix: a tap on the Exploring card cancels it, so it can't pull the camera to me after. */
    var locateJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    /** Where the map rests (is it still over the area being explored?). */
    var cameraView by remember { mutableStateOf<BoundingBox?>(null) }
    var focusedLeg by remember { mutableStateOf<Int?>(null) }
    var problemPoi by remember { mutableStateOf<PointOfInterest?>(null) }
    var reporting by remember { mutableStateOf(false) }
    var showConditions by remember { mutableStateOf(false) }
    // The live drawer: 0 peek, 1 half, 2 full (all the way up, over the search bar and the cards). A new day opens half way.
    var drawer by remember(rec.startedAt) { mutableIntStateOf(1) }
    val drawerFull = rec.isRecording && drawer == 2
    val selectedPoiState by vm.selectedPoi.collectAsStateWithLifecycle()
    val selectedWayState by vm.selectedWay.collectAsStateWithLifecycle()
    val selectedPoi = selectedPoiState
    val selectedWay = selectedWayState
    val map = mapState?.first
    val auto = vm.container.autoResort
    val browsing by auto.browsing.collectAsStateWithLifecycle()
    val onLocation by vm.onLocation.collectAsStateWithLifecycle()
    val away by auto.away.collectAsStateWithLifecycle()
    val areaNames by auto.names.collectAsStateWithLifecycle()
    val loadingName by vm.resorts.loadingName.collectAsStateWithLifecycle()
    var awayDismissed by remember { mutableStateOf(false) }
    LaunchedEffect(away) { if (away) awayDismissed = false }
    // Home from exploring: the away card may show again (it was dismissed to go exploring).
    LaunchedEffect(browsing) { if (!browsing) awayDismissed = false }
    // START only when I'm physically at the shown ski area: a fix from the last 15 minutes inside its box. However
    // the area was opened (Explore, search, Logbook, a friend, a link), position decides, not the way in.
    val shownInfo by vm.resorts.info.collectAsStateWithLifecycle()
    val minute by produceState(Time.now()) { while (true) { kotlinx.coroutines.delay(60_000); value = Time.now() } }
    val freshFix = rec.lastPoint?.takeIf { maxOf(minute, Time.now()) - it.time < 15 * 60 }
    val areaBox = shownInfo?.takeIf { it.id == map?.id }?.box ?: map?.boundingBox
    val atArea = map != null && freshFix != null && areaBox?.expanded(app.pistio.core.map.ResortFinder.MARGIN)?.contains(freshFix.coordinate) == true
    val startReason = when {
        rec.isRecording -> "recording"
        map == null -> "no_map"
        rec.lastPoint == null -> "no_fix"
        freshFix == null -> "stale_fix"
        !atArea -> if (browsing) "exploring" else "outside_area"
        else -> "at_area"
    }
    LaunchedEffect(startReason, map?.id) {
        app.pistio.android.Diag.log("ski", "start_card", mapOf("shown" to (startReason == "at_area"), "reason" to startReason, "area" to map?.id))
    }
    val context = androidx.compose.ui.platform.LocalContext.current
    val uiScope = rememberCoroutineScope()

    // Open on where I am (if I'm in this ski area), otherwise the whole area. Not when you zoomed in there yourself.
    // Opened on purpose (Explore, a resort page): the camera goes there, else it stays over my area, and settling
    // there would end the visit.
    LaunchedEffect(map?.id) {
        // The area closed (left it, or back home from Explore): the camera stays put or goes where "where I am" sends
        // it. Setting null here in the same frame as that would swallow the move.
        if (map == null) return@LaunchedEffect
        // Home after panning away from an explored area: my resort opens under the camera, which stays put.
        if (auto.takeHoldCamera()) return@LaunchedEffect
        if (browsing && !auto.exploringOnPurpose(map?.id)) return@LaunchedEffect
        val me = rec.lastPoint?.coordinate
        focus = if (map != null && me != null && map.boundingBox?.contains(me) == true) BoundingBox.around(me, 1_500.0) else map?.boundingBox
    }
    LaunchedEffect(selectedWayState?.id) { selectedWayState?.let { focus = BoundingBox.enclosing(it.geometry) } }
    val nearbyPanel by vm.navigator.nearbyPanel.collectAsStateWithLifecycle()
    LaunchedEffect(nearbyPanel) {
        val p = nearbyPanel ?: return@LaunchedEffect
        val pts = p.options.map { it.poi.coordinate } + listOfNotNull(rec.lastPoint?.coordinate?.takeIf { !p.away })
        BoundingBox.enclosing(pts)?.let { b ->
            // Leave room for the sheet over the bottom half.
            val dLat = maxOf(b.maxLatitude - b.minLatitude, 0.004)
            focus = BoundingBox(b.minLatitude - dLat * 1.6, b.minLongitude - 0.002, b.maxLatitude + dLat * 0.3, b.maxLongitude + 0.002)
        }
    }

    // Friends' pictures on their map markers: load them, and redraw when one arrives.
    val socialGraph by vm.social.graph.collectAsStateWithLifecycle()
    val nudgeState by vm.container.friendNudge.state.collectAsStateWithLifecycle()
    @Suppress("UNUSED_VARIABLE") val photosVersion by app.pistio.android.data.Photos.version.collectAsStateWithLifecycle()
    val pictureOf: (String) -> String? = { id -> socialGraph.friends.firstOrNull { it.id == id }?.picture ?: vm.social.person(id)?.picture }
    LaunchedEffect(socialGraph.friends.map { it.picture }) { socialGraph.friends.forEach { app.pistio.android.data.Photos.load(it.picture) } }
    var friendSheet by remember { mutableStateOf<String?>(null) }
    // "Show on map": about 1.3 km around them, or both of us when I'm within 2 km; pin highlighted for a moment,
    // their heading route drawn for a minute.
    var shownFriend by remember { mutableStateOf<String?>(null) }
    var spotlight by remember { mutableStateOf<String?>(null) }
    val showFriend by vm.showFriendOnMap.collectAsStateWithLifecycle()
    LaunchedEffect(showFriend) {
        val id = showFriend ?: return@LaunchedEffect
        vm.showFriendOnMap.value = null
        val f = friends.firstOrNull { it.id == id } ?: return@LaunchedEffect
        val pts = mutableListOf(f.position)
        rec.lastPoint?.coordinate?.takeIf { it.distanceTo(f.position) < 2_000.0 }?.let { pts += it }
        f.heading?.let { pts += app.pistio.core.Coordinate(it.lat, it.lon) }
        val near = BoundingBox.around(f.position, 650.0)
        focus = if (pts.size == 1) near else BoundingBox.enclosing(pts)?.let { b ->
            val dLat = (b.maxLatitude - b.minLatitude) * 0.25; val dLon = (b.maxLongitude - b.minLongitude) * 0.25
            BoundingBox(minOf(b.minLatitude - dLat, near.minLatitude), minOf(b.minLongitude - dLon, near.minLongitude),
                maxOf(b.maxLatitude + dLat, near.maxLatitude), maxOf(b.maxLongitude + dLon, near.maxLongitude))
        } ?: near
        shownFriend = id
        spotlight = id
        kotlinx.coroutines.delay(3_000); if (spotlight == id) spotlight = null
        kotlinx.coroutines.delay(57_000); if (shownFriend == id) shownFriend = null
    }
    // A tapped message notification: that friend's sheet, with the conversation.
    val openFriend by vm.openFriendSheet.collectAsStateWithLifecycle()
    LaunchedEffect(openFriend) {
        val id = openFriend ?: return@LaunchedEffect
        vm.openFriendSheet.value = null
        friendSheet = id
    }
    friendSheet?.let { id -> FriendSheet(vm, id, onDismiss = { friendSheet = null }) }
    // Friends already skiing here today (before my day starts): on the Start card instead of the tagline.
    val friendsLoadedAt by vm.container.friends.loadedAt.collectAsStateWithLifecycle()
    val skiing = vm.container.friendsSkiing(friends, friendsLoadedAt, rec.isRecording)
    val showSkiing: (List<app.pistio.android.data.Friend>) -> Unit = { list ->
        app.pistio.android.Diag.log("friends_skiing", "tap", mapOf("n" to list.size))
        BoundingBox.enclosing(list.map { it.position })?.let { b ->
            focus = if (list.size == 1) BoundingBox.around(b.center, 1_200.0) else b.expanded(600.0)
        }
        // One friend: their sheet too (a real one, on the map).
        list.singleOrNull()?.takeIf { f -> friends.any { it.id == f.id } }?.let { friendSheet = it.id }
    }
    val density = androidx.compose.ui.platform.LocalDensity.current.density
    val tracking = rec.isRecording && rec.segments.any { it.kind != app.pistio.core.activity.ActivityKind.STOPPED }
    // One speed-colour analysis per recording; the track is redrawn only when the tracker publishes a new one (~10 s).
    val speedTrack = remember(rec.startedAt) { app.pistio.core.activity.LiveSpeedTrack() }
    // The live state too: on a lift, the newest stretch is drawn dashed, not as a run (see LiveTrack).
    val trackLayer = remember(speedTrack, rec.track, rec.segments, rec.state, tracking) {
        if (tracking) trackItems(speedTrack, rec.track, rec.segments, rec.state, density) else emptyList()
    }
    val items = buildList {
        // Where you skied today: on top of the slopes, under friends and pins.
        addAll(trackLayer)
        // The tapped slope or lift glows so it's obvious which one the sheet is about.
        selectedWay?.let { add(MapItem.Line(it.geometry, Brand.Teal.copy(alpha = 0.55f), 26f)) }
        route?.let { r -> addAll(routeItems(r.shown, map?.ways.orEmpty(), focusedLeg)) }
        // The friend whose sheet is open: their way to where they're heading.
        (friendSheet ?: shownFriend)?.let { id -> friends.firstOrNull { it.id == id }?.let { addAll(headingItems(vm, it)) } }
        nearbyPanel?.options?.forEachIndexed { i, o -> add(MapItem.Numbered(o.poi.coordinate, i + 1, o.poi.name ?: o.poi.displayName)) }
        val g = group
        if (g != null) {
            g.members.forEach { m -> m.route?.let { add(MapItem.Line(it.geometry, Brand.Navy.copy(alpha = 0.35f), 6f)) } }
            g.members.forEach { m -> add(MapItem.Friend(m.position, m.name, null, stale = false, concern = m.concern, id = m.id,
                photo = app.pistio.android.data.Photos.cached(pictureOf(m.id)))) }
        } else {
            // Group mode or friends nearby: the service already shows only who the mode says.
            friends
                .forEach { f -> add(MapItem.Friend(f.position, f.name, f.activity.color, f.isStale(), ((app.pistio.core.Time.now() - f.updatedAt) / 60).toInt(),
                    id = f.id, photo = app.pistio.android.data.Photos.cached(pictureOf(f.id)), highlight = f.id == leaderId || f.id == spotlight,
                    liftKind = app.pistio.core.activity.LiveStatus.friendLiftKind(f.activity, mapState?.first, f.position))) }
        }
        rec.lastPoint?.let { add(MapItem.Dot(it.coordinate, Brand.Blue, "You", 5.0)) }
        if (contributions.isNotEmpty()) {
            val now = app.pistio.core.Time.now()
            vm.contributions.activeReports(map?.id).forEach {
                val label = LiveReportStyle.reportLabel(it, now, sp)
                val caption = if (it.kind.isLiveReport) label + " · " + LiveReportStyle.confidence(it, now, sp) else label
                add(MapItem.Pin(it.coordinate, caption))
            }
        }
        areaNames.filter { it.id != map?.id }.forEach { add(MapItem.Area(it.box.center, it.name, it.id)) }
    }

    /** Out of Explore, to where I am: the away card again (it may have been closed), one fix, me at street zoom. */
    fun backToMe() {
        locateJob?.cancel()
        if (browsing) auto.endExplore()
        awayDismissed = false
        locateJob = uiScope.launch { focus = locateWhileExploring(vm, context, null) ?: focus }
    }

    Box(Modifier.fillMaxSize()) {
        SkiMap(map, items, focus, Modifier.fillMaxSize(), onPoiTap = { vm.selectedPoi.value = it; vm.selectedWay.value = null },
            onWayTap = { vm.selectedWay.value = it; vm.selectedPoi.value = null },
            onFriendTap = { friendSheet = it },
            onAreaTap = { id -> areaNames.firstOrNull { it.id == id }?.let { focus = BoundingBox.around(it.box.center, 3_500.0) } },
            onCameraSettled = { cameraView = it; auto.cameraSettled(it) }, fadedPistes = tracking)

        Column(Modifier.align(Alignment.TopCenter).fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SearchPill(
                // No area open: the pill searches ski areas (Explore, typing).
                title = map?.name ?: sp.t("Search ski areas", "Caută zone de schi"),
                placeholder = map == null,
                hint = if (map != null) remember(map.id) { app.pistio.core.conditions.AreaCounts.of(map) }.label(sp) else null,
                onClick = {
                    if (map != null) showSearch = true
                    else {
                        app.pistio.android.Usage.tap("topbar_search_areas")
                        vm.exploreSearchFocus.value = true
                        vm.showExplore.value = true
                    }
                },
                onLocate = {
                    app.pistio.android.Diag.log("ui", "tap", mapOf("control" to "my_location", "exploring" to (map != null && !atArea)))
                    // Exploring or away: back to where I am (out of Explore, the away card or my resort). At my resort: follow.
                    if (browsing || !atArea) backToMe()
                    else focus = rec.lastPoint?.let { BoundingBox.around(it.coordinate, 400.0) } ?: map?.boundingBox
                },
            )
            OfflineBadge(vm, sp)
            val openInfo by vm.resorts.info.collectAsStateWithLifecycle()
            if (map != null && !drawerFull) openInfo?.let { info -> ConditionsLine(vm, info) { app.pistio.android.Usage.tap("conditions_expand", mapOf("area" to info.id)); showConditions = true } }
            // Scrolls sideways when the chips don't fit, like the iPhone's row; a chip never wraps.
            if (map != null) Row(Modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SkiModeChip(vm)
                // Things to do here: only when I'm here (not exploring another area, not away).
                if (onLocation) ReportChip(sp.t("Report", "Raportează")) { reporting = true }
                if (onLocation) MapChip(sp.t("Toilets", "Toalete"), Icons.Filled.Wc) { vm.findNearby(Need.TOILETS) }
                if (onLocation) MapChip(sp.t("Food", "Mâncare"), Icons.Filled.Restaurant) { vm.findNearby(Need.FOOD) }
                if (onLocation && group == null && route == null && friends.isNotEmpty() && rec.lastPoint != null) {
                    MapChip(sp.t("Wait for group", "Așteaptă grupul"), Icons.Filled.Groups) { vm.waitForGroup() }
                }
            }
            if (map != null || browsing) AreaLoadingChip(vm, sp)
            NearbyBanner(vm)
        }

        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().then(if (drawerFull) Modifier.fillMaxHeight().statusBarsPadding() else Modifier),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!drawerFull) Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.Bottom) {
                if (map != null) {
                    FitText(OsmImporter.ATTRIBUTION + " · relief © OpenTopoMap", style = MaterialTheme.typography.labelSmall,
                        fontSize = 9.sp, color = Color(0xFF444444), maxLines = 3, minScale = 0.6f,
                        modifier = Modifier.weight(1f).background(Color.White.copy(alpha = 0.7f), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp))
                } else Spacer(Modifier.weight(1f))
                Spacer(Modifier.width(12.dp))
                VoiceButton(vm, Modifier)
            }
            if (!drawerFull) Column(Modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                shareView.offer?.let { RideShareOfferCard(vm, it) }
                route?.let { RouteBanner(vm, it, onOpen = { showRoute = true }, onClose = { vm.follow(null, "") }) }
                group?.let { g ->
                    GroupCard(g, sp, onStop = { vm.regroup.stop() }, onMeetElsewhere = g.alternative?.let { alt ->
                        {
                            vm.regroup.stop()
                            alt.routes["me"]?.let { vm.follow(it, alt.meetingName) }
                        }
                    })
                }
                val awayPrompt = (map == null || away) && !awayDismissed && !browsing
                if (awayPrompt) WelcomeCard(vm, sp, onClose = if (map != null) ({ awayDismissed = true }) else null)
                // "Skiing is better with friends": only when nothing else is on the map, and never while recording.
                // Friends already skiing (on the Start card) say it better: then no nudge.
                if (!awayPrompt && shareView.offer == null && route == null && group == null && skiing.isEmpty() &&
                    vm.container.friendNudge.shows(app.pistio.core.social.FriendNudgePlace.HOME, nudgeState, socialGraph.friends.size, rec.isRecording)) {
                    FriendNudgeCard(vm, sp, socialGraph.friends.size)
                }
            }
            if (rec.isRecording) RecordingPanel(vm, sp, drawer, { drawer = it }, if (drawerFull) Modifier.weight(1f) else Modifier)
            // Away from the slopes there's nothing to start; exploring another area is a read-only visit.
            else if (atArea) StartPanel(vm, sp, map?.name, skiing, pictureOf, showSkiing)
            else if (map != null && (browsing || awayDismissed || (freshFix != null && !((map == null || away) && !awayDismissed)))) ExploringBar(vm, sp, map.name, toSlopes = {
                // The camera back over the area I'm exploring (after a pan or a zoom). Still exploring.
                locateJob?.cancel()
                vm.resorts.info.value?.box?.let { b -> val f = b.expanded(300.0); focus = if (focus == f) b.expanded(301.0) else f }
            })
        }
    }

    if (showConditions) vm.resorts.info.value?.let { info ->
        ModalBottomSheet(onDismissRequest = { showConditions = false }) { ConditionsPanel(vm, info) { showConditions = false } }
    }
    nearbyPanel?.let { p ->
        ModalBottomSheet(onDismissRequest = { vm.navigator.closeNearby() }) { NearbySheet(vm, p) }
    }

    if (showSearch && map != null) {
        ModalBottomSheet(onDismissRequest = { showSearch = false }) {
            SlopeSearch(vm, onShow = { way ->
                showSearch = false
                vm.selectedWay.value = way
                focus = BoundingBox.enclosing(way.geometry)
            })
        }
    }
    selectedWay?.let { way ->
        if (map != null) ModalBottomSheet(onDismissRequest = { vm.selectedWay.value = null }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)) {
            WaySheet(vm, sp, way, map,
                onPick = { other -> vm.selectedWay.value = other; focus = BoundingBox.enclosing(other.geometry) },
                onPoi = { vm.selectedWay.value = null; vm.selectedPoi.value = it },
                onDone = { vm.selectedWay.value = null })
        }
    }
    selectedPoi?.let { poi ->
        val current = map?.pointsOfInterest?.firstOrNull { it.id == poi.id } ?: poi
        ModalBottomSheet(onDismissRequest = { vm.selectedPoi.value = null }) {
            PoiSheet(current, sp.isRomanian,
                onGo = if (onLocation) ({ vm.navigateTo(current); vm.selectedPoi.value = null }) else null,
                onReport = { level -> vm.reportToilets(current, level) },
                onProblem = { problemPoi = current; vm.selectedPoi.value = null })
        }
    }
    if (reporting) ModalBottomSheet(onDismissRequest = { reporting = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        LiveReportSheet(vm, sp) { reporting = false }
    }
    problemPoi?.let { p ->
        ModalBottomSheet(onDismissRequest = { problemPoi = null }) { ReportProblemSheet(vm, poi = p) { problemPoi = null } }
    }
    // A route picked on screen opens as an itinerary first (time, distance, steps, Go).
    LaunchedEffect(route?.awaitingStart) { if (route?.awaitingStart == true) showRoute = true }
    LaunchedEffect(route?.route) { focusedLeg = null }
    if (showRoute) route?.let { r ->
        ModalBottomSheet(onDismissRequest = { showRoute = false }) {
            Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(16.dp).navigationBarsPadding()) {
                Text(r.title, style = MaterialTheme.typography.titleLarge)
                // The itinerary at a glance: how long, how far, and what it respects.
                // ETA before Go: "≈ 18 min · arrive 14:32", then "3.2 km · 2 lifts".
                val tick by produceState(Time.now()) { while (true) { kotlinx.coroutines.delay(30_000); value = Time.now() } }
                key(tick) {
                    Text(vm.navigator.arrivalLine(if (r.awaitingStart) r.route.duration else r.remainingSeconds),
                        fontFamily = PistioType.Display, fontSize = 28.sp, color = Brand.Blue)
                }
                Text(app.pistio.core.routing.RouteAdvice.detailLine(r.route, sp),
                    style = MaterialTheme.typography.titleMedium, color = Brand.Navy)
                val prefs = vm.settings.current.routePrefs.summary(sp)
                if (prefs.isNotEmpty()) Text(prefs, style = MaterialTheme.typography.bodyMedium)
                if (r.route.avoidedSlopes.isNotEmpty()) Text("⚠ " + sp.t("Only way there includes ${r.route.avoidedSlopes.joinToString()}.", "Singura cale trece pe ${r.route.avoidedSlopes.joinToString()}."),
                    style = MaterialTheme.typography.bodyMedium, color = Color(0xFFB45309))
                if (r.route.liftsClosed) Text(sp.t("The lifts have closed for today: this is the way for when they open.", "Instalațiile s-au închis azi: acesta e drumul pentru când se deschid."),
                    style = MaterialTheme.typography.bodyMedium, color = Color(0xFFB45309))
                if (r.awaitingStart) androidx.compose.material3.Button(onClick = { vm.startRoute(); showRoute = false },
                    Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = Brand.Blue)) { Text(sp.t("Go", "Pornim"), fontWeight = androidx.compose.ui.text.font.FontWeight.Bold) }
                r.previewArea?.let { Text(sp.t("Directions start once you're at $it.", "Indicațiile încep când ajungi în $it."), style = MaterialTheme.typography.bodyMedium) }
                Spacer(Modifier.padding(6.dp))
                RouteSteps(r.shown, map?.ways.orEmpty(), focusedLeg, sp) { leg ->
                    focusedLeg = leg
                    // That part of the way above the sheet; tapped again, the whole way.
                    val pts = leg?.let { i -> app.pistio.core.routing.Itinerary.legs(r.shown, map?.ways.orEmpty()).getOrNull(i) }
                        ?.let { l -> r.shown.geometry.subList(l.startIndex, minOf(l.endIndex + 1, r.shown.geometry.size)) } ?: r.shown.geometry
                    BoundingBox.enclosing(pts)?.let { b ->
                        val dLat = maxOf(b.maxLatitude - b.minLatitude, 0.003)
                        focus = BoundingBox(b.minLatitude - dLat * 1.4, b.minLongitude - 0.001, b.maxLatitude + dLat * 0.2, b.maxLongitude + 0.001)
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchPill(title: String, hint: String?, onClick: () -> Unit, onLocate: () -> Unit, placeholder: Boolean = false) {
    Surface(Modifier.fillMaxWidth().testTag("top_search").clickable(onClick = onClick), shape = RoundedCornerShape(28.dp), shadowElevation = 6.dp,
        color = MaterialTheme.colorScheme.surface) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Search, null, tint = Brand.Navy)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                if (placeholder) Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                else Text(title, style = MaterialTheme.typography.titleMedium, color = Brand.Navy, maxLines = 2, overflow = TextOverflow.Ellipsis)
                hint?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            IconButton(onClick = onLocate) { Icon(Icons.Filled.MyLocation, "Show where I am", tint = Brand.Blue) }
        }
    }
}

/** The Waze-style report button: warm and loud against the cold map so it's easy to find with gloves on. */
@Composable
private fun ReportChip(label: String, onClick: () -> Unit) {
    AssistChip(onClick = onClick, label = { Text(label, fontWeight = FontWeight.ExtraBold, maxLines = 1, softWrap = false) },
        leadingIcon = { Icon(Icons.Filled.Campaign, null, Modifier.size(18.dp)) },
        colors = AssistChipDefaults.assistChipColors(containerColor = Color(0xFFC2410C), labelColor = Color.White, leadingIconContentColor = Color.White),
        elevation = AssistChipDefaults.assistChipElevation(elevation = 3.dp), border = null)
}

@Composable
private fun MapChip(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    AssistChip(onClick = onClick, label = { Text(label, maxLines = 1, softWrap = false) }, leadingIcon = { Icon(icon, null, Modifier.size(18.dp)) },
        colors = AssistChipDefaults.assistChipColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = AssistChipDefaults.assistChipElevation(elevation = 3.dp), border = null)
}

/** Night-sky bottom panel shared by Start and the live day. */
@Composable
private fun NightPanel(fill: Boolean = false, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    val tall = if (fill) Modifier.fillMaxHeight() else Modifier
    Surface(Modifier.fillMaxWidth().then(tall), shape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp), shadowElevation = 16.dp, color = Color.Transparent) {
        Column(tall.background(Brand.hero).padding(horizontal = 22.dp, vertical = 18.dp), content = content)
    }
}

/**
 * The one big button, on a night-sky card. Arriving at a ski area it greets you by name ("Welcome to Madonna di
 * Campiglio"). Asks for location (and notifications) the first time.
 */
@Composable
private fun StartPanel(
    vm: AppViewModel, sp: Speech, resortName: String?,
    skiing: List<app.pistio.android.data.Friend> = emptyList(), pictureOf: (String) -> String? = { null },
    onSkiingTap: (List<app.pistio.android.data.Friend>) -> Unit = {},
) {
    // Seen: logged once per change in how many (no names).
    var loggedSkiing by remember { mutableIntStateOf(0) }
    LaunchedEffect(skiing.size) {
        if (skiing.isNotEmpty() && skiing.size != loggedSkiing) app.pistio.android.Diag.log("friends_skiing", "impression", mapOf("n" to skiing.size))
        loggedSkiing = skiing.size
    }
    val settings by vm.settings.state.collectAsStateWithLifecycle()
    val welcomeRaw by vm.container.autoResort.welcome.collectAsStateWithLifecycle()
    val welcome = welcomeRaw
    var denied by remember { mutableStateOf(false) }
    val start = {
        app.pistio.android.Diag.log("ui", "tap", mapOf("control" to "start", "area" to vm.mapState.value?.first?.id))
        vm.container.autoResort.dismissWelcome(); vm.tracker.startRecording()
        // Developer demo (adb shell setprop debug.pistio.demoday 1): a made-up morning on the open map.
        val here = vm.tracker.state.value.lastPoint?.coordinate
        val resort = vm.mapState.value?.first
        if (here != null && resort != null && app.pistio.android.data.DemoSwitch.on()) {
            val demo = app.pistio.core.activity.DemoDay.track(resort, here, app.pistio.core.Time.now())
            vm.tracker.loadDemo(if (app.pistio.android.data.DemoSwitch.midLift()) app.pistio.core.activity.DemoDay.midLift(demo, app.pistio.core.Time.now()) else demo)
        }
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if (granted[Manifest.permission.ACCESS_FINE_LOCATION] == true) start() else denied = true
    }
    // At the largest text sizes the words need the card's whole width: START goes under them.
    val stacked = androidx.compose.ui.platform.LocalDensity.current.fontScale >= 1.5f
    val words: @Composable (Modifier) -> Unit = { mod ->
            Column(mod, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                val name = welcome ?: resortName
                Text((if (welcome != null) sp.t("Welcome to", "Bun venit la") else if (name != null) sp.t("Today at", "Azi la")
                    else sp.t("Ready to ride?", "Gata de pârtie?")).uppercase(),
                    style = MaterialTheme.typography.labelMedium, color = Brand.Teal, letterSpacing = 1.5.sp)
                FitText((name ?: sp.t("Let's go", "Hai pe pârtie")).uppercase(), style = MaterialTheme.typography.headlineMedium,
                    color = Color.White, maxLines = 2, minScale = 0.6f)
                if (skiing.isEmpty()) Text(sp.t("Runs, lifts, speed, and where your crew is.", "Coborâri, instalații, viteză și unde e gașca."),
                    style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.72f))
                else FriendsSkiingRow(skiing, sp, pictureOf) { onSkiingTap(skiing) }
                if (settings.autoStartDay && vm.container.presence.hasBackgroundPermission) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                    Icon(Icons.Filled.Notifications, null, Modifier.size(14.dp), tint = Brand.Teal)
                    Spacer(Modifier.width(4.dp))
                    Text(sp.t("Starts by itself on your first lift", "Pornește singură la primul teleschi"), style = MaterialTheme.typography.labelMedium, color = Brand.Teal)
                }
                if (denied) Text(sp.t("Location is off. Allow it in system settings to record.", "Locația e oprită. Permite-o din setări ca să înregistrezi."),
                    color = Brand.Signal, style = MaterialTheme.typography.bodySmall)
            }
    }
    // A glowing ring around a gradient disc: the one thing to press.
    val button: @Composable () -> Unit = {
            Box(Modifier.size(112.dp).background(Brand.Teal.copy(alpha = 0.16f), CircleShape).padding(8.dp)) {
                Box(Modifier.fillMaxSize().background(Brand.glow, CircleShape).clickable {
                    if (vm.tracker.hasPermission) start()
                    else ask.launch(buildList {
                        add(Manifest.permission.ACCESS_FINE_LOCATION); add(Manifest.permission.ACCESS_COARSE_LOCATION)
                        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
                    }.toTypedArray())
                }, contentAlignment = Alignment.Center) {
                    Text("START", fontFamily = PistioType.Display, fontSize = 26.sp, letterSpacing = 1.5.sp, color = Color.White)
                }
            }
    }
    NightPanel {
        if (stacked) Column(Modifier.testTag("start_panel").fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            words(Modifier.fillMaxWidth())
            button()
        } else Row(Modifier.testTag("start_panel"), verticalAlignment = Alignment.CenterVertically) {
            words(Modifier.weight(1f))
            Spacer(Modifier.width(14.dp))
            button()
        }
    }
}

/**
 * In another ski area (Explore, or zoomed in over it): its name, how far, and two round buttons: the slopes (the
 * camera back over the area) and its page. No START. Home is the map's own location button; panning well away goes
 * home by itself (AutoResort.cameraSettled).
 */
@Composable
private fun ExploringBar(vm: AppViewModel, sp: Speech, name: String, toSlopes: () -> Unit) {
    val rec by vm.tracker.state.collectAsStateWithLifecycle()
    val info by vm.resorts.info.collectAsStateWithLifecycle()
    // "You're 120 km away": from my last fix (any age), the ski area's box.
    val km = info?.let { i -> (rec.lastPoint?.coordinate ?: vm.container.autoResort.lastHere())?.let { vm.container.autoResort.kmTo(i, it) } }
    NightPanel {
        Row(Modifier.testTag("exploring_bar"), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).testTag("exploring_card")) {
                Text(sp.t("Exploring", "Explorezi").uppercase(), style = MaterialTheme.typography.labelMedium, color = Brand.Teal, letterSpacing = 1.5.sp)
                FitText(name.uppercase(), style = MaterialTheme.typography.headlineSmall, color = Color.White, maxLines = 3, minScale = 0.5f)
                km?.let { Text(sp.t("You're $it km away", "Ești la $it km"), style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.75f)) }
            }
            Spacer(Modifier.width(10.dp))
            ExploringRoundButton(Icons.Filled.Terrain, sp.t("Show the slopes", "Arată pârtiile"), "exploring_slopes") {
                app.pistio.android.Diag.log("ui", "tap", mapOf("control" to "exploring_slopes", "area" to info?.id))
                toSlopes()
            }
            Spacer(Modifier.width(8.dp))
            ExploringRoundButton(Icons.Filled.Info, sp.t("Conditions", "Condiții"), "exploring_info") {
                app.pistio.android.Diag.log("ui", "tap", mapOf("control" to "exploring_info", "area" to info?.id))
                vm.resorts.info.value?.let { vm.resortPage.value = it }
            }
        }
    }
}

@Composable
private fun ExploringRoundButton(icon: androidx.compose.ui.graphics.vector.ImageVector, description: String, tag: String, onClick: () -> Unit) {
    Box(Modifier.size(44.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.14f)).clickable(onClick = onClick).testTag(tag)
        .semantics { contentDescription = description; role = androidx.compose.ui.semantics.Role.Button },
        contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = Color.White, modifier = Modifier.size(22.dp))
    }
}

/** "Sergiu and Daniel are already skiing. Let's go!" with their pictures; tap shows them on the map. */
@Composable
private fun FriendsSkiingRow(skiing: List<app.pistio.android.data.Friend>, sp: Speech, pictureOf: (String) -> String?, onTap: () -> Unit) {
    val line = app.pistio.core.social.FriendsSkiing.line(skiing.map { it.name }, sp)
    Row(Modifier.padding(vertical = 4.dp).clip(RoundedCornerShape(12.dp)).clickable(onClick = onTap).semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically) {
        Row(horizontalArrangement = Arrangement.spacedBy((-10).dp)) {
            skiing.take(3).forEach { f -> PersonAvatar(f.name, pictureOf(f.id), size = 30, ring = Brand.Navy, ringWidth = 2) }
        }
        Spacer(Modifier.width(10.dp))
        Text(line, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 2,
            overflow = TextOverflow.Ellipsis)
    }
}

/** Live day: what I'm doing, a big clock, poster numbers, and a deliberate Finish. */
/** A live number with a smaller unit beside it; three equal columns. */
@Composable
private fun LiveStat(value: String, unit: String, label: String, modifier: Modifier, color: Color = Color.White) {
    Column(modifier) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, fontFamily = PistioType.Display, fontSize = 30.sp, color = color, maxLines = 1)
            if (unit.isNotEmpty()) Text(" $unit", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold,
                color = color.copy(alpha = 0.75f), modifier = Modifier.padding(bottom = 5.dp), maxLines = 1)
        }
        Text(label.uppercase(), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp,
            color = Color.White.copy(alpha = 0.6f), maxLines = 1)
    }
}

/** Recording: a red dot that breathes. */
@Composable
private fun PulsingDot() {
    val t = androidx.compose.animation.core.rememberInfiniteTransition(label = "rec")
    val k by t.animateFloat(0f, 1f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(1400)), label = "pulse")
    Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.size(10.dp).graphicsLayer { scaleX = 1 + 1.2f * k; scaleY = scaleX; alpha = 1 - k }.background(Brand.Signal.copy(alpha = 0.5f), CircleShape))
        Box(Modifier.size(10.dp).background(Brand.Signal, CircleShape))
    }
}

/**
 * Live day, as a drawer: peek (what I'm doing, the clock, three numbers), half (all numbers, Finish), full (all the way
 * up: today's runs and lifts, scrolling, with Pause and Finish kept at the bottom). [stop]: 0 peek, 1 half, 2 full.
 */
@Composable
private fun RecordingPanel(vm: AppViewModel, sp: Speech, stop: Int, onStop: (Int) -> Unit, modifier: Modifier = Modifier) {
    val s by vm.tracker.state.collectAsStateWithLifecycle()
    val mapState by vm.mapState.collectAsStateWithLifecycle()
    var now by remember { mutableDoubleStateOf(Time.now()) }
    var confirm by remember { mutableStateOf(false) }
    var drag by remember { mutableFloatStateOf(0f) }
    val currentStop by androidx.compose.runtime.rememberUpdatedState(stop)
    LaunchedEffect(Unit) { while (true) { now = Time.now(); kotlinx.coroutines.delay(1000) } }
    val label = Color.White.copy(alpha = 0.6f)
    val st = s.liveStats
    Box(modifier.testTag("recording_panel").offset { androidx.compose.ui.unit.IntOffset(0, drag.coerceAtLeast(-60f).toInt()) }
        .pointerInput(Unit) {
            detectVerticalDragGestures(
                onDragEnd = {
                    val stop = currentStop
                    if (drag < -120f) onStop((stop + if (drag < -500f) 2 else 1).coerceAtMost(2))
                    else if (drag > 120f) onStop((stop - if (drag > 500f) 2 else 1).coerceAtLeast(0))
                    drag = 0f
                },
                onDragCancel = { drag = 0f },
            ) { change, dy -> change.consume(); drag += dy }
        }
        .animateContentSize()) {
    NightPanel(fill = stop == 2) {
        Box(Modifier.fillMaxWidth().padding(bottom = 6.dp).clickable(
            interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null,
            onClickLabel = sp.t("Show more or less", "Arată mai mult sau mai puțin")) { onStop((stop + 1) % 3) },
            contentAlignment = Alignment.Center) {
            Box(Modifier.size(44.dp, 5.dp).background(Color.White.copy(alpha = 0.4f), RoundedCornerShape(3.dp)))
        }
        // One status line: pulsing dot, "Recording · Skiing" / "· On Chairlift 56" / "· Paused"; altitude on the right.
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (s.isPaused) Box(Modifier.size(10.dp).background(Color.White.copy(alpha = 0.5f), CircleShape)) else PulsingDot()
            Spacer(Modifier.width(8.dp))
            // On a lift: its icon ahead of "On Chairlift 56", white on the night panel.
            app.pistio.core.activity.LiveStatus.liftKind(s.state, s.pause, mapState?.first, s.lastPoint?.coordinate)?.let { k ->
                Icon(k.imageVector, k.spokenName, tint = Color.White, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(6.dp))
            }
            Text(app.pistio.core.activity.LiveStatus.line(s.state, s.pause, mapState?.first, s.lastPoint?.coordinate, sp),
                style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = Color.White,
                maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            app.pistio.core.activity.LiveStatus.altitude(s.altitude ?: s.lastPoint?.altitude)?.let {
                Text(it, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.ExtraBold, color = Brand.Teal)
            }
        }
        Row(verticalAlignment = Alignment.Bottom) {
            Text(s.startedAt?.let { Format.clock(now - it) } ?: "0:00",
                style = if (stop == 1) MaterialTheme.typography.displaySmall else MaterialTheme.typography.headlineLarge, color = Color.White)
            Spacer(Modifier.width(10.dp))
            s.startedAt?.let { Text(sp.t("SINCE ", "DIN ") + Format.time(it), style = MaterialTheme.typography.labelSmall, color = label,
                letterSpacing = 0.8.sp, modifier = Modifier.padding(bottom = 6.dp)) }
        }
        Spacer(Modifier.height(10.dp))
        if (st.runs == 0) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
                Icon(Icons.Filled.DownhillSkiing, null, tint = Brand.Teal)
                Spacer(Modifier.width(10.dp))
                Text(sp.t("Your stats show up after your first run.", "Statisticile apar după prima coborâre."),
                    style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold, color = Color.White.copy(alpha = 0.85f))
            }
        } else Row {
            LiveStat("${st.runs}", "", sp.t("Runs", "Coborâri"), Modifier.weight(1f))
            LiveStat(Format.speedNumber(st.topSpeed), "km/h", sp.t("Top speed", "Viteză max"), Modifier.weight(1f), Brand.Teal)
            LiveStat(Format.distanceNumber(st.downhillDistance), Format.distanceUnit(st.downhillDistance), sp.t("Skied", "Schiat"), Modifier.weight(1f))
        }
        if (stop >= 1) {
            Spacer(Modifier.height(10.dp))
            if (st.runs > 0) Row {
                LiveStat(Format.speedNumber(st.averageSpeed), "km/h", sp.t("Typical speed", "Viteză tipică"), Modifier.weight(1f))
                LiveStat(Format.distanceNumber(st.verticalDescent), Format.distanceUnit(st.verticalDescent), sp.t("Vertical", "Diferență"), Modifier.weight(1f))
                LiveStat("${st.liftRides}", "", sp.t("Lifts", "Instalații"), Modifier.weight(1f))
            }
            val queue by vm.container.lastQueue.collectAsStateWithLifecycle()
            // Past tense, and gone 10 min after that ride: not "you're queueing" while you sit in a hut.
            val now by androidx.compose.runtime.produceState(System.currentTimeMillis() / 1000.0) {
                while (true) { kotlinx.coroutines.delay(30_000); value = System.currentTimeMillis() / 1000.0 }
            }
            queue?.let { q -> q.drawerLine(now, sp)?.let { line -> q to line } }?.let { (q, line) ->
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(9.dp).background(q.level.color, CircleShape))
                    Spacer(Modifier.width(8.dp))
                    Text(line,
                        style = MaterialTheme.typography.labelLarge, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f))
                    Text(sp.t("SHARED", "TRIMIS"), style = MaterialTheme.typography.labelSmall, color = Brand.Teal)
                }
            }
        }
        if (stop == 2) {
            // Runs and lift rides as they happened, newest on top; the list takes the rest of the screen and scrolls.
            Spacer(Modifier.height(12.dp))
            Text(sp.t("TODAY", "AZI"), style = MaterialTheme.typography.labelMedium, color = Brand.Teal, letterSpacing = 1.2.sp)
            if (s.timeline.isEmpty()) {
                Text(sp.t("Your runs and lifts show up here as you ski.", "Coborârile și urcările apar aici pe măsură ce schiezi."),
                    style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.75f))
                Spacer(Modifier.weight(1f))
            } else androidx.compose.foundation.lazy.LazyColumn(Modifier.weight(1f)) {
                items(s.timeline.asReversed(), key = { it.id }) { item ->
                    item.run?.let { LiveRunRow(it) }
                    item.lift?.let { LiveLiftRow(it, sp) }
                    HorizontalDivider(color = Color.White.copy(alpha = 0.15f))
                }
            }
        }
        if (stop >= 1) {
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                // Pause saves battery (low-power location, nothing recorded); an automatic pause resumes on its own.
                if (!s.demo) OutlinedButton(onClick = { app.pistio.android.Usage.tap(if (s.isPaused) "resume" else "pause"); if (s.isPaused) vm.tracker.resume() else vm.tracker.pause() }, Modifier.weight(1f),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Brand.Teal),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Brand.Teal)) {
                    Icon(if (s.isPaused) Icons.Filled.PlayArrow else Icons.Filled.Pause, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (s.isPaused) sp.t("Resume", "Reia") else sp.t("Pause", "Pauză"))
                }
                OutlinedButton(onClick = { confirm = true }, Modifier.weight(1f),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Brand.Signal),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Brand.Signal)) {
                    Text(sp.t("Finish ski day", "Încheie ziua de schi"), maxLines = 1)
                }
            }
        }
    }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(sp.t("Finish your ski day?", "Închei ziua de schi?")) },
        text = { Text(sp.t("It's saved to your logbook.", "Se salvează în jurnal.")) },
        confirmButton = { TextButton(onClick = { app.pistio.android.Usage.tap("finish", mapOf("points" to vm.tracker.state.value.pointCount)); confirm = false; vm.tracker.stopRecording() }) { Text(sp.t("Finish", "Închei")) } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text(sp.t("Keep recording", "Continui")) } },
    )
}

/** "3  1.2 km · 340 m down · 4 min   62 km/h" */
@Composable
private fun LiveRunRow(run: app.pistio.core.activity.RunSummary) {
    Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(36.dp).background(Color.White, CircleShape), contentAlignment = Alignment.Center) {
            Text("${run.number}", color = TrackColor, fontWeight = FontWeight.Black, fontSize = 18.sp)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("${Format.distance(run.distance)} · ${Format.distance(run.vertical)} ↓", color = Color.White,
                style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text("${Format.time(run.start)} · ${Format.duration(run.duration)}", color = Color.White.copy(alpha = 0.65f),
                style = MaterialTheme.typography.bodySmall)
        }
        Text(Format.speed(run.topSpeed), color = Brand.Teal, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Black)
    }
}

/**
 * A lift ride in the "Today" list, quieter than a run: its icon in a dashed ring, muted text, the climb on the right.
 * "Gondola 37 Spinale  10:42 · 6 min · queue 3 min   ↑ 600 m"
 */
@Composable
private fun LiveLiftRow(ride: app.pistio.core.activity.LiftRide, sp: Speech) {
    val details = listOfNotNull(Format.time(ride.start), Format.duration(ride.duration), app.pistio.core.activity.DayTimeline.waitLabel(ride, sp))
        .joinToString(" · ")
    Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(36.dp).background(Color.White.copy(alpha = 0.08f), CircleShape).drawBehind {
            val w = 1.5.dp.toPx()
            drawCircle(Color.White.copy(alpha = 0.45f), radius = size.minDimension / 2 - w / 2,
                style = androidx.compose.ui.graphics.drawscope.Stroke(w, pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx()))))
        }, contentAlignment = Alignment.Center) {
            Icon(ride.kind.imageVector, ride.kind.spokenName, tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(app.pistio.core.activity.DayTimeline.title(ride, sp), color = Color.White.copy(alpha = 0.8f),
                style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(details, color = Color.White.copy(alpha = 0.55f), style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Text("↑ ${Format.distance(ride.vertical)}", color = Color.White.copy(alpha = 0.6f), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.ExtraBold)
    }
}

/** "George is nearby": a friend from my crew just came within a few hundred metres after a while away. */
@Composable
private fun NearbyBanner(vm: AppViewModel) {
    val alert by vm.container.nearby.last.collectAsStateWithLifecycle()
    val a = alert ?: return
    LaunchedEffect(a.friendId, a.title) { kotlinx.coroutines.delay(20_000); vm.container.nearby.dismiss() }
    Surface(Modifier.fillMaxWidth().clickable { vm.container.nearby.dismiss() }, shape = RoundedCornerShape(22.dp), shadowElevation = 8.dp,
        color = Color.Transparent) {
        Row(Modifier.background(Brand.glow).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(38.dp).background(Color.White, CircleShape), contentAlignment = Alignment.Center) {
                Text(a.name.take(1).uppercase(), fontFamily = PistioType.Display, fontSize = 18.sp, color = Brand.Blue)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(a.title, style = MaterialTheme.typography.titleMedium, color = Color.White, fontWeight = FontWeight.ExtraBold)
                Text(a.text, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.9f), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** No ski area yet. Pistio normally picks it from where you are; this is the fallback. */
@Composable
private fun WelcomeCard(vm: AppViewModel, sp: Speech, onClose: (() -> Unit)? = null) {
    val loading by vm.resorts.loading.collectAsStateWithLifecycle()
    val error by vm.resorts.error.collectAsStateWithLifecycle()
    val rec by vm.tracker.state.collectAsStateWithLifecycle()
    Card(Modifier.fillMaxWidth().testTag("away_card")) { Box {
        onClose?.let { close ->
            IconButton(onClick = close, Modifier.align(Alignment.TopEnd)) {
                Icon(androidx.compose.material.icons.Icons.Filled.Close, contentDescription = sp.t("Close", "Închide"), tint = Color(0xFF5B6475))
            }
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val failedArea by vm.resorts.failed.collectAsStateWithLifecycle()
            if (loading || failedArea != null) {
                AreaLoadingChip(vm, sp)
                return@Column
            }
            Image(painterResource(R.drawable.pistio_logo), contentDescription = "Pistio", Modifier.height(36.dp))
            Text(sp.t("You're not at a ski area.", "Nu ești într-o zonă de schi."),
                style = MaterialTheme.typography.titleMedium, color = Brand.Navy, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            Text(sp.t("Pistio wakes up when you get to the slopes: the map, lifts and your friends open by themselves.",
                "Pistio se trezește când ajungi pe pârtie: harta, teleschiurile și prietenii se deschid singure."),
                style = MaterialTheme.typography.bodyMedium, color = Color(0xFF5B6475), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            val nearest by vm.container.autoResort.nearest.collectAsStateWithLifecycle()
            nearest?.let { Text(it.label(sp), style = MaterialTheme.typography.titleSmall, color = Brand.Navy,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
            if (rec.lastPoint == null) Text(sp.t("Waiting for your location…", "Se așteaptă locația…"),
                style = MaterialTheme.typography.bodySmall, color = Color(0xFF5B6475))
            val context = androidx.compose.ui.platform.LocalContext.current
            remember { app.pistio.android.data.FreshSnow.latest(context) }?.let { FreshSnowRow(vm, it, sp) }
            ExploreButton(vm, sp)
            error?.let { Text(it, color = Brand.Signal, style = MaterialTheme.typography.bodySmall) }
        }
    } }
}


/** A tapped slope or lift: what it is, where it leads, huts on it, and what you can do. */
@Composable
private fun WaySheet(vm: AppViewModel, sp: Speech, way: MapWay, map: app.pistio.core.map.ResortMap,
                     onPick: (MapWay) -> Unit, onPoi: (PointOfInterest) -> Unit, onDone: () -> Unit) {
    TrackScreen("way_sheet")
    val d = remember(way.id, map) { WayDetails.of(way, map, sp) }
    val rec by vm.tracker.state.collectAsStateWithLifecycle()
    val aliases by vm.social.aliases.collectAsStateWithLifecycle()
    var naming by remember { mutableStateOf(false) }
    var correcting by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf(false) }
    var thanks by remember(way.id) { mutableStateOf<String?>(null) }
    val names = remember(aliases, way.id) { sp.aliases?.forWay(way.id).orEmpty() }

    Column(Modifier.padding(horizontal = 20.dp).verticalScroll(rememberScrollState()).navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).background(way.color, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
                if (way.ref != null && !way.isLift) Text(way.ref!!, color = Color.White, fontWeight = FontWeight.Black, fontSize = 18.sp)
                else Icon(way.icon, null, tint = Color.White)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(d.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(d.facts, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (names.isNotEmpty()) Text(sp.t("You call it ", "Îi spuneți ") + names.joinToString(", ") { "“${it.phrase}”" },
                    style = MaterialTheme.typography.bodySmall, color = Brand.Blue)
            }
        }
        NearbyReports(vm, sp, sp.t("Skier reports", "Raportări de la schiori"), way.id)
        if (way.isLift) {
            val all by vm.contributions.all.collectAsStateWithLifecycle()
            val now = app.pistio.core.Time.now()
            QueueTimes.estimate(all, way.id, now)?.let { e ->
                val level = app.pistio.core.activity.QueueLevel.of(e.seconds)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).background(level.color, CircleShape))
                    Spacer(Modifier.width(8.dp))
                    Text(sp.t("Queue now: ", "Coada acum: ") + LiveReportStyle.wait(e.seconds, sp), style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.width(8.dp))
                    Text(LiveReportStyle.age(now - e.latestAt, sp) + if (e.samples > 1) sp.t(" · ${e.samples} skiers", " · ${e.samples} schiori") else "",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        LiftQueueInfo(vm, way, sp)
        // "Busier than usual today (×1.4)", from today's waits against the usual ones.
        if (way.type == app.pistio.core.map.WayType.LIFT) vm.conditions().busyLine(way.id, sp)?.let {
            Text(it, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        }
        // Top or bottom? Each with how long it takes from here.
        val ends by produceState(emptyList<app.pistio.core.routing.EndOption>(), way.id) {
            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { vm.navigator.endOptions(way) }
        }
        // Taking me there: only when I'm here (exploring from afar, there's no "from here").
        val here by vm.onLocation.collectAsStateWithLifecycle()
        if (here) Text(sp.t("Take me to…", "Du-mă la…").uppercase(), style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold, color = Brand.Blue, letterSpacing = 1.2.sp, modifier = Modifier.testTag("take_me_to"))
        if (here) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (end in listOf(app.pistio.core.routing.WayEnd.TOP, app.pistio.core.routing.WayEnd.BOTTOM)) {
                val o = ends.firstOrNull { it.end == end }
                val primary = if (way.isLift) end == app.pistio.core.routing.WayEnd.BOTTOM else end == app.pistio.core.routing.WayEnd.TOP
                val label = o?.label ?: app.pistio.core.routing.WayEnds.label(way, end, sp)
                val time = o?.route?.let { app.pistio.core.routing.RouteAdvice.about(it.duration) }
                val content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(label, fontWeight = FontWeight.Bold, maxLines = 2, textAlign = androidx.compose.ui.text.style.TextAlign.Center, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        Text(time ?: if (ends.isEmpty()) "…" else sp.t("from the lifts", "de la instalații"), style = MaterialTheme.typography.bodySmall)
                    }
                }
                val m = Modifier.weight(1f).heightIn(min = 60.dp)
                val go = { vm.navigateTo(way, end); onDone() }
                if (primary) Button(onClick = go, modifier = m, colors = ButtonDefaults.buttonColors(containerColor = Brand.Blue), content = content)
                else OutlinedButton(onClick = go, modifier = m, content = content)
            }
        }
        TextButton(onClick = { naming = true }) { Text(sp.t("Give it a nickname", "Dă-i o poreclă")) }

        listOf(d.leadsToLabel to d.leadsTo, d.reachedFromLabel to d.reachedFrom).filter { it.second.isNotEmpty() }.forEach { (label, ways) ->
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    // Several unnamed blue slopes read as one chip ("Blue slope ×3").
                    ways.groupBy { sp.shortName(it) }.forEach { (name, same) ->
                        val w = same.first()
                        AssistChip(onClick = { onPick(w) }, label = { Text(if (same.size > 1) "$name ×${same.size}" else name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                            leadingIcon = { Box(Modifier.size(12.dp).background(w.color, CircleShape)) })
                    }
                }
            }
        }
        if (d.huts.isNotEmpty()) {
            Text(sp.t("Huts and bars on the way", "Cabane și baruri pe drum"), style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            d.huts.take(5).forEach { p ->
                ListItem(headlineContent = { Text(p.name ?: p.displayName) },
                    supportingContent = { Text(listOfNotNull(
                        if (p.servesFood) sp.t("food", "mâncare") else if (p.servesDrinks) sp.t("drinks", "băuturi") else null,
                        when {
                            p.toiletsAtSlopeLevel -> sp.t("WC at slope level", "WC la nivelul pârtiei")
                            p.hasToilets -> "WC"
                            else -> null
                        }).joinToString(" · ")) },
                    trailingContent = { Icon(Icons.AutoMirrored.Filled.ArrowForward, null) },
                    modifier = Modifier.clickable { onPoi(p) })
            }
        }

        HorizontalDivider()
        val canReport = remember(rec.lastPoint, map.id) { vm.canReport() }
        if (canReport) Text(sp.t("Report", "Raportează"), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (canReport) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ContributionKind.quickReports.forEach { k ->
                OutlinedButton(onClick = {
                    vm.submit(k, way, if (k == ContributionKind.LONG_QUEUE) "15 min" else "")
                    thanks = sp.t("Saved. Waiting for community confirmation.", "Salvat. Așteptăm confirmarea comunității.")
                }) { Text(LiveReportStyle.title(k, sp)) }
            }
        }
        thanks?.let { Text(it, color = Brand.Blue, style = MaterialTheme.typography.bodySmall) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(sp.t("Source: ", "Sursa: ") + when (way.provenance) {
                Provenance.OPEN_STREET_MAP -> "OpenStreetMap"; Provenance.OFFICIAL -> sp.t("resort", "stațiunea")
                Provenance.COMMUNITY -> sp.t("Pistio community", "comunitatea Pistio"); Provenance.INFERRED -> sp.t("inferred, not verified", "dedus, neverificat")
            }, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            TextButton(onClick = { correcting = true }) {
                Icon(Icons.Filled.Edit, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text(sp.t("Fix it", "Corectează"))
            }
        }
        TextButton(onClick = { problem = true }) {
            Icon(Icons.Filled.Flag, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text(sp.t("Report a problem", "Raportează o problemă"))
        }
        Spacer(Modifier.height(8.dp))
    }
    if (naming) NicknameDialog(vm, sp, way) { naming = false }
    if (problem) ModalBottomSheet(onDismissRequest = { problem = false }) { ReportProblemSheet(vm, way = way) { problem = false } }
    if (correcting) AlertDialog(
        onDismissRequest = { correcting = false },
        title = { Text(sp.t("Correct ${sp.shortName(way)}", "Corectează ${sp.shortName(way)}")) },
        text = { CorrectionForm(way) { kind, value -> vm.submit(kind, way, value); correcting = false
            thanks = sp.t("Thanks! It changes the map once others confirm.", "Mulțumim! Harta se schimbă după ce confirmă și alții.") } },
        confirmButton = {}, dismissButton = { TextButton(onClick = { correcting = false }) { Text(sp.t("Cancel", "Anulează")) } },
    )
}

/** Everything that isn't skiing: reminders, improving the map, settings. */
@Composable
fun MoreScreen(vm: AppViewModel) {
    var contributing by remember { mutableStateOf(false) }
    val sp = vm.container.speech()
    var problem by remember { mutableStateOf(false) }
    if (contributing) { ContributeScreen(vm, onBack = { contributing = false }); return }
    var notifications by remember { mutableStateOf(false) }
    if (notifications) { NotificationsScreen(vm, onBack = { notifications = false }); return }
    Column(Modifier.fillMaxSize()) {
        HeroHeader(sp.t("Pistio", "Pistio"), sp.t("Settings & community", "Setări și comunitate"))
        SettingsSheet(vm) {
            ListItem(headlineContent = { Text(sp.t("Notifications", "Notificări")) },
                supportingContent = { Text(sp.t("Choose what Pistio tells you about", "Alege despre ce te anunță Pistio")) },
                leadingContent = { Icon(Icons.Filled.Notifications, null) },
                trailingContent = { Icon(Icons.AutoMirrored.Filled.ArrowForward, null) },
                modifier = Modifier.clickable { notifications = true })
            ListItem(headlineContent = { Text(sp.t("Improve the map", "Îmbunătățește harta")) },
                supportingContent = { Text(sp.t("Report closures and queues, name slopes, fix mistakes", "Închideri, cozi, nume de pârtii, greșeli")) },
                leadingContent = { Icon(Icons.Filled.Map, null) },
                trailingContent = { Icon(Icons.AutoMirrored.Filled.ArrowForward, null) },
                modifier = Modifier.clickable { contributing = true })
            ListItem(headlineContent = { Text(sp.t("Report a problem", "Raportează o problemă")) },
                supportingContent = { Text(sp.t("Wrong map, danger, offensive content, or the app misbehaving",
                    "Hartă greșită, pericol, conținut ofensator sau o problemă în aplicație")) },
                leadingContent = { Icon(Icons.Filled.Flag, null) },
                trailingContent = { Icon(Icons.AutoMirrored.Filled.ArrowForward, null) },
                modifier = Modifier.clickable { problem = true })
            HorizontalDivider()
        }
    }
    if (problem) ModalBottomSheet(onDismissRequest = { problem = false }) { ReportProblemSheet(vm) { problem = false } }
}

/**
 * The route on the map: lifts as a dark cable with white dashes and station dots, slopes in their colours with
 * a white edge, walks dotted grey, all on a teal band so the way stands out. A focused leg stays bright.
 */
private fun routeItems(route: app.pistio.core.routing.Route, ways: Map<String, app.pistio.core.map.MapWay>, focus: Int?): List<MapItem> {
    val style = app.pistio.core.map.PisteMapStyle
    val out = mutableListOf<MapItem>()
    val segs = app.pistio.core.routing.Itinerary.segments(route, ways)
    for (s in segs) {
        val a = if (focus != null && focus != s.leg) 0.35f else 1f
        out += MapItem.Line(s.points, Brand.Teal.copy(alpha = 0.85f * a), if (s.kind == app.pistio.core.routing.LegKind.WALK) 26f else 46f)
        when (s.kind) {
            app.pistio.core.routing.LegKind.RIDE -> {
                out += MapItem.Line(s.points, Color(style.LIFT.toInt()).copy(alpha = a), 16f)
                out += MapItem.Line(s.points, Color.White.copy(alpha = a), 6f, dash = floatArrayOf(28f, 24f), round = false)
            }
            app.pistio.core.routing.LegKind.SKI -> {
                out += MapItem.Line(s.points, Color.White.copy(alpha = a), 30f)
                out += MapItem.Line(s.points, Color(style.pisteColor(s.difficulty).toInt()).copy(alpha = a), 20f)
            }
            else -> out += MapItem.Line(s.points, Color(0xFF6B7280).copy(alpha = a), 12f, dash = floatArrayOf(4f, 26f))
        }
    }
    for (s in segs) if (s.kind == app.pistio.core.routing.LegKind.RIDE) {
        val a = if (focus != null && focus != s.leg) 0.35f else 1f
        listOfNotNull(s.points.firstOrNull(), s.points.lastOrNull()).forEach { out += MapItem.Dot(it, Color(style.LIFT.toInt()).copy(alpha = a), "", 6.0) }
    }
    return out
}


/** "Loading Sinaia…" right away; after 20 s "Still loading…" with Try again; on failure, why and Try again. */
@Composable
internal fun AreaLoadingChip(vm: AppViewModel, sp: Speech) {
    val name by vm.resorts.loadingName.collectAsStateWithLifecycle()
    val since by vm.resorts.loadingSince.collectAsStateWithLifecycle()
    val failed by vm.resorts.failed.collectAsStateWithLifecycle()
    val busy by vm.resorts.busy.collectAsStateWithLifecycle()
    if (name == null && failed == null) return
    // The map servers are busy: calm, no button, it retries by itself.
    busy?.takeIf { name == null }?.let { b ->
        Row(Modifier.testTag("area_busy").background(MaterialTheme.colorScheme.surface.copy(alpha = 0.95f), RoundedCornerShape(50))
            .padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(sp.t("Map servers are busy. We'll keep trying ${b.name}.", "Serverele de hărți sunt ocupate. Mai încercăm ${b.name}."),
                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
        }
        return
    }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(since) { while (since != null) { now = System.currentTimeMillis(); kotlinx.coroutines.delay(1_000) } }
    val slow = since?.let { now - it > 20_000 } ?: false
    Row(Modifier.background(MaterialTheme.colorScheme.surface.copy(alpha = 0.95f), RoundedCornerShape(50))
        .padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        val n = name
        if (n != null) {
            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(8.dp))
            Text(if (slow) sp.t("Still loading $n… first time can take a minute", "Încă se încarcă $n… prima dată poate dura un minut")
                 else sp.t("Loading $n…", "Se încarcă $n…"),
                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface, maxLines = 2,
                modifier = Modifier.weight(1f, fill = false))
        } else failed?.let {
            Text(sp.t("Couldn't load ${it.name}", "Nu s-a putut încărca ${it.name}"), style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface, maxLines = 2, modifier = Modifier.weight(1f, fill = false))
        }
        if (slow || failed != null) {
            Spacer(Modifier.width(8.dp))
            Button(onClick = { vm.resorts.retry() }, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
                modifier = Modifier.height(32.dp)) { Text(sp.t("Try again", "Reîncearcă")) }
        }
    }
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
        Text(sp.t("Pistio ${a.version} (${a.build}) is out", "A apărut Pistio ${a.version} (${a.build})"),
            color = Color.White, style = MaterialTheme.typography.titleSmall, maxLines = 2,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        androidx.compose.material3.Button(onClick = {
            app.pistio.android.Diag.log("update", "open", mapOf("build" to a.build))
            val url = if (app.pistio.android.data.AppUpdate.channel(context) == "play") "https://play.google.com/store/apps/details?id=app.pistio.android" else a.url
            runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))) }
        }, colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = Brand.Teal, contentColor = Brand.Navy)) {
            Text(sp.t("Update", "Actualizează"))
        }
        IconButton(onClick = { vm.container.update.dismiss() }) { Icon(androidx.compose.material.icons.Icons.Filled.Close, sp.t("Not now", "Nu acum"), tint = Color.White.copy(alpha = 0.7f)) }
    }
}



/**
 * The map's location button while exploring: one fix (on screen, GPS is fine), fed to the tracker for my dot and
 * "N km away", and a view with both me and the ski area. Null when there's no fix (or no permission).
 */
@android.annotation.SuppressLint("MissingPermission")
private suspend fun locateWhileExploring(vm: AppViewModel, context: android.content.Context, info: app.pistio.core.map.ResortInfo?): BoundingBox? {
    if (!vm.tracker.hasPermission) { app.pistio.android.Diag.log("explore", "locate_no_permission", level = "warn"); return null }
    val loc: android.location.Location? = runCatching<android.location.Location?> {
        com.google.android.gms.location.LocationServices.getFusedLocationProviderClient(context)
            .getCurrentLocation(com.google.android.gms.location.CurrentLocationRequest.Builder()
                .setPriority(com.google.android.gms.location.Priority.PRIORITY_HIGH_ACCURACY).setMaxUpdateAgeMillis(60_000)
                .setDurationMillis(20_000).build(), null)
            .await()
    }.onFailure { app.pistio.android.Diag.log("explore", "locate_failed", mapOf("error" to it.javaClass.simpleName), "error") }.getOrNull()
    if (loc == null) { app.pistio.android.Diag.log("explore", "locate_no_fix", level = "warn"); return null }
    vm.tracker.ingestCoarse(loc)
    val me = app.pistio.core.Coordinate(loc.latitude, loc.longitude)
    // Not exploring (home, or away): just where I am.
    if (info == null) { app.pistio.android.Diag.log("explore", "located_me", mapOf("accuracyM" to loc.accuracy.toInt())); // Away: the whole town around me (~16 km across). At a resort: the slopes around me.
        return BoundingBox.around(me, if (vm.container.autoResort.away.value) 8_000.0 else 1_500.0) }
    val b = info.box
    app.pistio.android.Diag.log("explore", "located", mapOf("area" to info.id, "km" to vm.container.autoResort.kmTo(info, me), "accuracyM" to loc.accuracy.toInt()))
    // Far from the explored area (Madonna from Bucharest): just me, at a local zoom; both would be a map of Europe.
    // Near (≤ 25 km): me and the area together. Explore stays open either way.
    if (!b.expanded(25_000.0).contains(me)) return BoundingBox.around(me, 2_000.0)
    return BoundingBox.enclosing(listOf(me, app.pistio.core.Coordinate(b.minLatitude, b.minLongitude), app.pistio.core.Coordinate(b.maxLatitude, b.maxLongitude)))
        ?.let { e ->
            // Room for the search bar and chips above and the Exploring bar below, so both ends stay in sight.
            val dLat = maxOf(e.maxLatitude - e.minLatitude, 0.01); val dLon = maxOf(e.maxLongitude - e.minLongitude, 0.01)
            BoundingBox(e.minLatitude - dLat * 0.7, e.minLongitude - dLon * 0.2, e.maxLatitude + dLat * 1.1, e.maxLongitude + dLon * 0.2)
        }
}

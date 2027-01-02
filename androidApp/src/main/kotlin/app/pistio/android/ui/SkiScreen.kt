@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package app.pistio.android.ui

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onGloballyPositioned
import app.pistio.android.Usage
import app.pistio.android.data.texts
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.produceState
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.items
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
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Wc
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pistio.android.AppViewModel
import app.pistio.core.BoundingBox
import app.pistio.core.Time
import app.pistio.core.map.MapWay
import app.pistio.core.map.PointOfInterest
import app.pistio.core.routing.Need
import app.pistio.core.community.LiveReportStyle
import androidx.compose.material.icons.filled.Campaign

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
    val meeting by vm.container.meetUps.view.collectAsStateWithLifecycle()
    val shareView by vm.container.rideShares.view.collectAsStateWithLifecycle()
    // Following a friend's shared ride: their marker stands out.
    val leaderId = shareView.following?.takeIf { !it.ended }?.owner?.id
    val sp = vm.container.speech()
    var showSearch by remember { mutableStateOf(false) }
    var searchStart by remember { mutableStateOf(SearchFilter.ALL) }
    var showRoute by remember { mutableStateOf(false) }
    var focus by remember { mutableStateOf<BoundingBox?>(null) }
    /** The location button's pending fix: a tap on the Exploring card cancels it, so it can't pull the camera to me after. */
    var locateJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    /** Where the map rests (is it still over the area being explored?). */
    var cameraView by remember { mutableStateOf<BoundingBox?>(null) }
    var focusedLeg by remember { mutableStateOf<Int?>(null) }
    /** The view the map opened on by itself, and whether it still keeps me in view while I'm guided. */
    var openedOn by remember { mutableStateOf<BoundingBox?>(null) }
    var keepsMe by remember { mutableStateOf(false) }
    var problemPoi by remember { mutableStateOf<PointOfInterest?>(null) }
    var reporting by remember { mutableStateOf(false) }
    var shaking by remember { mutableStateOf(false) }
    ShakeHost(vm, sp, shaking) { shaking = false }
    var showConditions by remember { mutableStateOf(false) }
    // The live drawer: 0 peek, 1 half, 2 full (all the way up, over the search bar and the cards). A new day opens at a
    // peek on every phone: the map is what people look at while skiing.
    var drawer by remember(rec.startedAt) { mutableIntStateOf(0) }
    // Where the top's cards end and the bottom panel starts: the mic shows only with room between.
    var topEnds by remember { mutableFloatStateOf(0f) }
    var panelStarts by remember { mutableFloatStateOf(Float.MAX_VALUE) }
    val shortPhone = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp < 700
    val drawerFull = rec.isRecording && drawer == 2
    // The mic (56 dp + 8 gap) shows whenever it fits under the top, and always with the drawer at a peek or no day running.
    // On a short phone it gives way only while the drawer is half open, where it would cover the location button.
    // With location off the "Turn on location" card is what counts: at the largest text the mic covered the location button.
    val roomForMic = (!rec.isRecording && vm.tracker.hasPermission) || (rec.isRecording && drawer == 0) ||
        panelStarts - topEnds > with(androidx.compose.ui.platform.LocalDensity.current) { 64.dp.toPx() }
    val selectedPoiState by vm.selectedPoi.collectAsStateWithLifecycle()
    val selectedWayState by vm.selectedWay.collectAsStateWithLifecycle()
    val selectedPoi = selectedPoiState
    val selectedWay = selectedWayState
    val map = mapState?.first
    val plan by vm.container.previews.state.collectAsStateWithLifecycle()
    val control = remember { MapControl() }
    val auto = vm.container.autoResort
    val browsing by auto.browsing.collectAsStateWithLifecycle()
    val onLocation by vm.onLocation.collectAsStateWithLifecycle()
    val anyway by vm.navigator.anyway.collectAsStateWithLifecycle()
    val away by auto.away.collectAsStateWithLifecycle()
    val areaNames by auto.names.collectAsStateWithLifecycle()
    var awayDismissed by remember { mutableStateOf(false) }
    // The loading card I closed, by its area.
    var loadingClosed by remember { mutableStateOf<String?>(null) }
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
    // The resort whose map is on its way (or didn't open): the top bar and the card are about it, not about the one I'm
    // leaving. Not while a day records, nor at my own resort with its map open: START stays.
    val areaLoading by vm.resorts.loading.collectAsStateWithLifecycle()
    val opening = areaLoading.takesOver(shownInfo?.id)?.takeIf { !rec.isRecording && (browsing || !atArea) && it.id != loadingClosed }
    LaunchedEffect(areaLoading) { if (!areaLoading.isLoading && areaLoading.failed == null) loadingClosed = null }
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
        // Back on this tab in the middle of a preview: that moves the camera itself.
        if (plan != null) return@LaunchedEffect
        // Home after panning away from an explored area: my resort opens under the camera, which stays put.
        if (auto.takeHoldCamera()) return@LaunchedEffect
        if (browsing && !auto.exploringOnPurpose(map?.id)) return@LaunchedEffect
        val me = rec.lastPoint?.coordinate
        focus = if (map != null && me != null && map.boundingBox?.contains(me) == true) BoundingBox.around(me, 1_500.0) else map?.boundingBox
        openedOn = focus
    }
    // Guided, the map keeps me in what's left of it above the cards: on a short phone its middle is under them, and
    // neither my dot nor the way could be seen. Only while nobody moves the map, and only when I'm about to leave that
    // part. The location button, the next route or closing the list of steps brings it back.
    val guiding = route?.let { !it.awaitingStart && it.previewArea == null } == true && !browsing && plan == null
    val edge = with(androidx.compose.ui.platform.LocalDensity.current) { 28.dp.toPx() }
    LaunchedEffect(focus) { if (focus != openedOn) keepsMe = false }
    LaunchedEffect(guiding, showRoute) {
        keepsMe = guiding && !showRoute
        if (!keepsMe) return@LaunchedEffect
        kotlinx.coroutines.delay(400) // the cards have taken their place
        keepMeInView(control, map, rec.lastPoint?.coordinate, topEnds, panelStarts, edge, always = true)
    }
    LaunchedEffect(rec.lastPoint?.time, panelStarts.toInt()) {
        if (guiding && keepsMe) keepMeInView(control, map, rec.lastPoint?.coordinate, topEnds, panelStarts, edge, always = false)
    }
    // Picked in Explore: over there right away, as on the iPhone, not over the old valley until the map is here.
    LaunchedEffect(opening?.id) { opening?.let { if (browsing && auto.exploringOnPurpose(it.id)) focus = it.box } }
    LaunchedEffect(selectedWayState?.id) { selectedWayState?.let { focus = BoundingBox.enclosing(it.geometry) } }
    // Tapped on a resort page: its card or list, once that area's map is here.
    val wanted by vm.wantedOnMap.collectAsStateWithLifecycle()
    LaunchedEffect(wanted, map?.id) {
        val w = wanted ?: return@LaunchedEffect
        if (map == null || map.id != w.area) return@LaunchedEffect
        kotlinx.coroutines.delay(300) // the page has gone, and the camera is on the area
        vm.wantedOnMap.value = null
        val waited = Time.now() - w.at
        val data = mapOf("area" to w.area, "wait_ms" to (waited * 1000).toInt())
        // The map took minutes, or a route is being planned by now: a card out of nowhere would only be in the way.
        if (waited >= 60 || plan != null) {
            app.pistio.android.Diag.log("explore", "wanted_dropped", data + ("reason" to if (waited >= 60) "late" else "preview"))
        } else if (w.way != null) {
            val way = map.ways[w.way]
            app.pistio.android.Diag.log("explore", "wanted_way", data + mapOf("way" to w.way, "found" to (way != null)), if (way == null) "warn" else "info")
            if (way != null) { vm.selectedPoi.value = null; vm.selectedWay.value = way }
        } else {
            app.pistio.android.Diag.log("explore", "wanted_list", data + ("of" to if (w.lifts) "lifts" else "slopes"))
            searchStart = if (w.lifts) SearchFilter.LIFTS else SearchFilter.SLOPES
            showSearch = true
        }
    }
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
        val f = friends.firstOrNull { it.id == id && !it.sharingPaused } ?: return@LaunchedEffect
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
    // Several friends under one marker: tapped, who they are.
    var together by remember { mutableStateOf<List<String>>(emptyList()) }
    if (together.isNotEmpty()) ModalBottomSheet(onDismissRequest = { together = emptyList() }) {
        TogetherSheet(together, friends, group, sp, pictureOf) { id -> together = emptyList(); friendSheet = id }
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
    // Closed today: dotted on the map. A report runs out by itself, hence the minute.
    val boards by vm.container.boards.byArea.collectAsStateWithLifecycle()
    val board = boards[map?.id]?.board
    val closed = remember(map, contributions, minute, board) {
        when {
            map == null -> emptySet()
            app.pistio.android.data.DemoSwitch.closedWays -> app.pistio.core.PistioCore.demoClosed(map)
            else -> app.pistio.core.PistioCore.closedToday(map, contributions, Time.now(), board)
        }
    }
    val density = androidx.compose.ui.platform.LocalDensity.current.density
    val tracking = rec.isRecording && rec.segments.any { it.kind != app.pistio.core.activity.ActivityKind.STOPPED }
    // One speed-colour analysis per recording; the track is redrawn only when the tracker publishes a new one (~10 s).
    val speedTrack = remember(rec.startedAt) { app.pistio.core.activity.LiveSpeedTrack() }
    // The live state too: on a lift, the newest stretch is drawn as the lift, not as a run (see LiveTrack).
    val trackLayer = remember(speedTrack, rec.track, rec.segments, rec.state, tracking) {
        if (tracking) trackItems(speedTrack, rec.track, rec.segments, rec.state, density) else emptyList()
    }
    // Previewing a route: only its own marks, so nothing else takes a tap or hides them.
    val items = plan?.let { previewItems(it, map, sp) } ?: buildList<MapItem> {
        // Where you skied today: on top of the slopes, under friends and pins.
        addAll(trackLayer)
        // The tapped slope or lift glows so it's obvious which one the sheet is about.
        selectedWay?.let { add(MapItem.Line(it.geometry, Brand.Teal.copy(alpha = 0.55f), 26f)) }
        route?.let { r -> addAll(routeItems(r.shown, map?.ways.orEmpty(), focusedLeg)) }
        // The friend whose sheet is open: their way to where they're heading.
        (friendSheet ?: shownFriend)?.let { id -> friends.firstOrNull { it.id == id }?.let { addAll(headingItems(vm, it)) } }
        nearbyPanel?.options?.forEachIndexed { i, o -> add(MapItem.Numbered(o.poi.coordinate, i + 1, sp.poiName(o.poi, map))) }
        val g = group
        if (g != null) {
            g.members.forEach { m -> m.route?.let { add(MapItem.Line(it.geometry, Brand.Navy.copy(alpha = 0.35f), 6f)) } }
            g.members.filter { it.status != app.pistio.core.group.RegroupStatus.PAUSED }.forEach { m -> add(MapItem.Friend(m.position, m.name, null, stale = false, concern = m.concern, id = m.id,
                photo = app.pistio.android.data.Photos.cached(pictureOf(m.id)))) }
        } else {
            // Group mode or friends nearby: the service already shows only who the mode says. Whoever turned sharing off
            // has no place on the map (the friends list says "Location paused").
            friends.filter { !it.sharingPaused }
                .forEach { f -> add(MapItem.Friend(f.position, f.name, f.activity.color, f.isStale(), ((app.pistio.core.Time.now() - f.updatedAt) / 60).toInt(),
                    id = f.id, photo = app.pistio.android.data.Photos.cached(pictureOf(f.id)), highlight = f.id == leaderId || f.id == spotlight,
                    liftKind = app.pistio.core.activity.LiveStatus.friendLiftKind(f.activity, mapState?.first, f.position))) }
        }
        rec.lastPoint?.let { add(MapItem.Dot(it.coordinate, Brand.Blue, texts.you, 5.0)) }
        if (contributions.isNotEmpty()) {
            val now = app.pistio.core.Time.now()
            vm.contributions.activeReports(map?.id).forEach {
                val label = LiveReportStyle.reportLabel(it, now, sp)
                val caption = if (it.kind.isLiveReport) label + " · " + LiveReportStyle.confidence(it, now, sp) else label
                add(MapItem.Pin(it.coordinate, caption, report = true))
            }
        }
        areaNames.filter { it.id != map?.id }.forEach { add(MapItem.Area(it.box.center, it.name, it.id)) }
    }

    val locationAsk = rememberLocationAsk(vm, "map_button")
    /** Out of Explore, to where I am: the away card again (it may have been closed), one fix, me at street zoom. */
    fun backToMe() {
        locateJob?.cancel()
        if (!vm.tracker.hasPermission) { locationAsk.ask { backToMe() }; return }
        if (browsing) {
            // Where I was last, right away: the fix can take a while, or not come, and the card is already about home.
            focus = rec.lastPoint?.let { BoundingBox.around(it.coordinate, if (away) 8_000.0 else 1_500.0) }
                ?: map?.takeIf { opening != null }?.boundingBox ?: focus
            auto.endExplore()
        }
        awayDismissed = false
        locateJob = uiScope.launch { focus = locateWhileExploring(vm, context, null) ?: focus }
    }

    // A fix still on its way mustn't pull the camera from under the pin.
    LaunchedEffect(plan == null) { if (plan != null) locateJob?.cancel() }
    Box(Modifier.fillMaxSize()) {
        SkiMap(map, items, focus, Modifier.fillMaxSize(), onPoiTap = { if (plan == null) { Usage.tap("map", mapOf("poi" to it.id)); vm.selectedPoi.value = it; vm.selectedWay.value = null } },
            onWayTap = { if (plan == null) { Usage.tap("map", mapOf("way" to it.id)); vm.selectedWay.value = it; vm.selectedPoi.value = null } },
            onFriendTap = { Usage.tap("map_friend"); friendSheet = it },
            onTogetherTap = { Usage.tap("map_friends_together", mapOf("n" to it.size)); together = it },
            onAreaTap = { id -> Usage.tap("map_area_name", mapOf("area" to id)); areaNames.firstOrNull { it.id == id }?.let { focus = BoundingBox.around(it.box.center, 3_500.0) } },
            onMoved = { if (plan == null) Usage.mapMoved(it) }, onTouched = { keepsMe = false },
            onCameraSettled = { view, byHand ->
                cameraView = view
                if (plan == null) auto.cameraSettled(view, byHand)
                // Guided from another page, the map's own opening move can come after mine and leave me under the cards.
                if (guiding && keepsMe && !byHand) keepMeInView(control, map, rec.lastPoint?.coordinate, topEnds, panelStarts, edge, always = false)
            }, fadedPistes = tracking && plan == null, closed = closed, control = control)
        MapTopShade()

        val previewing = plan
        if (previewing != null) PreviewLayer(vm, sp, previewing, map, control)
        else Column(Modifier.align(Alignment.TopCenter).fillMaxWidth().onGloballyPositioned { topEnds = it.boundsInRoot().bottom }
            .statusBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp),
            // The chips' own 48 dp of touch leaves the rest of the gap.
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val openInfo by vm.resorts.info.collectAsStateWithLifecycle()
            SearchPill(
                // No area open: the pill searches ski areas (Explore, typing).
                title = opening?.name ?: map?.name ?: sp.texts.searchSkiAreas,
                placeholder = map == null && opening == null,
                status = { SearchStatus(vm, sp, onMap = true) },
                conditions = {
                    if (map != null && opening == null) openInfo?.let { info ->
                        ConditionsLine(vm, info) { app.pistio.android.Usage.tap("conditions_expand", mapOf("area" to info.id)); showConditions = true }
                    }
                },
                onClick = {
                    if (map != null && opening == null) { Usage.tap("top_search"); searchStart = SearchFilter.ALL; showSearch = true }
                    else {
                        app.pistio.android.Usage.tap("topbar_search_areas")
                        vm.exploreSearchFocus.value = true
                        vm.showExplore.value = true
                    }
                },
                onLocate = {
                    Usage.tap("my_location", mapOf("exploring" to (map != null && !atArea)))
                    // Exploring or away: back to where I am (out of Explore, the away card or my resort). At my resort: follow.
                    if (browsing || !atArea) backToMe()
                    else if (guiding) { keepsMe = true; keepMeInView(control, map, rec.lastPoint?.coordinate, topEnds, panelStarts, edge, always = true) }
                    else focus = rec.lastPoint?.let { BoundingBox.around(it.coordinate, 400.0) } ?: map?.boundingBox
                },
            )
            // Scrolls sideways when the chips don't fit, like the iPhone's row; a chip never wraps.
            // On a short phone the route's card with Go reaches up over them: they wait until the route starts or closes.
            if (map != null && opening == null && !(shortPhone && route?.awaitingStart == true)) Row(Modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // Things to do here: only when I'm here (not exploring another area, not away). Report first: a group's
                // long name pushed it off the screen's edge.
                if (onLocation) ReportChip(sp.texts.report) { Usage.tap("report"); reporting = true }
                SkiModeChip(vm)
                if (onLocation) MapChip("nearby_toilets", sp.texts.toilets, Icons.Filled.Wc) { vm.findNearby(Need.TOILETS) }
                if (onLocation) MapChip("nearby_food", sp.texts.food, Icons.Filled.Restaurant) { vm.findNearby(Need.FOOD) }
                if (onLocation && group == null && route == null && friends.isNotEmpty() && rec.lastPoint != null) {
                    MapChip("wait_for_group", sp.texts.waitForGroup, Icons.Filled.Groups) { vm.waitForGroup() }
                }
            }
            if (opening == null && (map != null || browsing)) AreaLoadingChip(vm, sp)
            NearbyBanner(vm)
        }

        if (previewing == null) Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().then(if (drawerFull) Modifier.fillMaxHeight().statusBarsPadding() else Modifier),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // The mic stays whenever it fits (PR 145, PR 243). The map's credits are in More and on the website, not here
            // (Bogdan's decision, 28 Dec 2026).
            if (!drawerFull && roomForMic && opening == null) Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                // A little smaller where 56 dp would reach over the chips.
                VoiceButton(vm, Modifier.align(Alignment.BottomEnd), small = panelStarts - topEnds < with(androidx.compose.ui.platform.LocalDensity.current) { 56.dp.toPx() })
            }
            // Its top is also the top of whatever is under it: this column is there even when it's empty (then its bounds
            // are all zero, so its position is what counts).
            if (!drawerFull) Column(Modifier.fillMaxWidth().onGloballyPositioned { panelStarts = it.positionInRoot().y }.padding(horizontal = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // One card at a time: a meeting point asks for an answer, a shared ride can wait.
                meeting.offer?.let { MeetUpOfferCard(vm, it) } ?: shareView.offer?.let { RideShareOfferCard(vm, it) }
                if (route == null && meeting.active?.ended == false) MeetUpRow(vm, meeting, goingThere = false)
                route?.let { RouteBanner(vm, it, onOpen = { showRoute = true }, onClose = { vm.follow(null, "") }) }
                group?.let { g ->
                    GroupCard(g, sp, onStop = { vm.regroup.stop() }, onMeetElsewhere = g.alternative?.let { alt ->
                        {
                            vm.regroup.stop()
                            alt.routes["me"]?.let { vm.follow(it, alt.meetingName) }
                        }
                    })
                }
                val awayPrompt = (map == null || away) && !awayDismissed && !browsing && opening == null
                if (awayPrompt) WelcomeCard(vm, sp, onClose = if (map != null) ({ awayDismissed = true }) else null)
                // "Skiing is better with friends": only when nothing else is on the map, and never while recording.
                // Friends already skiing (on the Start card) say it better: then no nudge.
                if (!awayPrompt && opening == null && shareView.offer == null && meeting.offer == null && meeting.active == null && route == null && group == null && skiing.isEmpty() &&
                    vm.container.friendNudge.shows(app.pistio.core.social.FriendNudgePlace.HOME, nudgeState, socialGraph.friends.size, rec.isRecording)) {
                    FriendNudgeCard(vm, sp, socialGraph.friends.size, onShake = { shaking = true })
                }
            }
            if (rec.isRecording) RecordingPanel(vm, sp, drawer, { drawer = it }, if (drawerFull) Modifier.weight(1f) else Modifier)
            // Away from the slopes there's nothing to start; exploring another area is a read-only visit.
            else if (opening != null) AreaLoadingCard(vm, sp, opening, onClose = { if (browsing) backToMe() else { loadingClosed = opening.id; awayDismissed = true } })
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
            SlopeSearch(vm, searchStart, onShow = { way ->
                showSearch = false
                vm.selectedWay.value = way
                focus = BoundingBox.enclosing(way.geometry)
            })
        }
    }
    selectedWay?.let { way ->
        if (map != null) ModalBottomSheet(onDismissRequest = { vm.selectedWay.value = null }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false),
            containerColor = Look.page,
            // The slope card's dark header starts right under the grabber, so the grabber sits on night navy too.
            dragHandle = {
                Box(Modifier.fillMaxWidth().background(Brand.Night).padding(top = 10.dp, bottom = 6.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(width = 40.dp, height = 5.dp).background(Color.White.copy(alpha = 0.35f), RoundedCornerShape(3.dp)))
                }
            }) {
            WaySheet(vm, sp, way, map,
                onPick = { other -> vm.selectedWay.value = other; focus = BoundingBox.enclosing(other.geometry) },
                onPoi = { vm.selectedWay.value = null; vm.selectedPoi.value = it },
                onDone = { vm.selectedWay.value = null })
        }
    }
    selectedPoi?.let { poi ->
        val current = map?.pointsOfInterest?.firstOrNull { it.id == poi.id } ?: poi
        ModalBottomSheet(onDismissRequest = { vm.selectedPoi.value = null }) {
            PoiSheet(current, map,
                onGo = { vm.navigateTo(current); vm.selectedPoi.value = null },
                onReport = { level -> vm.reportToilets(current, level) },
                onProblem = { problemPoi = current; vm.selectedPoi.value = null },
                onUndo = app.pistio.core.community.MapPlaces.added(current, vm.contributions.all.value)?.let { c -> { vm.selectedPoi.value = null; vm.undoFix(c) } })
        }
    }
    if (reporting) ModalBottomSheet(onDismissRequest = { reporting = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        LiveReportSheet(vm, sp)
    }
    problemPoi?.let { p ->
        ModalBottomSheet(onDismissRequest = { problemPoi = null }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) { ReportProblemSheet(vm, poi = p) { problemPoi = null } }
    }
    // No way there without a colour I said no to: my call.
    anyway?.let { a ->
        AlertDialog(
            onDismissRequest = { vm.navigator.answerAnyway(false) },
            text = { Text(a.question, style = MaterialTheme.typography.titleMedium) },
            confirmButton = { androidx.compose.material3.Button(onClick = { Usage.tap("go_anyway"); vm.navigator.answerAnyway(true) }, Modifier.testTag("go_anyway").heightIn(min = 48.dp),
                colors = Look.blueButton()) { Text(sp.texts.goThereAnyway) } },
            dismissButton = { TextButton(onClick = { Usage.tap("dont_go_there"); vm.navigator.answerAnyway(false) }, Modifier.heightIn(min = 48.dp)) { Text(sp.texts.dontGoThere) } },
        )
    }
    // A route picked on screen opens as an itinerary first (time, distance, steps, Go).
    LaunchedEffect(route?.awaitingStart) { if (route?.awaitingStart == true) showRoute = true }
    LaunchedEffect(route?.route) { focusedLeg = null }
    if (showRoute) route?.let { r ->
        ModalBottomSheet(onDismissRequest = { showRoute = false }) {
            Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(16.dp).navigationBarsPadding()) {
                Text(r.title.replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.titleLarge)
                // The itinerary at a glance: how long, how far, and what it respects.
                // ETA before Go: "≈ 18 min · arrive 14:32", then "3.2 km · 2 lifts".
                val tick by produceState(Time.now()) { while (true) { kotlinx.coroutines.delay(30_000); value = Time.now() } }
                key(tick) {
                    Text(vm.navigator.arrivalLine(if (r.awaitingStart) r.route.duration else r.remainingSeconds),
                        fontFamily = PistioType.Display, fontSize = 28.sp, lineHeight = 34.sp, color = Look.link)
                }
                Text(app.pistio.core.routing.RouteAdvice.detailLine(r.route, sp),
                    style = MaterialTheme.typography.titleMedium, color = Look.ink)
                val prefs = vm.settings.current.routePrefs.summary(sp)
                // With a warning about them, the choices needn't be read out too.
                if (prefs.isNotEmpty() && r.route.avoidedSlopes.isEmpty()) Text(prefs, style = MaterialTheme.typography.bodyMedium)
                app.pistio.core.routing.RouteAdvice.avoidedLine(r.route, sp)?.let {
                    Text("⚠ $it", style = MaterialTheme.typography.bodyMedium, color = Look.warning)
                }
                app.pistio.core.routing.RouteAdvice.closedLine(r.route, sp)?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = Look.warning)
                }
                if (r.awaitingStart) androidx.compose.material3.Button(onClick = { Usage.tap("route_go"); vm.startRoute(); showRoute = false },
                    Modifier.fillMaxWidth().padding(vertical = 8.dp).heightIn(min = 64.dp), // gloves
                    colors = Look.blueButton()) { Text(sp.texts.go, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold) }
                r.previewArea?.let { Text(sp.texts.directionsStartOnceYoureAt(it), style = MaterialTheme.typography.bodyMedium) }
                Spacer(Modifier.padding(6.dp))
                val fixes by vm.contributions.all.collectAsStateWithLifecycle()
                RouteSteps(r.shown, map?.ways.orEmpty(), focusedLeg, sp, onAway = { vm.notHere(it, r.shown) }) { leg ->
                    focusedLeg = leg
                    // That part of the way above the sheet; tapped again, the whole way.
                    val pts = leg?.let { i -> app.pistio.core.routing.Itinerary.legs(r.shown, map?.ways.orEmpty(), sp).getOrNull(i) }
                        ?.let { l -> r.shown.geometry.subList(l.startIndex, minOf(l.endIndex + 1, r.shown.geometry.size)) } ?: r.shown.geometry
                    BoundingBox.enclosing(pts)?.let { b ->
                        val dLat = maxOf(b.maxLatitude - b.minLatitude, 0.003)
                        focus = BoundingBox(b.minLatitude - dLat * 1.4, b.minLongitude - 0.001, b.maxLatitude + dLat * 0.2, b.maxLongitude + 0.001)
                    }
                }
                // The line said "not here" is gone with the new way: Undo stays a while.
                app.pistio.core.community.MapFixes.justSaid(fixes, map?.id, Time.now()).forEach { c ->
                    WithUndo(sp, { vm.undoFix(c, replan = true) }) { FixHint(sp.texts.isntHere(map?.ways?.get(c.wayId)?.let { w -> sp.shortName(w) }.orEmpty()), it) }
                }
                FixHint(sp.texts.notHereHint, Modifier.padding(top = 8.dp))
            }
        }
    }
}

@Composable
private fun SearchPill(title: String, conditions: @Composable () -> Unit, onClick: () -> Unit, onLocate: () -> Unit, placeholder: Boolean = false,
                       status: @Composable () -> Unit = {}) {
    // One line, three places to tap: search, the weather, where I am. How many slopes and lifts, and that the area works
    // offline, are in the list search opens (Bogdan, 28 Dec 2026: more room for the map).
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp), shadowElevation = 6.dp, color = MaterialTheme.colorScheme.surface) {
        Row(Modifier.height(androidx.compose.foundation.layout.IntrinsicSize.Min).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            // usage: logged by the caller
            Row(Modifier.weight(1f).fillMaxHeight().heightIn(min = 48.dp).testTag("top_search").clickable(onClick = onClick).padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Search, null, tint = Look.ink)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    if (placeholder) FitText(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else FitText(title, style = MaterialTheme.typography.titleMedium, color = Look.ink)
                    status()
                }
            }
            conditions()
            // usage: logged by the caller
            IconButton(onClick = onLocate) { Icon(Icons.Filled.MyLocation, texts.showWhereIAm, tint = Look.link) }
        }
    }
}

/** How tall the chips over the map are. */
internal val MAP_CHIP = 40.dp

/** The Waze-style report button: warm and loud against the cold map so it's easy to find with gloves on. */
@Composable
private fun ReportChip(label: String, onClick: () -> Unit) {
    // usage: logged by the caller
    AssistChip(onClick = onClick, modifier = Modifier.heightIn(min = MAP_CHIP), shape = CircleShape, label = { Text(label, fontWeight = FontWeight.ExtraBold, maxLines = 1, softWrap = false) },
        leadingIcon = { Icon(Icons.Filled.Campaign, null, Modifier.size(18.dp)) },
        colors = AssistChipDefaults.assistChipColors(containerColor = Color(0xFFC2410C), labelColor = Color.White, leadingIconContentColor = Color.White),
        elevation = AssistChipDefaults.assistChipElevation(elevation = 3.dp), border = null)
}

@Composable
private fun MapChip(control: String, label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    AssistChip(onClick = { Usage.tap(control); onClick() }, modifier = Modifier.heightIn(min = MAP_CHIP), shape = CircleShape, label = { Text(label, maxLines = 1, softWrap = false) }, leadingIcon = { Icon(icon, null, Modifier.size(18.dp)) },
        colors = AssistChipDefaults.assistChipColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = AssistChipDefaults.assistChipElevation(elevation = 3.dp), border = null)
}

/** Night-sky bottom panel shared by Start and the live day. [low]: the live day at a peek, with less air. */
@Composable
internal fun NightPanel(fill: Boolean = false, low: Boolean = false, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    val tall = if (fill) Modifier.fillMaxHeight() else Modifier
    Surface(Modifier.fillMaxWidth().then(tall), shape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp), shadowElevation = 16.dp, color = Color.Transparent) {
        Column(tall.background(Brand.hero).padding(start = 22.dp, end = 22.dp, top = if (low) 10.dp else 18.dp, bottom = if (low) 12.dp else 18.dp), content = content)
    }
}

/** Friends standing in one place on the map: who, and how long ago. Tap one for their card. */
@Composable
private fun TogetherSheet(ids: List<String>, friends: List<app.pistio.android.data.Friend>, group: app.pistio.core.group.RegroupSummary?, sp: app.pistio.core.i18n.Speech,
                          pictureOf: (String) -> String?, onPick: (String) -> Unit) {
    TrackScreen("friends_together")
    Column(Modifier.fillMaxWidth().verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 16.dp).navigationBarsPadding()) {
        Text(sp.texts.friends, style = MaterialTheme.typography.titleLarge, color = Look.ink, modifier = Modifier.padding(bottom = 8.dp))
        ids.forEach { id ->
            val f = friends.firstOrNull { it.id == id }
            val name = (f?.name ?: group?.members?.firstOrNull { it.id == id }?.name ?: return@forEach).removeSuffix(" (demo)")
            Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).testTag("together_friend").clickable { Usage.tap("map_friend", mapOf("from" to "together")); onPick(id) },
                verticalAlignment = Alignment.CenterVertically) {
                PersonAvatar(name, pictureOf(id), 44)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    FitText(name, style = MaterialTheme.typography.titleMedium, color = Look.ink)
                    f?.let { Text(app.pistio.core.social.FriendLive.ago(Time.now() - it.updatedAt, sp), style = MaterialTheme.typography.bodyMedium, color = Look.grey) }
                }
            }
        }
    }
}

/**
 * "George is nearby": a friend from my crew just came within a few hundred metres after a while away. One small line, and
 * not for long: it stands over the map, where the friend is. The notification says it too.
 */
@Composable
private fun NearbyBanner(vm: AppViewModel) {
    val alert by vm.container.nearby.last.collectAsStateWithLifecycle()
    val a = alert ?: return
    LaunchedEffect(a.friendId, a.title) { kotlinx.coroutines.delay(8_000); vm.container.nearby.dismiss() }
    Surface(Modifier.testTag("nearby_banner").clickable { Usage.tap("nearby_banner_close"); vm.container.nearby.dismiss() }, shape = RoundedCornerShape(18.dp), shadowElevation = 4.dp,
        color = Color.Transparent) {
        Row(Modifier.background(Brand.glow).padding(start = 6.dp, end = 14.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(24.dp).background(Color.White, CircleShape), contentAlignment = Alignment.Center) {
                Text(a.name.take(1).uppercase(), fontFamily = PistioType.Display, fontSize = 13.sp, color = Brand.Blue)
            }
            Spacer(Modifier.width(8.dp))
            // Four lines at the biggest font sizes: two cut "Georgiana è a 180 m: Blaue 52 Hasenmuldena…" on a big phone.
            val lines = if (LocalDensity.current.fontScale > 1.3f) 4 else 2
            Text(a.text, style = MaterialTheme.typography.bodyMedium, color = Color.White, fontWeight = FontWeight.Bold, maxLines = lines, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * The route on the map: lifts as a dark cable with a white line along it and station dots, slopes in their colours with
 * a white edge, walks thin grey, all on a teal band so the way stands out. A focused leg stays bright.
 */
internal fun routeItems(route: app.pistio.core.routing.Route, ways: Map<String, app.pistio.core.map.MapWay>, focus: Int?): List<MapItem> {
    val style = app.pistio.core.map.PisteMapStyle
    val out = mutableListOf<MapItem>()
    val segs = app.pistio.core.routing.Itinerary.segments(route, ways)
    for (s in segs) {
        val a = if (focus != null && focus != s.leg) 0.35f else 1f
        out += MapItem.Line(s.points, Brand.Teal.copy(alpha = 0.85f * a), if (s.kind == app.pistio.core.routing.LegKind.WALK) 26f else 46f)
        when (s.kind) {
            app.pistio.core.routing.LegKind.RIDE -> {
                out += MapItem.Line(s.points, Color(style.LIFT.toInt()).copy(alpha = a), 16f)
                out += MapItem.Line(s.points, Color.White.copy(alpha = a), 5f)
            }
            app.pistio.core.routing.LegKind.SKI -> {
                out += MapItem.Line(s.points, Color.White.copy(alpha = a), 30f)
                out += MapItem.Line(s.points, Color(style.pisteColor(s.difficulty).toInt()).copy(alpha = a), 20f)
            }
            else -> out += MapItem.Line(s.points, Color(0xFF6B7280).copy(alpha = a), 8f)
        }
    }
    for (s in segs) if (s.kind == app.pistio.core.routing.LegKind.RIDE) {
        val a = if (focus != null && focus != s.leg) 0.35f else 1f
        listOfNotNull(s.points.firstOrNull(), s.points.lastOrNull()).forEach { out += MapItem.Dot(it, Color(style.LIFT.toInt()).copy(alpha = a), "", 6.0) }
    }
    return out
}

/** Me in the middle of the map between [top] and [cards] (pixels): [always], or only when I'm outside it or within [edge] of its end. */
private fun keepMeInView(control: MapControl, map: app.pistio.core.map.ResortMap?, me: app.pistio.core.Coordinate?, top: Float, cards: Float, edge: Float, always: Boolean) {
    if (me == null || map?.boundingBox?.contains(me) != true || cards == Float.MAX_VALUE) return
    val p = control.pixel(me) ?: return
    val near = minOf(edge, (cards - top) / 4)
    if (always || p.y < top + near || p.y > cards - near || p.x < edge || p.x > control.width - edge) control.put(me, (top + cards) / 2, 14.0)
}

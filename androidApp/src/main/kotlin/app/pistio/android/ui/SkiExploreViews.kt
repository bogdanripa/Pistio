@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package app.pistio.android.ui

import androidx.compose.material3.ExperimentalMaterial3Api
import app.pistio.android.Usage
import app.pistio.android.data.texts
import kotlinx.coroutines.tasks.await
import androidx.compose.material.icons.filled.Close
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.filled.Close
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Terrain
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pistio.android.AppViewModel
import app.pistio.android.R
import app.pistio.core.BoundingBox
import app.pistio.core.Time
import app.pistio.core.i18n.Speech
import app.pistio.core.map.ResortInfo
import app.pistio.core.presence.LocationWords

/**
 * In another ski area (Explore, or zoomed in over it): its name, how far, and two round buttons: the slopes (the
 * camera back over the area) and its page. No START. Home is the map's own location button; panning well away goes
 * home by itself (AutoResort.cameraSettled).
 */
@Composable
internal fun ExploringBar(vm: AppViewModel, sp: Speech, name: String, toSlopes: () -> Unit) {
    val rec by vm.tracker.state.collectAsStateWithLifecycle()
    val info by vm.resorts.info.collectAsStateWithLifecycle()
    // "You're 120 km away": from my last fix (any age), the ski area's box.
    val km = info?.let { i -> (rec.lastPoint?.coordinate ?: vm.container.autoResort.lastHere())?.let { vm.container.autoResort.kmTo(i, it) } }
    NightPanel {
        Row(Modifier.testTag("exploring_bar"), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).testTag("exploring_card")) {
                Text(sp.texts.exploring.uppercase(), style = MaterialTheme.typography.labelMedium, color = Brand.Teal, letterSpacing = 1.5.sp)
                FitText(name.uppercase(), style = MaterialTheme.typography.headlineSmall, color = Color.White, maxLines = 3, minScale = 0.5f)
                km?.let { Text(sp.texts.youreKmAway(it), style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.75f)) }
            }
            Spacer(Modifier.width(10.dp))
            ExploringRoundButton(Icons.Filled.Terrain, sp.texts.showTheSlopes, "exploring_slopes") {
                Usage.tap("explore_slopes", mapOf("area" to info?.id))
                toSlopes()
            }
            Spacer(Modifier.width(8.dp))
            ExploringRoundButton(Icons.Filled.Info, sp.texts.conditions, "exploring_info") {
                Usage.tap("explore_info", mapOf("area" to info?.id))
                vm.resorts.info.value?.let { vm.resortPage.value = it }
            }
        }
    }
}

@Composable
private fun ExploringRoundButton(icon: androidx.compose.ui.graphics.vector.ImageVector, description: String, tag: String, onClick: () -> Unit) {
    // usage: logged by the caller
    Box(Modifier.size(48.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.14f)).clickable(onClick = onClick).testTag(tag)
        .semantics { contentDescription = description; role = androidx.compose.ui.semantics.Role.Button },
        contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = Color.White, modifier = Modifier.size(22.dp))
    }
}

/** No ski area yet. Pistio normally picks it from where you are; this is the fallback. */
@Composable
internal fun WelcomeCard(vm: AppViewModel, sp: Speech, onClose: (() -> Unit)? = null) {
    val rec by vm.tracker.state.collectAsStateWithLifecycle()
    Card(Modifier.fillMaxWidth().testTag("away_card")) { Box {
        onClose?.let { close ->
            IconButton(onClick = { Usage.tap("away_card_close"); close() }, Modifier.align(Alignment.TopEnd)) {
                Icon(androidx.compose.material.icons.Icons.Filled.Close, contentDescription = sp.texts.close, tint = Look.grey)
            }
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // Not allowed to look yet: ask here, with the reason, instead of claiming where I am or waiting for a fix.
            val location = rememberLocationAsk(vm, "away_card")
            // At the largest text the card with two buttons needs the logo's room on a small phone.
            if (location.granted || androidx.compose.ui.platform.LocalDensity.current.fontScale < 1.5f)
                Image(painterResource(R.drawable.pistio_logo), contentDescription = "Pistio", Modifier.height(36.dp))
            Text(if (location.granted) sp.texts.youreNotAtASki else LocationWords.title(sp, location.blocked),
                style = MaterialTheme.typography.titleMedium, color = Look.ink, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            Text(if (location.granted) sp.texts.pistioWakesUpWhenYou else LocationWords.why(sp),
                style = MaterialTheme.typography.bodyMedium, color = Look.grey, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            val nearest by vm.container.autoResort.nearest.collectAsStateWithLifecycle()
            nearest?.let { Text(it.label(sp), style = MaterialTheme.typography.titleSmall, color = Look.ink,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
            if (!location.granted) {
                // The one big button while location is off: without it there's no START.
                Button(onClick = {
                    Usage.tap("find_me", mapOf("blocked" to location.blocked))
                    location.ask {}
                }, Modifier.heightIn(min = 64.dp).fillMaxWidth().testTag("find_me"), shape = RoundedCornerShape(16.dp),
                    colors = Look.blueButton(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.MyLocation, null, Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(LocationWords.turnOn(sp), Modifier.weight(1f, fill = false), fontFamily = PistioType.Display, fontSize = 20.sp,
                                lineHeight = 26.sp, letterSpacing = 1.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        }
                        Text(LocationWords.toStart(sp, location.blocked), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    }
                }
                ExploreButton(vm, sp, big = false)
            } else if (rec.lastPoint == null) Text(sp.texts.waitingForYourLocation,
                style = MaterialTheme.typography.bodySmall, color = Look.grey)
            val context = androidx.compose.ui.platform.LocalContext.current
            remember { app.pistio.android.data.FreshSnow.latest(context) }?.let { FreshSnowRow(vm, it, sp) }
            if (location.granted) ExploreButton(vm, sp)
        }
    } }
}

/**
 * A resort's map on its way, in the place its own card will take: which resort, a bar that moves, and after 20 s that
 * the first time takes longer, with Try again. When it didn't open: why, and Try again.
 */
@Composable
internal fun AreaLoadingCard(vm: AppViewModel, sp: Speech, info: ResortInfo, onClose: () -> Unit) {
    val state by vm.resorts.loading.collectAsStateWithLifecycle()
    var now by remember { mutableStateOf(Time.now()) }
    LaunchedEffect(state.since) { while (state.since != null) { now = Time.now(); kotlinx.coroutines.delay(1_000) } }
    val slow = state.isSlow(now)
    NightPanel {
        Row(Modifier.fillMaxWidth().testTag("area_loading_card"), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                if (state.failed == null) {
                    Text(sp.texts.loading.uppercase(), style = MaterialTheme.typography.labelMedium, color = Brand.Teal, letterSpacing = 1.5.sp)
                    FitText(info.name.uppercase(), style = MaterialTheme.typography.headlineMedium, color = Color.White, maxLines = 3, minScale = 0.5f)
                } else Text(if (state.keepsTrying) sp.texts.mapServersAreBusyWell(info.name) else sp.texts.couldntLoadWithName(info.name),
                    Modifier.padding(vertical = 8.dp).testTag(if (state.keepsTrying) "area_busy" else "area_failed"),
                    style = MaterialTheme.typography.titleMedium, color = Color.White)
            }
            Spacer(Modifier.width(8.dp))
            Box(Modifier.size(48.dp).clip(CircleShape).clickable { Usage.tap("area_loading_close", mapOf("area" to info.id)); onClose() }.testTag("area_loading_close")
                .semantics { contentDescription = sp.texts.close; role = androidx.compose.ui.semantics.Role.Button }, contentAlignment = Alignment.Center) {
                Box(Modifier.size(32.dp).background(Color.White.copy(alpha = 0.15f), CircleShape), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Close, null, tint = Color.White, modifier = Modifier.size(18.dp))
                }
            }
        }
        if (state.failed == null) {
            Spacer(Modifier.height(10.dp))
            // How long is unknown: it just moves.
            LinearProgressIndicator(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape), color = Brand.Teal, trackColor = Color.White.copy(alpha = 0.15f))
            if (slow) Text(sp.texts.theFirstTimeCanTake, Modifier.padding(top = 10.dp), style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.8f))
        }
        if (slow || state.failed != null) Button(onClick = { Usage.tap("area_try_again"); vm.resorts.retry() },
            Modifier.padding(top = 10.dp).fillMaxWidth().heightIn(min = 48.dp), shape = RoundedCornerShape(16.dp), colors = Look.blueButton()) { Text(sp.texts.tryAgain) }
    }
}

/** While a day records, or for a new copy of the open map: "Loading Sinaia…" right away; after 20 s "Still loading…" with Try again; on failure, why and Try again. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AreaLoadingChip(vm: AppViewModel, sp: Speech) {
    val state by vm.resorts.loading.collectAsStateWithLifecycle()
    val name = state.loading?.name
    val failed = state.failed
    if (name == null && failed == null) return
    // The map servers are busy: calm, no button, it retries by itself.
    failed?.takeIf { state.keepsTrying }?.let { b ->
        Row(Modifier.testTag("area_busy").background(MaterialTheme.colorScheme.surface.copy(alpha = 0.95f), RoundedCornerShape(50))
            .padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(sp.texts.mapServersAreBusyWell(b.name),
                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
        }
        return
    }
    var now by remember { mutableStateOf(app.pistio.core.Time.now()) }
    LaunchedEffect(state.since) { while (state.since != null) { now = app.pistio.core.Time.now(); kotlinx.coroutines.delay(1_000) } }
    val slow = state.isSlow(now)
    // The button goes under the words when both don't fit on one line: beside it they were cut ("Mayrhofen Hippach nu s-a").
    FlowRow(Modifier.background(MaterialTheme.colorScheme.surface.copy(alpha = 0.95f), RoundedCornerShape(20.dp))
        .padding(horizontal = 14.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.Center) {
        val words = MaterialTheme.typography.labelLarge
        Row(Modifier.align(Alignment.CenterVertically), verticalAlignment = Alignment.CenterVertically) {
            if (name != null) {
                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text(if (slow) sp.texts.stillLoadingFirstTimeCan(name) else sp.texts.loadingWithN(name), style = words, color = MaterialTheme.colorScheme.onSurface)
            } else failed?.let { Text(sp.texts.couldntLoadWithName(it.name), style = words, color = MaterialTheme.colorScheme.onSurface) }
        }
        if (slow || failed != null) Button(onClick = { Usage.tap("area_try_again"); vm.resorts.retry() }, colors = Look.blueButton(), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
            modifier = Modifier.align(Alignment.CenterVertically).heightIn(min = 32.dp)) { Text(sp.texts.tryAgain) }
    }
}

/**
 * The map's location button while exploring: one fix (on screen, GPS is fine), fed to the tracker for my dot and
 * "N km away", and a view with both me and the ski area. Null when there's no fix (or no permission).
 */
@android.annotation.SuppressLint("MissingPermission")
internal suspend fun locateWhileExploring(vm: AppViewModel, context: android.content.Context, info: app.pistio.core.map.ResortInfo?): BoundingBox? {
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

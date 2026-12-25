package app.pistio.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.LocalCafe
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material.icons.filled.Wc
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pistio.android.AppViewModel
import app.pistio.android.Usage
import app.pistio.core.Coordinate
import app.pistio.core.Time
import app.pistio.core.TrackPoint
import app.pistio.core.community.MapPlaces
import app.pistio.core.community.MissingPlace
import app.pistio.core.community.SpotState
import app.pistio.core.community.ToiletAnswer
import app.pistio.core.i18n.Speech
import app.pistio.core.map.PointOfInterest
import com.google.android.gms.location.CurrentLocationRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await

/** "Add a restaurant or toilets here": a quiet link where they look for one, and what they just added, with Undo. [kind]: what they were looking for. */
@Composable
internal fun AddPlaceRow(vm: AppViewModel, sp: Speech, text: String, kind: PointOfInterest.Kind? = null) {
    val all by vm.contributions.all.collectAsStateWithLifecycle()
    var adding by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        MapPlaces.justAdded(all, vm.map?.id, Time.now()).forEach { c ->
            val m = MapPlaces.place(c) ?: return@forEach
            WithUndo(sp, { vm.undoFix(c) }) { modifier ->
                Row(modifier.heightIn(min = 48.dp).testTag("place_added"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Filled.CheckCircle, null, Modifier.size(22.dp), tint = Brand.Blue)
                    Text(sp.texts.placeAdded(MapPlaces.title(m, sp)), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        fontFamily = PistioType.Body, fontWeight = FontWeight.Bold, fontSize = 15.sp, lineHeight = 21.sp, color = MaterialTheme.colorScheme.onSurface)
                }
            }
        }
        MissingLink("place_missing", text) { adding = true }
    }
    if (adding) PlaceSheet(vm, sp, kind) { adding = false }
}

/** [PlaceForm] in its own sheet, above the keyboard. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun PlaceSheet(vm: AppViewModel, sp: Speech, kind: PointOfInterest.Kind?, onDismiss: () -> Unit) {
    TrackScreen("add_place")
    val haptics = LocalHapticFeedback.current
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).imePadding().navigationBarsPadding().padding(bottom = 16.dp)) {
            PlaceForm(vm, sp, kind) { m, at -> haptics.performHapticFeedback(HapticFeedbackType.LongPress); vm.addPlace(m, at); onDismiss() }
        }
    }
}

/** "What's here?": a restaurant, bar or toilets, right where they stand. Only that is needed; the name and the toilets are extras. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlaceForm(vm: AppViewModel, sp: Speech, first: PointOfInterest.Kind?, onSend: (MissingPlace, Coordinate) -> Unit) {
    var kind by remember { mutableStateOf(first) }
    var name by remember { mutableStateOf("") }
    var toilets by remember { mutableStateOf<ToiletAnswer?>(null) }
    val opened = remember { Time.now() }
    var own by remember { mutableStateOf<TrackPoint?>(null) }
    var gaveUp by remember { mutableStateOf(false) }
    var tries by remember { mutableIntStateOf(0) }
    val context = LocalContext.current
    // A paused day only has rough fixes: one sharp one, for this. The app is on screen.
    LaunchedEffect(tries) { gaveUp = false; sharpFix(vm, context)?.let { own = it }; gaveUp = true }
    val rec by vm.tracker.state.collectAsStateWithLifecycle()
    val map = vm.map
    val spot = MapPlaces.spot(map, listOfNotNull(rec.lastPoint, own), opened, Time.now(), gaveUp)
    val m = kind?.let { MissingPlace(it, name, toilets) }
    val at = spot.at
    val known = if (map != null && m != null && at != null) MapPlaces.known(map, m, at) else null
    val retry = spot.state == SpotState.UNSURE
    val muted = MaterialTheme.colorScheme.onSurfaceVariant

    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Column {
            Text(sp.texts.somethingMissing.uppercase(), fontFamily = PistioType.Body, fontWeight = FontWeight.ExtraBold, fontSize = 12.sp, letterSpacing = 1.5.sp, color = Brand.Blue)
            Text(sp.texts.whatsHere.uppercase(), Modifier.semantics { heading() }, fontFamily = PistioType.Display, fontSize = 30.sp, lineHeight = 38.sp, color = MaterialTheme.colorScheme.onSurface)
            Text(spot.text(sp), Modifier.testTag("place_spot").semantics { liveRegion = LiveRegionMode.Polite }, fontFamily = PistioType.Body, fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp, lineHeight = 21.sp, color = muted)
        }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for ((k, label, icon) in listOf(Triple(PointOfInterest.Kind.RESTAURANT, sp.texts.placeRestaurant, Icons.Filled.Restaurant),
                Triple(PointOfInterest.Kind.TOILETS, sp.texts.toilets, Icons.Filled.Wc), Triple(PointOfInterest.Kind.BAR, sp.texts.barCaf, Icons.Filled.LocalCafe)))
                Pick("place_${k.name}", label, kind == k, Brand.Blue, Modifier.heightIn(min = 64.dp).testTag("place_${k.name}"), icon = icon) {
                    if (kind != k && toilets == ToiletAnswer.NO_TOILETS) toilets = null
                    kind = k
                }
        }
        kind?.let { k ->
            val food = MapPlaces.isFood(k)
            if (food) OutlinedTextField(name, { name = it.take(60) }, Modifier.fillMaxWidth().testTag("place_name"), singleLine = true, shape = RoundedCornerShape(16.dp),
                placeholder = { Text(sp.texts.placeName) })
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (food) sp.texts.placeToilets else sp.texts.placeStairs, fontFamily = PistioType.Body, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurface)
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val answers = listOf(ToiletAnswer.SLOPE_LEVEL to if (food) sp.texts.slopeLevel else sp.texts.placeNoStairs, ToiletAnswer.STAIRS to sp.texts.toiletStairs) +
                        if (food) listOf(ToiletAnswer.NO_TOILETS to sp.texts.toiletNone) else emptyList()
                    // Not needed, so a second tap takes it back.
                    for ((a, label) in answers) Pick("place_wc_${a.name}", label, toilets == a, Brand.Blue, Modifier.testTag("place_wc_${a.name}")) { toilets = a.takeIf { toilets != a } }
                }
            }
        }
        if (known != null && map != null) Text(MapPlaces.knownText(known, map, sp), Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface, RoundedCornerShape(16.dp)).padding(14.dp).testTag("place_known"),
            fontFamily = PistioType.Body, fontWeight = FontWeight.Bold, fontSize = 15.sp, lineHeight = 21.sp, color = MaterialTheme.colorScheme.onSurface)
        else FixHint(sp.texts.placeShared)
        Button(onClick = { Usage.tap("add_place", mapOf("retry" to retry)); if (retry) tries++ else if (m != null && at != null) onSend(m, at) }, enabled = retry || m != null && at != null && known == null,
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("place_send"), colors = ButtonDefaults.buttonColors(containerColor = Brand.Blue)) {
            Text(if (retry) sp.texts.tryAgain else sp.texts.addToMap, fontFamily = PistioType.Body, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp, color = if (retry || m != null && at != null && known == null) Color.White else muted)
        }
    }
}

/** Where they are right now, as exact as the phone can say, or null. It isn't part of the recorded day. */
@android.annotation.SuppressLint("MissingPermission")
private suspend fun sharpFix(vm: AppViewModel, context: android.content.Context): TrackPoint? {
    if (!vm.tracker.hasPermission) return null
    return try {
        LocationServices.getFusedLocationProviderClient(context).getCurrentLocation(CurrentLocationRequest.Builder()
            .setPriority(Priority.PRIORITY_HIGH_ACCURACY).setMaxUpdateAgeMillis(5_000).setDurationMillis(20_000).build(), null).await()?.let {
                TrackPoint(it.time / 1000.0, Coordinate(it.latitude, it.longitude), null, if (it.hasAccuracy()) it.accuracy.toDouble() else 1_000.0, if (it.hasSpeed()) it.speed.toDouble() else null)
            }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        app.pistio.android.Diag.log("map_fix", "place_no_fix", mapOf("error" to e.javaClass.simpleName), "warn"); null
    }
}

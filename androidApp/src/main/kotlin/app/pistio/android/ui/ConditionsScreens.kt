package app.pistio.android.ui

import app.pistio.android.data.Connectivity
import app.pistio.core.net.ServerApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.imePadding
import app.pistio.android.Usage
import app.pistio.android.data.texts
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius

import androidx.compose.ui.focus.focusRequester

import android.annotation.SuppressLint
import android.view.ViewGroup
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Dehaze
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Umbrella
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.WbCloudy
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pistio.android.AppViewModel
import app.pistio.android.data.FreshSnow
import app.pistio.android.data.Photos
import app.pistio.android.data.SkiAreas
import app.pistio.core.Coordinate
import app.pistio.core.Time
import app.pistio.core.conditions.AreaCounts
import app.pistio.core.conditions.ResortConditions
import app.pistio.core.conditions.ConditionsAsk
import app.pistio.core.conditions.BriefingWords
import app.pistio.core.conditions.ConditionsWords
import app.pistio.core.conditions.DayCompare
import app.pistio.core.conditions.ForecastDay
import app.pistio.core.conditions.TempBar
import app.pistio.core.conditions.openUrl
import app.pistio.core.conditions.Explore
import app.pistio.core.notify.NotifyType
import app.pistio.core.conditions.ReportKind
import app.pistio.core.conditions.Webcam
import app.pistio.core.conditions.WebcamAds
import app.pistio.core.conditions.WebcamProblem
import app.pistio.core.i18n.Speech
import app.pistio.core.map.ResortInfo
import app.pistio.core.routing.HoursRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

// Conditions at a ski area (the Ski tab's line and panel, the resort page) and Explore (any ski area, offline).
// Data: ConditionsRepository, asked only when a panel or page opens (or the app comes to the front at a ski area).

private val Ink = Color(0xFF0B1530)
private val Muted = Color(0xFF5B6475)
private val Tile = Color(0xFFEEF2F8)

fun weatherIcon(code: Int?): ImageVector = when (ConditionsWords.symbol(code)) {
    "sun" -> Icons.Filled.WbSunny
    "partly" -> Icons.Filled.WbCloudy
    "fog" -> Icons.Filled.Dehaze
    "rain" -> Icons.Filled.Umbrella
    "snow" -> Icons.Filled.AcUnit
    "storm" -> Icons.Filled.FlashOn
    else -> Icons.Filled.Cloud
}

private fun iconTint(code: Int?): Color = when (ConditionsWords.symbol(code)) {
    "sun" -> Color(0xFFFFB300); "partly" -> Color(0xFFFFA000); "snow" -> Brand.Blue; else -> Color(0xFF7A8699)
}

/** "−6°C at 2,000 m · 12 cm new · 4 cams ›" under the search bar on the Ski tab. Tap: the Conditions panel. */
@Composable
fun ConditionsLine(vm: AppViewModel, info: ResortInfo, onTap: () -> Unit) {
    val sp = vm.container.speech()
    val q = remember(info.id, vm.map?.id) { vm.conditionsQuery(info) }
    val all by vm.container.weather.byKey.collectAsStateWithLifecycle()
    val c = all[q.key]
    // Once per area opened (kept 20 minutes); never polled.
    LaunchedEffect(q.key) { vm.container.weather.load(q) }
    Surface(onClick = onTap, modifier = Modifier.testTag("conditions_line"), shape = RoundedCornerShape(50), color = Color.White.copy(alpha = 0.94f), shadowElevation = 2.dp) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(weatherIcon(c?.main?.code), null, Modifier.size(18.dp), tint = iconTint(c?.main?.code))
            Spacer(Modifier.width(6.dp))
            Text(c?.let { ConditionsWords.line(it, sp) } ?: sp.texts.weatherAndWebcams,
                style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = Ink, maxLines = 2,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            Icon(Icons.Filled.ChevronRight, null, Modifier.size(18.dp), tint = Muted)
        }
    }
}

/** The Conditions line tapped: tiles, what skiers say, 5 days, webcams, and the way to the full resort page. */
@Composable
fun ConditionsPanel(vm: AppViewModel, info: ResortInfo, onClose: () -> Unit) {
    TrackScreen("conditions_panel")
    val sp = vm.container.speech()
    val q = remember(info.id) { vm.conditionsQuery(info) }
    val all by vm.container.weather.byKey.collectAsStateWithLifecycle()
    val loading by vm.container.weather.loading.collectAsStateWithLifecycle()
    LaunchedEffect(q.key) { vm.container.weather.load(q) }
    val c = all[q.key]
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(info.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        if (c != null) {
            WeatherTiles(c, sp)
            ReportsBlock(vm, c, info, sp)
            // The height the line above the map shows too, so it isn't mistaken for the top's.
            if (c.forecast.isNotEmpty()) PageSection(ConditionsWords.forecastTitle(c, minOf(5, c.forecast.size), sp)) { ForecastStrip(c, 5, sp) }
            WebcamCarousel(vm, c, sp)
        } else ConditionsPlaceholder(vm, q.key in loading, sp)
        Surface(onClick = { Usage.tap("all_conditions"); onClose(); vm.resortPage.value = info }, shape = RoundedCornerShape(14.dp), color = Brand.Blue.copy(alpha = 0.10f)) {
            Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(sp.texts.allConditionsForecastAndWebcams, color = Brand.Blue,
                    fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Icon(Icons.AutoMirrored.Filled.ArrowForward, null, tint = Brand.Blue)
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun ConditionsPlaceholder(vm: AppViewModel, loading: Boolean, sp: Speech) {
    Row(Modifier.fillMaxWidth().background(Tile, RoundedCornerShape(16.dp)).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
        if (loading) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Icon(Icons.Filled.CloudOff, null, tint = Muted)
        Spacer(Modifier.width(10.dp))
        Text(when {
            loading -> sp.texts.gettingTheConditions
            vm.container.server.hasSession -> sp.texts.noConditionsYetTheyLoad
            else -> sp.texts.signInToSeeConditions
        }, color = Muted, style = MaterialTheme.typography.bodyMedium)
    }
}

/** TOP · 1,980 m −6° Sunny · wind 25 km/h | BASE · 1,400 m −1° Fog. */
@Composable
fun WeatherTiles(c: ResortConditions, sp: Speech) {
    // Large text: one above the other, so "wind 12 km/h" keeps its words whole.
    if (LocalDensity.current.fontScale >= 1.5f) Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        c.top?.let { WeatherTile(ConditionsWords.topTitle(it, sp), it, sp, dark = true, Modifier.fillMaxWidth()) }
        c.base?.let { WeatherTile(ConditionsWords.baseTitle(it, sp), it, sp, dark = false, Modifier.fillMaxWidth()) }
    } else Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        c.top?.let { WeatherTile(ConditionsWords.topTitle(it, sp), it, sp, dark = true, Modifier.weight(1f)) }
        c.base?.let { WeatherTile(ConditionsWords.baseTitle(it, sp), it, sp, dark = false, Modifier.weight(1f)) }
    }
}

@Composable
private fun WeatherTile(title: String, w: app.pistio.core.conditions.WeatherNow, sp: Speech, dark: Boolean, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(16.dp)).then(if (dark) Modifier.background(Brand.hero) else Modifier.background(Tile)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, letterSpacing = 1.sp,
            color = if (dark) Brand.Teal else Brand.Blue)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(ConditionsWords.temp(w.tempC), fontFamily = PistioType.Display, fontSize = 32.sp, color = if (dark) Color.White else Ink)
            Spacer(Modifier.width(6.dp))
            Icon(weatherIcon(w.code), null, tint = if (dark) Color.White else iconTint(w.code))
        }
        Text(ConditionsWords.tileDetail(w, sp), style = MaterialTheme.typography.bodySmall, maxLines = 2,
            color = if (dark) Color.White.copy(alpha = 0.8f) else Muted)
    }
}

/** Today's skiing hours next to yesterday's: what the 7 AM briefing opens. "WARMER AND SUNNIER", then line by line. */
@Composable
fun DayCompareCard(c: DayCompare, sp: Speech) {
    val soft = Color.White.copy(alpha = 0.8f)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Brand.hero).padding(16.dp).testTag("day_compare"),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        FitText(BriefingWords.title(c, sp), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, color = Brand.Teal)
        BriefingWords.headline(c, sp)?.let {
            FitText(it.uppercase(), style = androidx.compose.material3.LocalTextStyle.current.copy(lineHeight = 34.sp), fontFamily = PistioType.Display, fontSize = 28.sp, color = Color.White, maxLines = 3)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            FitText(BriefingWords.todayTitle(sp), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 3)
            if (c.yesterday != null) FitText(BriefingWords.yesterdayTitle(sp), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = soft, maxLines = 3)
        }
        BriefingWords.rows(c, sp).forEach { r ->
            HorizontalDivider(color = Color.White.copy(alpha = 0.14f))
            // One stop for the screen reader: "Temperature, −3°C, +4°, −7°C".
            Column(Modifier.semantics(mergeDescendants = true) {}) {
                Text(r.label, style = MaterialTheme.typography.bodySmall, color = soft)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FitText(r.today, Modifier.weight(1f, fill = false), fontWeight = FontWeight.Bold, fontSize = 20.sp, color = Color.White, minScale = 0.5f)
                        r.change?.let {
                            Text(it, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = Brand.Navy, maxLines = 1, softWrap = false,
                                modifier = Modifier.background(if (r.up) Brand.Teal else Brand.Ice, RoundedCornerShape(50)).padding(horizontal = 8.dp, vertical = 2.dp))
                        }
                    }
                    if (c.yesterday != null) FitText(r.yesterday ?: "–", Modifier.weight(1f), fontSize = 17.sp, color = soft, minScale = 0.5f)
                }
            }
        }
        Text(BriefingWords.note(c, sp), style = MaterialTheme.typography.bodySmall, color = soft)
    }
}

/** "Skiers say: sunny, icy." · "3 reports, last 12 min ago" · How is it? */
@Composable
fun ReportsBlock(vm: AppViewModel, c: ResortConditions, info: ResortInfo, sp: Speech) {
    var asking by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().background(Tile, RoundedCornerShape(16.dp)).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(ConditionsWords.reportsLine(c.reports, Time.now(), sp) ?: sp.texts.whatsItLikeUpThere,
                fontWeight = FontWeight.SemiBold, color = Ink)
            Text(ConditionsWords.reportsDetail(c.reports, Time.now(), sp), style = MaterialTheme.typography.bodySmall, color = Muted)
        }
        Spacer(Modifier.width(10.dp))
        Button(onClick = { Usage.tap("how_is_it"); asking = true }, colors = ButtonDefaults.buttonColors(containerColor = Brand.Blue)) { Text(sp.texts.howIsIt) }
    }
    if (asking) HowIsItDialog(vm, sp) { asking = false }
}

/** "How is it?": one tap. The server takes it only from someone recording at a ski area. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HowIsItDialog(vm: AppViewModel, sp: Speech, onDone: () -> Unit) {
    TrackScreen("how_is_it")
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }
    var sent by remember { mutableStateOf(false) }
    AlertDialog(onDismissRequest = onDone,
        title = { Text(sp.texts.howIsIt) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(sp.texts.tellOtherSkiersWhatIts, color = Muted)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ReportKind.entries.forEach { k ->
                        OutlinedButton(enabled = !sent, onClick = {
                            Usage.tap("how_is_it_send", mapOf("kind" to k.name))
                            sent = vm.container.reportHowItIs(k)
                            message = if (!sent) sp.texts.reportsComeFromSkiersOn
                                else if (Connectivity.isOnline) sp.texts.thanks else sp.texts.savedOfflineWellSendIt
                            if (sent) scope.launch { delay(1200); onDone() }
                        }) { Text(k.label(sp.lang).replaceFirstChar { it.uppercase() }) }
                    }
                }
                message?.let { Text(it, fontWeight = FontWeight.SemiBold, color = Ink) }
            }
        },
        confirmButton = { TextButton(onClick = { Usage.tap("how_is_it_close"); onDone() }) { Text(sp.texts.close) } })
}

/** The forecast at the top: a strip of [days] (the panel). */
@Composable
fun ForecastStrip(c: ResortConditions, days: Int, sp: Speech) {
    val list = c.forecast.take(days)
    if (list.isEmpty()) return
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        list.forEachIndexed { i, d ->
            Column(Modifier.weight(1f).background(Tile, RoundedCornerShape(12.dp)).padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                FitText(ConditionsWords.dayLabel(d.day, i, sp), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = Muted, maxLines = 1, minScale = 0.5f)
                Icon(weatherIcon(d.code), null, Modifier.size(20.dp), tint = iconTint(d.code))
                FitText(ConditionsWords.temp(d.hiC), fontWeight = FontWeight.Bold, color = Ink, maxLines = 1, minScale = 0.4f)
                FitText(ConditionsWords.temp(d.loC), style = MaterialTheme.typography.bodySmall, color = Muted, maxLines = 1, minScale = 0.4f)
                FitText(ConditionsWords.daySnow(d), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = Brand.Blue, maxLines = 1, minScale = 0.4f)
                SunHours(d, sp, MaterialTheme.typography.labelSmall)
            }
        }
    }
    SunNote(c, sp, Modifier.padding(top = 8.dp))
}

/** A small sun and the day's hours of it: "5 h". */
@Composable
private fun SunHours(d: ForecastDay, sp: Speech, style: TextStyle) {
    val h = ConditionsWords.daySun(d) ?: return
    val spoken = ConditionsWords.daySunSpoken(d, sp) ?: h
    Row(Modifier.clearAndSetSemantics { contentDescription = spoken }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        Icon(Icons.Filled.WbSunny, null, Modifier.size(13.dp), tint = Color(0xFFFFB300))
        FitText(h, style = style, fontWeight = FontWeight.Bold, color = Ink, maxLines = 1, minScale = 0.4f)
    }
}

/** Which hours the sun is counted in. */
@Composable
private fun SunNote(c: ResortConditions, sp: Speech, modifier: Modifier = Modifier) {
    ConditionsWords.sunNote(c, sp)?.let { Text(it, modifier, style = MaterialTheme.typography.bodySmall, color = Muted) }
}

/** The day's low to high on the week's scale: colder days sit to the left. */
@Composable
private fun TempRange(bar: TempBar?, modifier: Modifier) {
    Canvas(modifier.height(6.dp)) {
        val r = CornerRadius(size.height / 2)
        drawRoundRect(Color(0xFFD5DDEA), cornerRadius = r)
        if (bar == null) return@Canvas
        val w = maxOf(size.height, (size.width * (bar.to - bar.from)).toFloat())
        val x = minOf((size.width * bar.from).toFloat(), size.width - w)
        drawRoundRect(Brush.horizontalGradient(listOf(Brand.Blue, Brand.Teal), startX = x, endX = x + w), Offset(x, 0f), Size(w, size.height), r)
    }
}

/** … and a list of 7 (the resort page). */
@Composable
private fun ForecastList(c: ResortConditions, sp: Speech) {
    val list = c.forecast.take(7)
    Column(Modifier.fillMaxWidth().background(Tile, RoundedCornerShape(16.dp)).padding(horizontal = 14.dp)) {
        list.forEachIndexed { i, d ->
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(vertical = 6.dp).semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
                FitText(ConditionsWords.dayLabel(d.day, i, sp), fontWeight = FontWeight.Bold, color = Ink, modifier = Modifier.width(44.dp), maxLines = 1, minScale = 0.35f)
                // The icon says the sky (its word is for screen readers), with the snow under it.
                Column(Modifier.width(48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(weatherIcon(d.code), ConditionsWords.weather(d.code, sp), Modifier.size(24.dp), tint = iconTint(d.code))
                    ConditionsWords.daySnowOrNull(d)?.let {
                        FitText(it, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = Brand.Blue, maxLines = 1, minScale = 0.4f)
                    }
                }
                Spacer(Modifier.width(8.dp))
                Box(Modifier.width(50.dp)) { SunHours(d, sp, MaterialTheme.typography.bodyMedium) }
                FitText(ConditionsWords.temp(d.loC), color = Muted, modifier = Modifier.width(38.dp), textAlign = androidx.compose.ui.text.style.TextAlign.End, maxLines = 1, minScale = 0.4f)
                TempRange(ConditionsWords.tempBar(c, d, 7), Modifier.weight(1f).padding(horizontal = 8.dp))
                FitText(ConditionsWords.temp(d.hiC), fontWeight = FontWeight.Bold, color = Ink, modifier = Modifier.width(34.dp), textAlign = androidx.compose.ui.text.style.TextAlign.End, maxLines = 1, minScale = 0.4f)
            }
            if (i < list.size - 1) HorizontalDivider()
        }
        if (ConditionsWords.sunNote(c, sp) != null) {
            HorizontalDivider()
            SunNote(c, sp, Modifier.padding(vertical = 9.dp))
        }
    }
}

/** Webcams near the area: a picture when the feed has one, the page in the in-app browser. Long-press: report it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun WebcamCarousel(vm: AppViewModel, c: ResortConditions, sp: Speech) {
    if (c.webcams.isEmpty()) return
    var open by remember { mutableStateOf<String?>(null) }
    var reporting by remember { mutableStateOf<Webcam?>(null) }
    var reported by remember { mutableStateOf(false) }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        c.webcams.forEach { w ->
            Box(Modifier.size(220.dp, 132.dp).clip(RoundedCornerShape(14.dp)).background(Brand.hero)
                .combinedClickable(onClick = { app.pistio.android.Usage.tap("webcam_open", mapOf("id" to w.id)); open = w.openUrl }, onLongClick = { reporting = w })) {
                val bmp by produceState(Photos.cached(w.imageUrl), w.imageUrl) { if (value == null) value = Photos.load(w.imageUrl) }
                bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                    ?: Icon(Icons.Filled.Videocam, null, Modifier.align(Alignment.Center).size(36.dp), tint = Color.White.copy(alpha = 0.6f))
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.45f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.65f))))
                Column(Modifier.align(Alignment.BottomStart).padding(10.dp)) {
                    if (w.pending == true) Text(sp.texts.waitingForReview, fontSize = 10.sp, fontWeight = FontWeight.Black, color = Brand.Teal)
                    else Text("LIVE", fontSize = 10.sp, fontWeight = FontWeight.Black, color = Color.White,
                        modifier = Modifier.background(Brand.Signal, RoundedCornerShape(50)).padding(horizontal = 5.dp))
                    FitText(w.name, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 2, minScale = 0.45f)
                }
            }
        }
    }
    open?.let { url -> InAppBrowser(url) { open = null } }
    reporting?.let { w ->
        AlertDialog(onDismissRequest = { reporting = null },
            title = { Text(sp.texts.whatsWrongWithThisWebcam) },
            text = {
                Column {
                    WebcamProblem.entries.forEach { p ->
                        TextButton(onClick = {
                            Usage.tap("webcam_problem", mapOf("id" to w.id, "problem" to p.name))
                            reporting = null
                            vm.container.actions.add(ServerApi.reportWebcam(w.id, p)); reported = true
                        }) { Text(p.label(sp)) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { Usage.tap("webcam_problem_cancel"); reporting = null }) { Text(sp.texts.cancel) } })
    }
    if (reported) AlertDialog(onDismissRequest = { reported = false }, title = { Text(sp.texts.thanksWellLookAtIt) },
        confirmButton = { TextButton(onClick = { Usage.tap("webcam_reported_ok"); reported = false }) { Text("OK") } })
}

/** Webcam pages, inside the app, without the ads that push the camera off the screen ([WebcamAds]). */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun InAppBrowser(url: String, onClose: () -> Unit) {
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    FullScreenDialog(onDismissRequest = onClose) {
        Surface(Modifier.fillMaxSize(), color = Color.White) {
            Column {
                Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { Usage.tap("webcam_close"); onClose() }) { Icon(Icons.Filled.Close, contentDescription = texts.close) }
                    Text(android.net.Uri.parse(url).host.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    if (loading) CircularProgressIndicator(Modifier.padding(end = 14.dp).size(22.dp), strokeWidth = 2.dp)
                }
                if (failed) Column(Modifier.fillMaxSize().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Filled.CloudOff, null, Modifier.size(36.dp), tint = Muted)
                    Text(texts.checkYourInternetAndTry, fontWeight = FontWeight.Bold, color = Ink, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    TextButton(onClick = { Usage.tap("webcam_try_again"); loading = true; failed = false }) { Text(texts.tryAgain, fontWeight = FontWeight.Bold) }
                } else AndroidView<android.view.View>(factory = { ctx ->
                    // In a frame, at full size: on its own it draws over the header while it loads, and pages measure
                    // their height as 0 (cookie questions collapse to their buttons, without the text).
                    val web = WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.loadWithOverviewMode = true
                        settings.useWideViewPort = true
                        webViewClient = object : WebViewClient() {
                            // A link into another app (intent://, market://): the camera's page stays.
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
                                request.url.scheme != "http" && request.url.scheme != "https"
                            // As soon as there's a page to see, and once more when it's all there.
                            override fun onPageCommitVisible(view: WebView, url: String?) = view.evaluateJavascript(WebcamAds.script, null)
                            override fun onPageFinished(view: WebView, url: String?) { loading = false; view.evaluateJavascript(WebcamAds.script, null) }
                            // The page itself didn't open: our words, not the browser's error page.
                            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                                if (request.isForMainFrame) { loading = false; failed = true }
                            }
                        }
                        loadUrl(url)
                    }
                    FrameLayout(ctx).apply { addView(web, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)) }
                }, onRelease = { ((it as ViewGroup).getChildAt(0) as WebView).destroy() }, modifier = Modifier.fillMaxSize().navigationBarsPadding())
            }
        }
    }
}

/** "Suggest a webcam": a name and a link (page or picture). Shows to me at once, to others once approved. */
@Composable
private fun SuggestWebcamDialog(vm: AppViewModel, info: ResortInfo, sp: Speech, onDone: () -> Unit) {
    TrackScreen("suggest_webcam")
    var name by remember { mutableStateOf("") }
    var link by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    AlertDialog(onDismissRequest = onDone,
        title = { Text(sp.texts.suggestAWebcam) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text(sp.texts.nameEGCota2000) }, singleLine = true)
                OutlinedTextField(link, { link = it.trim() }, label = { Text("https://…") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                Text(sp.texts.aWebcamPageOrPicture(info.name),
                    style = MaterialTheme.typography.bodySmall, color = Muted)
                message?.let { Text(it, color = Brand.Signal) }
            }
        },
        confirmButton = {
            TextButton(enabled = !sending && name.isNotBlank() && link.lowercase().startsWith("https://"), onClick = {
                Usage.tap("webcam_send")
                sending = true
                val q = vm.conditionsQuery(info)
                val isImage = listOf(".jpg", ".jpeg", ".png", ".webp").any { link.lowercase().substringBefore('?').endsWith(it) }
                scope.launch {
                    try {
                        vm.container.server.suggestWebcam(name.trim(), q.area.center, link, isImage)
                        vm.container.weather.load(q, force = true)
                        onDone()
                    } catch (e: Exception) {
                        message = sp.texts.couldntSendItCheckThe
                    } finally { sending = false }
                }
            }) { Text(sp.texts.send) }
        },
        dismissButton = { TextButton(onClick = { Usage.tap("suggest_webcam_cancel"); onDone() }) { Text(sp.texts.cancel) } })
}

/** A ski area's page: open its slope map (a read-only visit), counts, weather now, what skiers say, 7 days, webcams. */
@Composable
fun ResortPage(vm: AppViewModel, info: ResortInfo, onClose: () -> Unit) {
    TrackScreen("resort_page")
    val sp = vm.container.speech()
    val q = remember(info.id) { vm.conditionsQuery(info) }
    val all by vm.container.weather.byKey.collectAsStateWithLifecycle()
    val loading by vm.container.weather.loading.collectAsStateWithLifecycle()
    val openInfo by vm.resorts.info.collectAsStateWithLifecycle()
    val mapState by vm.mapState.collectAsStateWithLifecycle()
    var suggesting by remember { mutableStateOf(false) }
    // "Every lift and slope", and every lift's hours, unfolded.
    var listOpen by rememberSaveable(info.id) { mutableStateOf(false) }
    var hoursOpen by rememberSaveable(info.id) { mutableStateOf(false) }
    val headings = remember(info.id) { mutableMapOf<Boolean, Float>() }
    val scope = rememberCoroutineScope()
    // Clear of the status bar.
    val below = with(LocalDensity.current) { 64.dp.toPx() }
    LaunchedEffect(q.key) { vm.container.weather.load(q) }
    LaunchedEffect(info.id) { vm.container.boards.refresh(info.id, here = false, looking = true, keep = openInfo?.id == info.id) }
    val boards by vm.container.boards.byArea.collectAsStateWithLifecycle()
    val board = boards[info.id]?.board
    val c = all[q.key]
    val context = androidx.compose.ui.platform.LocalContext.current
    val rec by vm.tracker.state.collectAsStateWithLifecycle()
    val here = rec.lastPoint?.coordinate ?: vm.container.autoResort.lastHere()
    val km = here?.let { (SkiAreas.catalog(context).distance(info, it) / 1000).roundToInt() }
    // "You're here" only when a fix from the last 15 minutes is inside this area, however the page was opened.
    val atIt = rec.lastPoint?.takeIf { Time.now() - it.time < 15 * 60 }
        ?.let { info.box.expanded(app.pistio.core.map.ResortFinder.MARGIN).contains(it.coordinate) } == true
    LaunchedEffect(info.id) {
        app.pistio.android.Diag.log("explore", "resort_page", mapOf("area" to info.id, "here" to atIt, "km" to km))
    }
    FullScreenDialog(onDismissRequest = onClose) {
        Surface(Modifier.fillMaxSize(), color = Color.White) {
            val scroll = rememberScrollState()
            Box {
            Column(Modifier.verticalScroll(scroll)) {
                HeroHeader(
                    if (atIt) sp.texts.youreHere else km?.let { sp.texts.youreKmAway(it) } ?: sp.texts.exploring,
                    info.name,
                    trailing = { IconButton(onClick = { Usage.tap("resort_page_close"); onClose() }) { Icon(Icons.Filled.Close, sp.texts.close, tint = Color.White) } },
                ) {
                    if (!atIt) Button(onClick = { Usage.tap("open_slope_map", mapOf("area" to info.id)); vm.visit(info) }, modifier = Modifier.padding(top = 12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Brand.Teal, contentColor = Brand.Navy)) {
                        Icon(Icons.Filled.Map, null); Spacer(Modifier.width(8.dp)); Text(sp.texts.openSlopeMap, fontWeight = FontWeight.Bold)
                    }
                }
                Column(Modifier.padding(16.dp).navigationBarsPadding().padding(bottom = DialogFoot), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                    val now = Time.now()
                    val loaded = mapState?.first?.takeIf { openInfo?.id == info.id }
                    val counts = AreaCounts.known(loaded, board, now)
                    val listed = board?.saysSomething(now) == true
                    // A tap on a count goes to them in the list below, or without one (the resort doesn't say what's open) to the map's own list.
                    val toList: (Boolean) -> Unit = { lifts ->
                        Usage.tap("resort_count", mapOf("area" to info.id, "of" to if (lifts) "lifts" else "slopes", "listed" to listed))
                        if (!listed) vm.show(info, null, lifts) else {
                            val unfolding = !listOpen
                            listOpen = true
                            scope.launch {
                                if (unfolding) delay(350) // there's nothing to scroll to before
                                headings[lifts]?.let { scroll.animateScrollTo((scroll.value + it - below).roundToInt()) }
                            }
                        }
                    }
                    // As tall as each other, also when one label takes two lines.
                    Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        counts?.let { n ->
                            Stat(n.slopesOpen?.let { "$it/${n.slopes}" } ?: "${n.slopes}",
                                if (n.slopesOpen != null) sp.texts.slopesOpen else sp.texts.slopes, Modifier.weight(1f).testTag("slope_count"), down = listed) { toList(false) }
                            Stat(n.liftsOpen?.let { "$it/${n.lifts}" } ?: "${n.lifts}",
                                if (n.liftsOpen != null) sp.texts.liftsRunning else sp.texts.liftsLower, Modifier.weight(1f).testTag("lift_count"), down = listed) { toList(true) }
                        }
                        c?.takeIf { it.skiersToday > 0 }?.let { Stat("${it.skiersToday}", sp.texts.pistioSkiersToday, Modifier.weight(1f)) }
                    }
                    val hours = app.pistio.core.routing.LiftHours.today(info.id, loaded, now, board)
                    HoursTile(hours.resortLine(sp), hours.rows(now, sp), sp, hoursOpen, {
                        Usage.tap("resort_hours", mapOf("area" to info.id, "open" to it))
                        hoursOpen = it
                    }) { way ->
                        Usage.tap("resort_way", mapOf("area" to info.id, "way" to way, "from" to "hours"))
                        vm.show(info, way)
                    }
                    if (board != null && listed) BoardList(board, now, sp, listOpen, { listOpen = it }, { way, row ->
                        Usage.tap("resort_way", mapOf("area" to info.id, "way" to way, "from" to "list", "status" to row.status?.key))
                        vm.show(info, way)
                    }, headings)
                    if (c != null) {
                        c.compare?.takeIf { it.isCurrent(Time.now()) }?.let { DayCompareCard(it, sp) }
                        PageSection(sp.texts.weatherNow) { WeatherTiles(c, sp) }
                        ReportsBlock(vm, c, info, sp)
                        if (c.forecast.isNotEmpty()) PageSection(ConditionsWords.forecastTitle(c, minOf(7, c.forecast.size), sp)) { ForecastList(c, sp) }
                        PageSection(sp.texts.webcams + if (c.webcams.isEmpty()) "" else " · " + ConditionsWords.camCount(c.webcams.size, sp)) {
                            WebcamCarousel(vm, c, sp)
                        }
                    } else ConditionsPlaceholder(vm, q.key in loading, sp)
                    TextButton(onClick = { Usage.tap("suggest_webcam"); suggesting = true }, enabled = vm.container.server.hasSession) {
                        Icon(Icons.Filled.AddCircleOutline, null); Spacer(Modifier.width(6.dp))
                        Text(sp.texts.suggestAWebcam, fontWeight = FontWeight.Bold)
                    }
                }
            }
            NightStatusBar(scroll)
            }
        }
    }
    if (suggesting) SuggestWebcamDialog(vm, info, sp) { suggesting = false }
}

/** A number on the resort page. With [onTap] it's a button; [down]: to something further down the page, else to another screen. */
@Composable
private fun Stat(value: String, label: String, modifier: Modifier, down: Boolean = false, onTap: (() -> Unit)? = null) {
    val haptics = LocalHapticFeedback.current
    Column(modifier.fillMaxHeight().clip(RoundedCornerShape(14.dp)).background(Tile)
        .then(if (onTap == null) Modifier else Modifier.clickable(role = Role.Button) { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove); onTap() }) // usage: resort_count, by its caller
        .padding(12.dp)) {
        Row {
            Text(value, Modifier.weight(1f), fontFamily = PistioType.Display, fontSize = 26.sp, color = Ink, maxLines = 1)
            if (onTap != null) Icon(if (down) Icons.Filled.ExpandMore else Icons.Filled.ChevronRight, null, Modifier.size(20.dp), tint = Ink)
        }
        Text(label, style = MaterialTheme.typography.bodySmall, color = Muted, maxLines = 2)
    }
}

/** The ski area's hours; a tap unfolds every lift's. */
@Composable
private fun HoursTile(line: String, rows: List<HoursRow>, sp: Speech, open: Boolean, onOpen: (Boolean) -> Unit, onPick: (String) -> Unit) {
    val haptics = LocalHapticFeedback.current
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Tile)) {
        Row(Modifier.fillMaxWidth()
            .then(if (rows.isEmpty()) Modifier else Modifier.clickable(role = Role.Button) { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove); onOpen(!open) }) // usage: resort_hours, by its caller
            .heightIn(min = 48.dp).padding(12.dp).testTag("resort_hours"), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Schedule, null, tint = Ink, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(line, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Ink)
            if (rows.isNotEmpty()) Icon(if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null, tint = Ink)
        }
        AnimatedVisibility(open && rows.isNotEmpty()) { HoursList(rows, sp, onPick) }
    }
}

@Composable
private fun PageSection(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Black, letterSpacing = 1.2.sp, color = Muted)
        content()
    }
}

/** Explore: any ski area in the world (the bundled catalog, offline). Your ski areas, Nearby, Popular, and search. */
@Composable
fun ExploreScreen(vm: AppViewModel, onClose: () -> Unit) {
    TrackScreen("explore")
    val sp = vm.container.speech()
    val context = androidx.compose.ui.platform.LocalContext.current
    var query by remember { mutableStateOf("") }
    val days by vm.logbook.days.collectAsStateWithLifecycle()
    val all by vm.container.weather.byKey.collectAsStateWithLifecycle()
    val here = vm.tracker.state.value.lastPoint?.coordinate ?: vm.container.autoResort.lastHere()
    val sections by produceState<List<Explore.Section>?>(null, query, days.size) {
        // Not the Default threads: opening a map keeps those busy, and the list would wait behind it.
        value = withContext(Dispatchers.IO) {
            Explore.sections(SkiAreas.catalog(context), here, Explore.visitedCounts(days.map { it.resortId }),
                vm.container.autoResort.known(), query, sp)
        }
    }
    // A search, once typing stops: its length and how many it found (never the text).
    LaunchedEffect(query) {
        if (query.isBlank()) return@LaunchedEffect
        kotlinx.coroutines.delay(1_500)
        app.pistio.android.Usage.tap("explore_search", mapOf("chars" to query.length, "results" to sections?.sumOf { it.rows.size }))
    }
    FullScreenDialog(onDismissRequest = onClose) {
        Surface(Modifier.fillMaxSize(), color = Color.White) {
            Column {
                Row(Modifier.fillMaxWidth().statusBarsPadding().padding(start = 4.dp, end = 16.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { Usage.tap("explore_back"); onClose() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, sp.texts.back) }
                    Text(sp.texts.explore, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                }
                // Opened from the top "Search ski areas" pill: straight into typing.
                val focus = remember { androidx.compose.ui.focus.FocusRequester() }
                val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
                LaunchedEffect(Unit) {
                    if (vm.exploreSearchFocus.value) {
                        vm.exploreSearchFocus.value = false
                        kotlinx.coroutines.delay(150)
                        runCatching { focus.requestFocus() }
                        keyboard?.show()
                    }
                }
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                    .focusRequester(focus).testTag("explore_search"),
                    placeholder = { Text(sp.texts.searchAnySkiArea) }, singleLine = true,
                    shape = RoundedCornerShape(50))
                val list = sections
                // Large text: the name gets the row's whole width, and as many lines as it needs.
                val large = androidx.compose.ui.platform.LocalDensity.current.fontScale >= 1.3f
                val lines = if (large) Int.MAX_VALUE else 2
                if (list == null) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                else LazyColumn(Modifier.fillMaxSize().imePadding().navigationBarsPadding(), contentPadding = PaddingValues(bottom = DialogFoot)) {
                    list.forEach { s ->
                        item(key = "h" + s.title) {
                            Text(s.title, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Black, letterSpacing = 1.2.sp,
                                color = Muted, modifier = Modifier.padding(start = 16.dp, top = 18.dp, bottom = 6.dp))
                        }
                        items(s.rows, key = { s.title + it.area.id }) { r ->
                            val t = all[ConditionsAsk.of(r.area).key]?.main?.tempC
                            Row(Modifier.fillMaxWidth().testTag("explore_row").clickable { app.pistio.android.Usage.tap("explore_pick", mapOf("area" to r.area.id, "section" to s.title, "searched" to query.isNotBlank())); vm.resortPage.value = r.area }.padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                if (!large) {
                                    Box(Modifier.size(40.dp).background(Brand.glow, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                                        Text(r.area.name.take(1).uppercase(), fontFamily = PistioType.Display, fontSize = 18.sp, color = Color.White)
                                    }
                                    Spacer(Modifier.width(12.dp))
                                }
                                Column(Modifier.weight(1f)) {
                                    FitText(r.area.name, fontWeight = FontWeight.Bold, color = Ink, maxLines = lines)
                                    Text(r.subtitle(sp), style = MaterialTheme.typography.bodySmall, color = Muted, maxLines = lines, overflow = TextOverflow.Ellipsis)
                                    if (large) t?.let { Text(ConditionsWords.temp(it), fontWeight = FontWeight.Bold, color = Ink) }
                                }
                                if (!large) t?.let { Text(ConditionsWords.temp(it), fontWeight = FontWeight.Bold, color = Ink) }
                            }
                        }
                    }
                    if (list.all { it.rows.isEmpty() }) item {
                        Text(sp.texts.noSkiAreaByThat, color = Muted, modifier = Modifier.padding(16.dp))
                    }
                }
            }
        }
    }
}

/** "FRESH SNOW NEAR YOU · Sinaia · 12 cm overnight" on the away card, from the last fresh-snow push (two days). */
@Composable
fun FreshSnowRow(vm: AppViewModel, snow: FreshSnow, sp: Speech) {
    Surface(onClick = { Usage.tap("fresh_snow_near_you"); vm.openResortAt(snow.lat, snow.lon, snow.areaName) }, shape = RoundedCornerShape(14.dp), color = Brand.Blue.copy(alpha = 0.08f)) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.AcUnit, null, tint = Brand.Blue)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(sp.texts.freshSnowNearYou, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Black,
                    letterSpacing = 1.sp, color = Brand.Blue)
                Text(sp.texts.cmOvernight(areaName = snow.areaName, cm = snow.cm), fontWeight = FontWeight.Bold, color = Ink)
            }
            Icon(Icons.Filled.ChevronRight, null, tint = Muted)
        }
    }
}

/** The away card's way in: EXPLORE RESORTS. */
@Composable
fun ExploreButton(vm: AppViewModel, sp: Speech) {
    Button(onClick = { app.pistio.android.Usage.tap("explore_open"); vm.showExplore.value = true }, colors = ButtonDefaults.buttonColors(containerColor = Brand.Blue),
        modifier = Modifier.fillMaxWidth()) {
        Icon(Icons.Filled.Explore, null); Spacer(Modifier.width(8.dp))
        Text(sp.texts.exploreResortsCaps, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
    }
}

/** More > Notifications: one switch per kind (kept on the server, which checks it before every push). */
@Composable
fun NotificationsScreen(vm: AppViewModel, onBack: () -> Unit) {
    TrackScreen("notifications_settings")
    val sp = vm.container.speech()
    val store = vm.container.notificationSettings
    val prefs by store.current.collectAsStateWithLifecycle()
    val askNotifications = rememberNotificationsAsk("settings")
    LaunchedEffect(Unit) { store.refresh() }
    androidx.activity.compose.BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize()) {
        HeroHeader(sp.texts.moreTab, sp.texts.notifications,
            trailing = { IconButton(onClick = { Usage.tap("virtual_visit_back"); onBack() }) { Icon(Icons.Filled.Close, sp.texts.back, tint = Color.White) } })
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
            AutoStartSetting(vm, sp)
            SectionTitle(sp.texts.tellMeAbout)
            NotifyType.entries.filter { k -> k.under?.let(prefs::isOn) ?: true }.forEach { k ->
                Row(Modifier.fillMaxWidth().padding(start = if (k.under == null) 0.dp else 20.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(k.title(sp.lang), fontWeight = FontWeight.SemiBold)
                        Text(k.detail(sp.lang), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(prefs.isOn(k), { on ->
                        Usage.tap("setting_notify_" + k.name.lowercase(), mapOf("value" to on))
                        if (k == NotifyType.FRIEND_DAYS) vm.settings.update { it.copy(notifyFriendDays = on) }
                        if (on) askNotifications()
                        store.set(k, on)
                    }, enabled = vm.container.server.hasSession)
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(NotifyType.needHelpNote(sp.lang),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(24.dp))
        }
    }
}

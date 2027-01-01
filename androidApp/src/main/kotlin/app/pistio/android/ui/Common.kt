package app.pistio.android.ui

import androidx.compose.material.icons.filled.Landscape
import app.pistio.android.Usage
import app.pistio.android.data.texts
import app.pistio.android.data.AppLanguage
import androidx.compose.foundation.background
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp
import app.pistio.android.R
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.filled.DownhillSkiing
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.Snowboarding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.border
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.clickable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.pistio.core.activity.ActivityKind
import app.pistio.core.activity.SkiDayStats
import app.pistio.core.map.MapWay
import app.pistio.core.map.PisteDifficulty
import app.pistio.core.map.WayType
import app.pistio.core.routing.Route
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.roundToInt

/** Pistio brand colours (docs/brand), plus the few accents the design system adds. */
object Brand {
    val Blue = Color(0xFF0045FB)
    val Teal = Color(0xFF00D8CC)
    val Navy = Color(0xFF051840)
    /** Night-sky navy for hero surfaces. */
    val Night = Color(0xFF020B22)
    /** Packed-snow background. */
    val Powder = Color(0xFFF3F6FB)
    /** Live / recording / "stop" — warm against the cold palette. */
    val Signal = Color(0xFFFF4D2E)
    val Ice = Color(0xFFD9F9F6)

    /** Hero gradient: night → navy → brand blue. */
    val hero = Brush.linearGradient(listOf(Night, Navy, Color(0xFF0A2F9E)), start = Offset(0f, 0f), end = Offset(900f, 1400f))
    val glow = Brush.linearGradient(listOf(Blue, Color(0xFF0091FF), Teal))
}

/** The phone is in dark mode: the app follows it, like WhatsApp (Bogdan, 26 Dec 2026). The map stays light. */
val LocalDark = androidx.compose.runtime.staticCompositionLocalOf { false }

/**
 * The colours that change with the phone's light or dark setting. Dark is Night and Navy, not grey (docs/design-system.md,
 * "Dark and light"). [Brand] never changes: for the map, night-sky headers and what stands on them.
 * iPhone: `CardColor` and `Color.brand…`.
 */
object Look {
    @Composable fun pair(light: Color, dark: Color): Color = if (LocalDark.current) dark else light

    /** Behind cards. */
    val page: Color @Composable get() = pair(Brand.Powder, Brand.Night)
    /** A plain page or sheet. */
    val paper: Color @Composable get() = pair(Color.White, Brand.Night)
    /** A card on [page]. */
    val card: Color @Composable get() = pair(Color.White, NavyCard)
    /** A tile on [paper]. */
    val tile: Color @Composable get() = pair(Color(0xFFEEF2F8), NavyCard)
    /** Words and icons. */
    val ink: Color @Composable get() = pair(Brand.Navy, Color.White)
    val muted: Color @Composable get() = pair(Color(0xFF4A5670), OnNavy)
    val grey: Color @Composable get() = pair(Color(0xFF5B6475), OnNavy)
    val line: Color @Composable get() = pair(Color(0xFFD5DCE8), Color(0xFF24386B))
    /** Blue words, icons and edges: brand blue is too dark to read on Navy. Blue behind white words stays [Brand.Blue]. */
    val link: Color @Composable get() = pair(Brand.Blue, LinkOnNavy)
    /** Ice behind words in [ink]. */
    val soft: Color @Composable get() = pair(Brand.Ice, Color(0xFF12386B))
    val iconBox: Color @Composable get() = pair(Brand.Ice, Color(0xFF1D3A80))
    val icon: Color @Composable get() = pair(Brand.Navy, Brand.Teal)
    /** What's picked, and quiet blue buttons. */
    val pick: Color @Composable get() = pair(Brand.Blue.copy(alpha = 0.10f), LinkOnNavy.copy(alpha = 0.22f))
    /** Bad news in small words. */
    val failed: Color @Composable get() = pair(Color(0xFFC22F14), Color(0xFFFF8A73))
    val warning: Color @Composable get() = pair(Color(0xFFB45309), Color(0xFFFFC46B))
    /** Around a slope's badge: a black one would vanish on Navy. */
    val badgeEdge: Color @Composable get() = pair(Color.Transparent, Color.White.copy(alpha = 0.45f))
    /** Around a menu: its Navy would melt into the card it opens over. */
    val menuEdge: androidx.compose.foundation.BorderStroke? @Composable get() = if (LocalDark.current) androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.25f)) else null
    /** Blue button, white words, in both modes. */
    @Composable fun blueButton() = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = Brand.Blue, contentColor = Color.White)

    internal val NavyCard = Color(0xFF0B1F4D)
    internal val OnNavy = Color(0xFFB4C0D8)
    internal val LinkOnNavy = Color(0xFF7EA2FF)
}

private val LightColors = lightColorScheme(
    primary = Brand.Blue, onPrimary = Color.White,
    secondary = Brand.Navy, tertiary = Brand.Teal,
    background = Brand.Powder, surface = Color.White, surfaceVariant = Color(0xFFE8EDF5),
    surfaceContainer = Color.White, surfaceContainerLow = Brand.Powder, surfaceContainerHigh = Color(0xFFEDF1F8), surfaceContainerHighest = Color.White,
    secondaryContainer = Brand.Ice, onSecondaryContainer = Brand.Navy,
    primaryContainer = Color(0xFFDCE6FF), onPrimaryContainer = Brand.Navy,
    onSurface = Brand.Navy, onBackground = Brand.Navy, onSurfaceVariant = Color(0xFF4A5874),
    outline = Color(0xFFC3CCDC), error = Brand.Signal,
)

private val DarkColors = androidx.compose.material3.darkColorScheme(
    primary = Look.LinkOnNavy, onPrimary = Brand.Night,
    secondary = Look.OnNavy, onSecondary = Brand.Night, tertiary = Brand.Teal, onTertiary = Brand.Night,
    background = Brand.Night, surface = Look.NavyCard, surfaceVariant = Color(0xFF16295A),
    surfaceContainer = Brand.Navy, surfaceContainerLowest = Brand.Night, surfaceContainerLow = Brand.Night,
    surfaceContainerHigh = Color(0xFF102659), surfaceContainerHighest = Look.NavyCard,
    secondaryContainer = Color(0xFF1D3A80), onSecondaryContainer = Color.White,
    primaryContainer = Color(0xFF1D3A80), onPrimaryContainer = Color.White,
    onSurface = Color.White, onBackground = Color.White, onSurfaceVariant = Look.OnNavy,
    outline = Color(0xFF4A5F96), outlineVariant = Color(0xFF24386B), error = Color(0xFFFF8A73), onError = Brand.Night,
)

/**
 * Type: Anton (tall, condensed, poster-like — snowboard graphics and lift-ticket energy) for headlines and
 * big numbers; Manrope (friendly geometric sans) for everything you read. Both SIL Open Font License,
 * see docs/fonts.
 */
object PistioType {
    val Display = FontFamily(Font(R.font.anton))
    val Body = FontFamily(
        Font(R.font.manrope_medium, FontWeight.Normal),
        Font(R.font.manrope_medium, FontWeight.Medium),
        Font(R.font.manrope_semibold, FontWeight.SemiBold),
        Font(R.font.manrope_bold, FontWeight.Bold),
        Font(R.font.manrope_extrabold, FontWeight.ExtraBold),
        Font(R.font.manrope_extrabold, FontWeight.Black),
    )

    val typography: Typography = Typography().let { t ->
        fun TextStyle.body() = copy(fontFamily = Body)
        fun TextStyle.display(size: Int, line: Int) = copy(fontFamily = Display, fontSize = size.sp, lineHeight = line.sp, letterSpacing = 0.5.sp, fontWeight = FontWeight.Normal)
        Typography(
            displayLarge = t.displayLarge.display(64, 64), displayMedium = t.displayMedium.display(48, 50), displaySmall = t.displaySmall.display(38, 42),
            headlineLarge = t.headlineLarge.display(34, 38), headlineMedium = t.headlineMedium.display(28, 32), headlineSmall = t.headlineSmall.display(24, 28),
            titleLarge = t.titleLarge.body().copy(fontWeight = FontWeight.ExtraBold, fontSize = 22.sp),
            titleMedium = t.titleMedium.body().copy(fontWeight = FontWeight.Bold),
            titleSmall = t.titleSmall.body().copy(fontWeight = FontWeight.Bold),
            bodyLarge = t.bodyLarge.body(), bodyMedium = t.bodyMedium.body(), bodySmall = t.bodySmall.body(),
            labelLarge = t.labelLarge.body().copy(fontWeight = FontWeight.ExtraBold, letterSpacing = 0.3.sp),
            labelMedium = t.labelMedium.body().copy(fontWeight = FontWeight.Bold),
            labelSmall = t.labelSmall.body().copy(fontWeight = FontWeight.Bold, letterSpacing = 0.6.sp),
        )
    }
}

@Composable
fun PistioTheme(content: @Composable () -> Unit) {
    val dark = androidx.compose.foundation.isSystemInDarkTheme()
    androidx.compose.runtime.CompositionLocalProvider(LocalDark provides dark) {
        MaterialTheme(
            colorScheme = if (dark) DarkColors else LightColors,
            typography = PistioType.typography,
            shapes = Shapes(small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(18.dp), large = RoundedCornerShape(26.dp)),
            content = content,
        )
    }
}

/** Stylised ridge line for hero headers (not any real mountain). */
private val ridge = listOf(0f to .78f, .08f to .62f, .16f to .70f, .27f to .44f, .34f to .55f, .43f to .30f, .52f to .48f,
    .60f to .40f, .70f to .58f, .78f to .36f, .87f to .52f, .94f to .46f, 1f to .60f)

/** Night-sky header with mountains, poster-style title. Used at the top of Friends, Logbook and More. */
@Composable
fun HeroHeader(eyebrow: String?, title: String, modifier: Modifier = Modifier, trailing: @Composable () -> Unit = {},
               content: @Composable ColumnScope.() -> Unit = {}) {
    LightStatusBarIcons()
    Box(modifier.fillMaxWidth().background(Brand.hero)) {
        Canvas(Modifier.matchParentSize()) {
            val far = Path().apply {
                moveTo(0f, size.height); ridge.forEach { (x, y) -> lineTo(x * size.width, (y * 0.9f + 0.12f) * size.height) }
                lineTo(size.width, size.height); close()
            }
            drawPath(far, Color.White.copy(alpha = 0.05f))
            val near = Path().apply {
                moveTo(0f, size.height); ridge.forEach { (x, y) -> lineTo((1 - x) * size.width, (y * 0.5f + 0.5f) * size.height) }
                lineTo(0f, size.height); close()
            }
            drawPath(near, Brush.verticalGradient(listOf(Brand.Teal.copy(alpha = 0.18f), Color.Transparent)))
        }
        Column(Modifier.statusBarsPadding().padding(start = 20.dp, end = 12.dp, top = 12.dp, bottom = 20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    eyebrow?.let { Text(it.uppercase(), style = MaterialTheme.typography.labelMedium, color = Brand.Teal, letterSpacing = 1.5.sp) }
                    Text(title.uppercase(), style = MaterialTheme.typography.headlineLarge, color = Color.White)
                }
                trailing()
            }
            content()
        }
    }
}

/** A big poster number with a small label underneath. */
@Composable
fun BigStat(value: String, label: String, modifier: Modifier = Modifier, color: Color = Color.Unspecified, labelColor: Color = Color.Unspecified) {
    Column(modifier) {
        Text(value, style = MaterialTheme.typography.headlineMedium, color = color, maxLines = 1)
        Text(label.uppercase(), style = MaterialTheme.typography.labelSmall,
            color = if (labelColor == Color.Unspecified) MaterialTheme.colorScheme.onSurfaceVariant else labelColor)
    }
}

object Format {
    /** With the decimal point of the app's language, which can differ from the phone's. */
    private fun kilometres(m: Double) = "%.1f".format(java.util.Locale.ROOT, m / 1000).replace(".", AppLanguage.lang.texts.decimalSeparator)
    fun distance(m: Double) = if (m >= 1000) "${kilometres(m)} km" else "${m.roundToInt()} m"
    fun speed(mps: Double) = "${(mps * 3.6).roundToInt()} km/h"
    /** Elapsed time as a stopwatch: 0:42, 1:05:09. */
    fun clock(seconds: Double): String {
        val t = seconds.coerceAtLeast(0.0).toLong()
        val h = t / 3600; val m = (t % 3600) / 60; val s = t % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }
    fun altitude(m: Double?) = m?.let { "${it.roundToInt()} m" } ?: "–"
    fun duration(s: Double): String {
        if (!s.isFinite()) return "–"
        val mins = (s / 60).roundToInt()
        return if (mins >= 60) "${mins / 60} h ${mins % 60} min" else "${maxOf(mins, 1)} min"
    }
    private val zone get() = ZoneId.systemDefault()
    fun day(epoch: Double): String = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
        // In the app's language, which can differ from the phone's.
        .withLocale(java.util.Locale.forLanguageTag(AppLanguage.lang.tag))
        .format(Instant.ofEpochMilli((epoch * 1000).toLong()).atZone(zone))
    fun speedNumber(mps: Double): String = "%.0f".format(mps * 3.6)
    fun distanceNumber(m: Double): String = if (m >= 1000) kilometres(m) else "${m.roundToInt()}"
    fun distanceUnit(m: Double): String = if (m >= 1000) "km" else "m"
    fun time(epoch: Double): String = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
        .format(Instant.ofEpochMilli((epoch * 1000).toLong()).atZone(zone))
}

val PisteDifficulty?.color: Color
    get() = when (this) {
        PisteDifficulty.NOVICE -> Color(0xFF2E7D32)
        PisteDifficulty.EASY -> Color(0xFF1565C0)
        PisteDifficulty.INTERMEDIATE -> Color(0xFFD32F2F)
        PisteDifficulty.ADVANCED, PisteDifficulty.EXPERT -> Color(0xFF111111)
        PisteDifficulty.FREERIDE -> Color(0xFFEF6C00)
        null -> Color(0xFF7B1FA2)
    }

val MapWay.color: Color get() = if (type == WayType.PISTE) signedDifficulty.color else Color(0xFF616161)

val MapWay.icon: ImageVector
    get() = when (type) {
        WayType.LIFT -> app.pistio.core.map.LiftKind.of(liftType).imageVector
        WayType.PISTE -> Icons.Filled.DownhillSkiing
        WayType.CONNECTOR -> Icons.AutoMirrored.Filled.DirectionsWalk
    }

val ActivityKind.label: String get() = when (this) { 
    ActivityKind.SKIING -> texts.friendIsSkiing; ActivityKind.LIFT -> texts.onALift; ActivityKind.STOPPED -> texts.friendIsStandingStill
}
val ActivityKind.color get() = when (this) { ActivityKind.SKIING -> Color(0xFF1565C0); ActivityKind.LIFT -> Color(0xFFEF6C00); ActivityKind.STOPPED -> Color.Gray }
val ActivityKind.icon get() = when (this) {
    ActivityKind.SKIING -> Icons.Filled.Snowboarding; ActivityKind.LIFT -> app.pistio.core.map.LiftKind.GENERIC.imageVector; ActivityKind.STOPPED -> Icons.Filled.PauseCircle
}

@Composable
fun WayRow(way: MapWay, modifier: Modifier = Modifier, detail: String? = null) {
    Row(modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (way.isLift) LiftTile(way.liftType)
        else Box(Modifier.size(32.dp).background(way.color, RoundedCornerShape(7.dp)), contentAlignment = Alignment.Center) {
            Icon(way.icon, null, tint = Color.White, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(AppLanguage.speech.shortName(way))
            Text(detail ?: "${AppLanguage.speech.kindLabel(way)} · ${Format.distance(way.length)}", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (way.status == app.pistio.core.map.OperatingStatus.CLOSED) {
            Text(texts.closed, color = Look.pair(Color(0xFFD32F2F), Color(0xFFFF8A73)), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
fun StatTile(title: String, value: String, modifier: Modifier = Modifier) = BigStat(value, title, modifier)

@Composable
fun StatsGrid(stats: SkiDayStats, sp: app.pistio.core.i18n.Speech) {
    val rows = app.pistio.core.activity.DayStat.entries.map { k ->
        app.pistio.core.activity.LogbookWords.stat(k, sp) to when (k) {
            app.pistio.core.activity.DayStat.DOWNHILL -> Format.distance(stats.downhillDistance)
            app.pistio.core.activity.DayStat.VERTICAL -> Format.distance(stats.verticalDescent)
            app.pistio.core.activity.DayStat.TOP_SPEED -> Format.speed(stats.topSpeed)
            app.pistio.core.activity.DayStat.RUNS -> "${stats.runs}"
            app.pistio.core.activity.DayStat.LIFTS -> "${stats.liftRides}"
            app.pistio.core.activity.DayStat.TYPICAL_SPEED -> Format.speed(stats.averageSpeed)
            app.pistio.core.activity.DayStat.SKIING -> Format.duration(stats.skiingTime)
            app.pistio.core.activity.DayStat.BREAKS -> Format.duration(stats.breakTime)
            app.pistio.core.activity.DayStat.MAX_ALTITUDE -> Format.altitude(stats.maxAltitude)
        }
    }.chunked(3)
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        rows.forEach { row ->
            Row(Modifier.fillMaxWidth()) { row.forEach { (t, v) -> StatTile(t, v, Modifier.weight(1f)) } }
        }
    }
}

/**
 * The itinerary as people read it: ride, ski down, ride, ski down. Lifts, slopes and walks look different;
 * with [onFocus] a line can be tapped to show that part on the map, with [onAway] swiped left: that lift or slope isn't there.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun RouteSteps(route: Route, ways: Map<String, MapWay> = emptyMap(), focus: Int? = null,
               sp: app.pistio.core.i18n.Speech = app.pistio.core.i18n.Speech.EN,
               onAway: ((app.pistio.core.routing.ItineraryLeg) -> Unit)? = null,
               /** Closed for now, though the route goes that way (a preview that ignores closures). */
               closedNow: ((app.pistio.core.routing.ItineraryLeg) -> Boolean)? = null, onFocus: ((Int?) -> Unit)? = null) {
    val legs = androidx.compose.runtime.remember(route, ways, sp.lang) { app.pistio.core.routing.Itinerary.legs(route, ways, sp) }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        legs.forEachIndexed { i, leg ->
            val selected = focus == i
            val walk = leg.kind == app.pistio.core.routing.LegKind.WALK
            val line: @Composable () -> Unit = { Row(
                Modifier.fillMaxWidth()
                    .then(if (onAway != null) Modifier.background(androidx.compose.material3.BottomSheetDefaults.ContainerColor) else Modifier)
                    .background(if (selected) Look.pick else Color.Transparent, RoundedCornerShape(12.dp))
                    .then(if (onFocus != null) Modifier.clickable { Usage.tap("day_entry"); onFocus(if (selected) null else i) } else Modifier)
                    .padding(horizontal = 6.dp, vertical = if (walk) 4.dp else 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LegIcon(leg)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    if (walk) {
                        Text("${leg.title} ${Format.distance(leg.distance)}", style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        Text(leg.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                        Text(leg.rideLine(sp) ?: if (leg.kind == app.pistio.core.routing.LegKind.RIDE) sp.texts.ride + " · ${Format.duration(leg.duration)}"
                             else "${Format.distance(leg.distance)} · ${Format.duration(leg.duration)}",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (closedNow?.invoke(leg) == true) Text(sp.texts.previewClosedNowLabel, style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Bold, color = Look.warning)
                    }
                }
                if (selected) Icon(androidx.compose.material.icons.Icons.Filled.CenterFocusStrong, null, tint = Look.link)
            } }
            // By what it is, not by its place in the list: the list gets shorter while skiing.
            androidx.compose.runtime.key(leg.steps.firstOrNull()?.wayId, i) {
                if (walk || onAway == null) line() else SwipeAway(sp.texts.notHere, { onAway(leg) }, Modifier.testTag("route_step")) { line() }
            }
        }
    }
}

/** Lifts: dark tile with the lift's symbol. Slopes: a disc in the slope's colour. Walks: small and grey. */
@Composable
private fun LegIcon(leg: app.pistio.core.routing.ItineraryLeg) {
    val style = app.pistio.core.map.PisteMapStyle
    when (leg.kind) {
        app.pistio.core.routing.LegKind.RIDE -> LiftTile(leg.liftType)
        app.pistio.core.routing.LegKind.SKI -> Box(Modifier.size(32.dp).background(Color(style.pisteColor(leg.difficulty).toInt()), CircleShape)
            .border(1.5.dp, Color.White, CircleShape), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.DownhillSkiing, null, tint = Color.White, modifier = Modifier.size(18.dp))
        }
        else -> Box(Modifier.size(width = 32.dp, height = 22.dp), contentAlignment = Alignment.Center) {
            Icon(Icons.AutoMirrored.Filled.DirectionsWalk, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text.uppercase(), style = MaterialTheme.typography.labelLarge, color = Look.link, letterSpacing = 1.2.sp,
        modifier = modifier.padding(top = 18.dp, bottom = 6.dp))
}

/** How many dark-topped screens each window shows now: the old one can close after the new one opens. */
private val darkTops = java.util.WeakHashMap<android.view.Window, Int>()

/** The status bar's icons: white in dark mode and on a night-sky header, else dark. */
private fun statusBarIcons(window: android.view.Window, view: android.view.View, dark: Boolean) {
    val onNight = (darkTops[window] ?: 0) > 0
    androidx.core.view.WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !onNight && !dark
}

/** On screens topped by the night-sky hero (full-screen dialogs too): light status bar icons while they're shown. */
@Composable
fun LightStatusBarIcons() {
    val view = androidx.compose.ui.platform.LocalView.current
    val dark = LocalDark.current
    androidx.compose.runtime.DisposableEffect(view, dark) {
        val window = (view.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window
            ?: (view.context as? android.app.Activity)?.window
        fun shown(by: Int) {
            val w = window ?: return
            darkTops[w] = ((darkTops[w] ?: 0) + by).coerceAtLeast(0)
            statusBarIcons(w, view, dark)
        }
        shown(1)
        onDispose { shown(-1) }
    }
}

/** Over the top of a map, under what floats on it: the clock is white in dark mode, and the map under it light. */
@Composable
fun MapTopShade() {
    if (LocalDark.current) Spacer(Modifier.fillMaxWidth().background(Brush.verticalGradient(
        listOf(Brand.Night.copy(alpha = 0.85f), Brand.Night.copy(alpha = 0.6f), Color.Transparent))).statusBarsPadding().height(28.dp))
}

/** Under a header that scrolls away: the clock stays on night blue, never over the page's words. */
@Composable
fun NightStatusBar(scroll: androidx.compose.foundation.ScrollState) {
    if (scroll.value > 0) androidx.compose.foundation.layout.Spacer(Modifier.fillMaxWidth().background(Brand.Night).statusBarsPadding())
}

/**
 * A page over everything, up to the top edge. By default Android starts a dialog under the status bar, which left a grey
 * strip above the page (seen above the resort page's dark header). From Android 15 on: before that Compose measures a
 * dialog without the bars, so a taller window would leave a gap at the bottom instead.
 */
@Composable
fun FullScreenDialog(onDismissRequest: () -> Unit, content: @Composable () -> Unit) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismissRequest,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val view = androidx.compose.ui.platform.LocalView.current
        val dark = LocalDark.current
        androidx.compose.runtime.DisposableEffect(view, dark) {
            val window = (view.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window
            // Before Android 15 the page starts under the clock: nothing of the light map behind it shows there in dark mode.
            if (window != null && dark && android.os.Build.VERSION.SDK_INT < 35) window.setDimAmount(1f)
            if (window != null && android.os.Build.VERSION.SDK_INT >= 35) {
                window.setLayout(android.view.WindowManager.LayoutParams.MATCH_PARENT, android.view.WindowManager.LayoutParams.MATCH_PARENT)
                window.attributes = window.attributes.apply {
                    fitInsetsTypes = 0
                    layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                }
                // Dark clock on the white pages, white on the night ones and under a dark header (LightStatusBarIcons).
                statusBarIcons(window, view, dark)
            }
            onDispose { }
        }
        content()
    }
}

/** Full-screen dialogs reach under the gesture bar and aren't told how tall it is: what's last in them stays this far up. */
val DialogFoot = 48.dp

/** A page with nothing to show here: a mountain, what's missing, and when it opens. */
@Composable
fun EmptyPage(title: String, text: String, modifier: Modifier = Modifier) {
    Column(modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically)) {
        Icon(androidx.compose.material.icons.Icons.Filled.Landscape, null, Modifier.size(56.dp), tint = Look.link)
        Text(title.uppercase(), style = MaterialTheme.typography.headlineSmall, color = Look.ink,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

/** A space with no width: a line may end there. */
private const val HYPHEN_BREAK = '\u200B'

/** Android doesn't end a line at a hyphen inside a word, so "Alexandru-Constantin" broke as "Alexandru-Const/antin". */
fun String.breaksAtHyphens(): String = replace(Regex("(?<=\\p{L})-(?=\\p{L})"), "-$HYPHEN_BREAK")

/**
 * A name that must be read whole (resorts, slopes, lifts, people): up to [maxLines] lines, shrinking step by step
 * down to [minScale] of its size before it would be cut; only then an ellipsis. Use it instead of `maxLines = 1`
 * on names (LongNamesTest checks every Text at font scale 2.0). iOS: `.fitLines(…)`.
 */
@Composable
fun FitText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = androidx.compose.material3.LocalTextStyle.current,
    color: Color = Color.Unspecified,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    fontSize: androidx.compose.ui.unit.TextUnit = androidx.compose.ui.unit.TextUnit.Unspecified,
    letterSpacing: androidx.compose.ui.unit.TextUnit = androidx.compose.ui.unit.TextUnit.Unspecified,
    textAlign: androidx.compose.ui.text.style.TextAlign? = null,
    maxLines: Int = 2,
    minScale: Float = 0.7f,
    onFit: (Float) -> Unit = {}, // how much of its full size it's drawn at
) {
    val base = (if (fontSize != androidx.compose.ui.unit.TextUnit.Unspecified) fontSize else style.fontSize).let { if (it == androidx.compose.ui.unit.TextUnit.Unspecified) 14.sp else it }
    val baseLine = style.lineHeight
    var scale by androidx.compose.runtime.remember(text, base) { androidx.compose.runtime.mutableFloatStateOf(1f) }
    var ready by androidx.compose.runtime.remember(text, base) { androidx.compose.runtime.mutableStateOf(false) }
    Text(
        text,
        modifier.drawWithContent { if (ready) drawContent() },
        color = color, fontWeight = fontWeight, fontFamily = fontFamily, letterSpacing = letterSpacing, textAlign = textAlign,
        style = style.copy(
            fontSize = base * scale,
            lineHeight = if (baseLine == androidx.compose.ui.unit.TextUnit.Unspecified) androidx.compose.ui.unit.TextUnit.Unspecified else baseLine * scale,
        ),
        maxLines = maxLines,
        overflow = if (scale <= minScale) androidx.compose.ui.text.style.TextOverflow.Ellipsis else androidx.compose.ui.text.style.TextOverflow.Clip,
        onTextLayout = { r ->
            // A word that doesn't fit its line would be split ("Constanti/n"): smaller first. After a space or a hyphen is fine.
            val split = (0 until r.lineCount - 1).any { i ->
                val e = r.getLineEnd(i)
                e in 1 until text.length && !text[e - 1].isWhitespace() && !text[e].isWhitespace() && text[e - 1] != '-' && text[e - 1] != HYPHEN_BREAK
            }
            if ((r.hasVisualOverflow || split) && scale > minScale) scale = maxOf(minScale, scale - 0.1f) else { ready = true; onFit(scale) }
        },
    )
}

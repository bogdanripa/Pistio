package app.pistio.android.ui

import app.pistio.android.data.texts
import androidx.compose.ui.draw.clipToBounds
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import app.pistio.core.BoundingBox
import app.pistio.core.Coordinate
import app.pistio.core.map.PisteMapStyle
import app.pistio.core.map.PointOfInterest
import app.pistio.core.map.ResortMap
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.views.overlay.Polygon
import org.osmdroid.views.overlay.Overlay
import kotlin.math.roundToInt

/** Your own track's accent (run numbers): the vermilion of the speed scale, not a piste colour; same as the iPhone. */
val TrackColor = Color(0xFFF2541B)

/** Lift rides on your live track: a light line along a dark cable, so they never read as a descent. */
val TrackLiftCasing = Color(0xFF2B2F36)
val TrackLiftCore = Color(0xFFE5E7EB)

/**
 * Today's track as one map item (one [PathsOverlay], a few paths per run, never one overlay per segment):
 * one connected line, descents coloured by speed, yellow (slow) → orange → red (fast), over a thin light edge, thin like Ski Tracks; lifts a thinner dark line with
 * a light line along it (see [app.pistio.core.activity.LiveTrack], which also treats a not-yet-confirmed climb as a lift).
 * Drawn run by run and lift by lift in time order, each whole ([app.pistio.core.activity.TrackUnit]): a later lap
 * covers the edges of the earlier ones it crosses, so laps never stack into a dark band. All opaque.
 * [speed] is the recording's one [app.pistio.core.activity.LiveSpeedTrack]: it only works out the new fixes.
 */
fun trackItems(speed: app.pistio.core.activity.LiveSpeedTrack, points: List<app.pistio.core.TrackPoint>,
               segments: List<app.pistio.core.activity.ActivitySegment>, state: app.pistio.core.activity.ActivityKind?,
               density: Float): List<MapItem> {
    if (points.size < 2) return emptyList()
    val t0 = System.nanoTime()
    val t = speed.update(points, segments, state)
    val styles = unitStyles(t.units, density)
    android.util.Log.i("PistioPerf", "live track: ${points.size} fixes -> ${t.casings.size} descents, ${t.bands.sumOf { it.size }} band lines, " +
        "${t.lifts.size} lifts, ${styles.size} paths in ${(System.nanoTime() - t0) / 1e6} ms")
    return listOf(MapItem.Paths(styles))
}

/**
 * [units] as path styles in drawing order: each run's thin light edge then its colours (one path per band), each lift's
 * cable then its light core. [width] is the coloured line's (dp); [liftCable], [liftCore] and [runColor] (a run without
 * speed colours) are for the Logbook's own colours.
 */
fun unitStyles(units: List<app.pistio.core.activity.TrackUnit>, density: Float,
               width: Float = app.pistio.core.activity.TrackStyle.WIDTH.toFloat(),
               liftCable: Int = TrackLiftCasing.toArgb(), liftCore: (app.pistio.core.activity.TrackUnit) -> Int = { TrackLiftCore.toArgb() },
               runColor: (app.pistio.core.activity.TrackUnit) -> Int? = { null }): List<PathStyle> {
    val style = app.pistio.core.activity.TrackStyle
    val w = width * density
    val edge = style.casingWidth(width.toDouble()).toFloat() * density
    val out = ArrayList<PathStyle>(units.size * 4)
    for (u in units) {
        if (u.lift) {
            out += PathStyle(listOf(u.line), liftCable, w * style.LIFT_CABLE.toFloat() + 2f * density)
            out += PathStyle(listOf(u.line), liftCore(u), w * style.LIFT_CORE.toFloat())
            continue
        }
        out += PathStyle(listOf(u.line), app.pistio.core.activity.SpeedBands.CASING.toInt(), edge)
        if (u.bands.isEmpty()) { runColor(u)?.let { out += PathStyle(listOf(u.line), it, w) }; continue }
        for ((band, lines) in u.bands.groupBy { it.band }) {
            out += PathStyle(lines.map { it.coordinates }, app.pistio.core.activity.SpeedBands.COLORS[band].toInt(), w)
        }
    }
    return out
}

/** Something to draw on top of the resort: a route, a track, a person, a report. */
sealed interface MapItem {
    /** Many lines in a few styles, drawn as one [PathsOverlay]. Same instance → the overlay is kept. */
    class Paths(val styles: List<PathStyle>) : MapItem
    data class Line(val points: List<Coordinate>, val color: Color, val width: Float = 8f) : MapItem
    data class Dot(val at: Coordinate, val color: Color, val title: String, val radius: Double = 6.0) : MapItem
    /** A place to go (a flag), or what a skier reported there ([report]: an exclamation mark). */
    data class Pin(val at: Coordinate, val title: String, val report: Boolean = false) : MapItem
    /** A ski area's name on the zoomed-out map; tapping it flies there. */
    data class Area(val at: Coordinate, val name: String, val id: String) : MapItem
    /** A numbered Toilets / Food result, matching its row in the list. */
    data class Numbered(val at: Coordinate, val number: Int, val title: String) : MapItem
    /** One end of a previewed route ([routePin]). */
    data class End(val at: Coordinate, val start: Boolean, val title: String) : MapItem
    /** Where the route would really start, when the spot under the pin isn't on a slope. */
    data class Snap(val at: Coordinate) : MapItem
    /** A friend: round avatar with initials, white ring, tail and a name pill (faded when stale). */
    data class Friend(val at: Coordinate, val name: String, val status: Color?, val stale: Boolean,
                      val minutesAgo: Int = 0, val concern: Boolean = false, val id: String = "",
                      val photo: android.graphics.Bitmap? = null,
                      /** The friend whose shared ride I follow: a teal ring instead of white. */
                      val highlight: Boolean = false,
                      /** On a lift: its kind, drawn in the status badge. */
                      val liftKind: app.pistio.core.map.LiftKind? = null) : MapItem
    /** Friends in one place at this zoom ([FriendsTogether]): the first one's marker, the others' faces beside it. */
    data class Together(val friends: List<Friend>, val label: String) : MapItem
}

/** Counters for the "PistioPerf" log (adb logcat -s PistioPerf). */
object PerfLog { var rebuilds = 0; var pisteOverlays = 0; var pathBuilds = 0; var layers = 0; var draws = 0; var drawNs = 0L }

/**
 * A hand on the map's camera, for a screen that covers part of it (the route preview): what's under a point of the screen,
 * and views that keep clear of the panel. Heights and points are in the map's own pixels.
 */
class MapControl {
    internal var view: MapView? = null
    /** Every scroll and zoom, by a finger or not. */
    val moves = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST)

    class Camera internal constructor(internal val center: GeoPoint, internal val zoom: Double)

    val width: Int get() = view?.width ?: 0

    fun save(): Camera? = view?.let { Camera(GeoPoint(it.mapCenter.latitude, it.mapCenter.longitude), it.zoomLevelDouble) }
    fun restore(c: Camera?) { if (c != null) view?.controller?.animateTo(c.center, c.zoom, 400L) }

    fun at(x: Float, y: Float): Coordinate? =
        view?.projection?.fromPixels(x.roundToInt(), y.roundToInt())?.let { Coordinate(it.latitude, it.longitude) }

    /** Where [c] is drawn now. */
    fun pixel(c: Coordinate): android.graphics.Point? = view?.projection?.toPixels(c.geo(), null)

    /** Closer or further, with what's under ([x], [y]) staying there. */
    fun zoom(by: Double, x: Float, y: Float) {
        val v = view ?: return
        v.controller.zoomToFixing((v.zoomLevelDouble + by).coerceIn(v.minZoomLevel, v.maxZoomLevel), x.roundToInt(), y.roundToInt())
    }

    fun pan(dx: Float, dy: Float) {
        val v = view ?: return
        at(v.width / 2f + dx, v.height / 2f + dy)?.let { v.controller.animateTo(it.geo()) }
    }

    /** [c] in the middle, [y] from the top, and no further out than [closest]. */
    fun put(c: Coordinate, y: Float, closest: Double) {
        val v = view ?: return
        val zoom = maxOf(v.zoomLevelDouble, closest).coerceAtMost(v.maxZoomLevel)
        v.controller.animateTo(below(c, v.height / 2f - y, zoom), zoom, 500L)
    }

    /** All of [points] between [top] and [bottom], with some room around them. */
    fun frame(points: List<Coordinate>, top: Float, bottom: Float) {
        val v = view ?: return
        val b = BoundingBox.enclosing(points) ?: return
        val edge = 44 * v.resources.displayMetrics.density
        val width = (v.width - 2 * edge).coerceAtLeast(1f); val height = (bottom - top - 2 * edge).coerceAtLeast(edge)
        val lat = b.center.latitude
        val metres = maxOf((b.maxLongitude - b.minLongitude) * DEGREE * kotlin.math.cos(Math.toRadians(lat)) / width, (b.maxLatitude - b.minLatitude) * DEGREE / height)
        val whole = org.osmdroid.util.TileSystem.GroundResolution(lat, 0.0)
        val zoom = (if (metres > 0) kotlin.math.log2(whole / metres) else 16.0).coerceIn(v.minZoomLevel, 16.0)
        v.controller.animateTo(below(b.center, v.height / 2f - (top + bottom) / 2, zoom), zoom, 600L)
    }

    /** The point [pixels] under [c] at [zoom]. */
    private fun below(c: Coordinate, pixels: Float, zoom: Double) =
        GeoPoint(c.latitude - pixels * org.osmdroid.util.TileSystem.GroundResolution(c.latitude, zoom) / DEGREE, c.longitude)

    private companion object { const val DEGREE = 111_319.5 }
}

private fun Coordinate.geo() = GeoPoint(latitude, longitude)

/**
 * The resort drawn like a printed piste map (see [PisteMapOverlay]) on washed-out relief, plus extra
 * items. [focus] re-centres the camera whenever it changes; [onPoiTap] reports taps on huts and WCs,
 * [onWayTap] taps on a slope or lift.
 */
@Composable
fun SkiMap(
    resort: ResortMap?,
    items: List<MapItem>,
    focus: BoundingBox?,
    modifier: Modifier = Modifier,
    onPoiTap: (PointOfInterest) -> Unit = {},
    onWayTap: (app.pistio.core.map.MapWay) -> Unit = {},
    onFriendTap: (String) -> Unit = {},
    onTogetherTap: (List<String>) -> Unit = {},
    onAreaTap: (String) -> Unit = {},
    /** The map was moved by a finger; how many metres it shows from top to bottom now. */
    onMoved: (Double) -> Unit = {},
    /** A finger starts moving the map. */
    onTouched: () -> Unit = {},
    /** The camera has been still for a second on this view; whether a finger moved it there. */
    onCameraSettled: (BoundingBox, Boolean) -> Unit = { _, _ -> },
    /** Your track is drawn: fade the slopes and lifts under it. */
    fadedPistes: Boolean = false,
    /** A past day's runs and lifts: their numbers and names show from further out (the Logbook). */
    dayWays: List<app.pistio.core.map.MapWay>? = null,
    /** Slopes and lifts closed today, drawn dotted. */
    closed: Set<String> = resort?.closedWays.orEmpty(),
    /** For moving the camera from outside. */
    control: MapControl? = null,
) {
    val context = LocalContext.current
    val tap = rememberUpdatedState(onPoiTap)
    val wayTap = rememberUpdatedState(onWayTap)
    val friendTap = rememberUpdatedState(onFriendTap)
    val togetherTap = rememberUpdatedState(onTogetherTap)
    // In quarter steps: friends come together and apart as you zoom, and a pan changes nothing.
    var zoomStep by remember { mutableDoubleStateOf(14.0) }
    val areaTap = rememberUpdatedState(onAreaTap)
    val settled = rememberUpdatedState(onCameraSettled)
    val movedByHand = rememberUpdatedState(onMoved)
    val touchedNow = rememberUpdatedState(onTouched)
    val mapView = remember {
        MapView(context).apply {
            // Relief and contours, desaturated and washed towards white like a printed map.
            // OpenTopoMap's tile servers are for light use: production should serve its own tiles.
            setTileSource(TileSourceFactory.OpenTopo)
            overlayManager.tilesOverlay.setColorFilter(ColorMatrixColorFilter(ColorMatrix(PisteMapStyle.baseColorMatrix())))
            // Plain snow while the pictures come in, without osmdroid's grid.
            overlayManager.tilesOverlay.loadingBackgroundColor = PisteMapStyle.SNOW.toInt()
            overlayManager.tilesOverlay.loadingLineColor = PisteMapStyle.SNOW.toInt()
            setMultiTouchControls(true)
            isTilesScaledToDpi = true
            zoomController.setVisibility(org.osmdroid.views.CustomZoomButtonsController.Visibility.NEVER)
            controller.setZoom(14.0)
            // A finger down since the last rest: the next one is the skier's doing, not the camera following something.
            var touched = false
            setOnTouchListener { _, e -> if (e.actionMasked == android.view.MotionEvent.ACTION_MOVE) { if (!touched) touchedNow.value(); touched = true }; false }
            // Report where the map came to rest, a second after the last scroll or zoom.
            val report = Runnable {
                val b = boundingBox
                val byHand = touched
                if (touched) { touched = false; movedByHand.value((b.latNorth - b.latSouth) * 111_320) }
                if (b.latNorth > b.latSouth) settled.value(BoundingBox(b.latSouth, b.lonWest, b.latNorth, b.lonEast), byHand)
            }
            addMapListener(object : org.osmdroid.events.MapListener {
                override fun onScroll(event: org.osmdroid.events.ScrollEvent?): Boolean { moved(); return false }
                override fun onZoom(event: org.osmdroid.events.ZoomEvent?): Boolean { zoomStep = (zoomLevelDouble * 4).roundToInt() / 4.0; moved(); return false }
                private fun moved() { control?.moves?.tryEmit(Unit); removeCallbacks(report); postDelayed(report, 1000) }
            })
        }
    }
    DisposableEffect(Unit) {
        mapView.onResume()
        control?.view = mapView
        onDispose { control?.view = null; mapView.onPause(); mapView.onDetach() }
    }
    // The piste network: one overlay per ski area, its lines built once off the main thread.
    val pisteKey = resort?.drawnKey
    val piste = remember(pisteKey) {
        resort?.let { r ->
            val t0 = System.nanoTime()
            PisteMapOverlay(r, context.resources.displayMetrics.density, { poi -> tap.value(poi) }, { w -> wayTap.value(w) }).also {
                it.layers = PisteLayersCache.cached(r, closed)
                if (it.layers != null) it.closed = closed
                PerfLog.pisteOverlays++
                android.util.Log.i("PistioPerf", "piste overlay #${PerfLog.pisteOverlays} created in ${(System.nanoTime() - t0) / 1e6} ms")
            }
        }
    }
    // What was drawn stays until the lines with the new closings are ready.
    LaunchedEffect(piste, closed) {
        val r = resort ?: return@LaunchedEffect
        val ready = PisteLayersCache.cached(r, closed)
        if (ready == null || piste?.layers !== ready) {
            piste?.layers = ready ?: kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { PisteLayersCache.build(r, closed) }
            piste?.closed = closed
            mapView.invalidate()
        }
    }
    @Suppress("NAME_SHADOWING") val items = remember(items, zoomStep) { together(items, zoomStep, context.resources.displayMetrics.density) }
    // Overlays of the last items, reused for items that haven't changed (a GPS fix only moves your dot).
    val made = remember { HashMap<MapItem, ArrayDeque<Overlay>>() }
    AndroidView(factory = { mapView }, modifier = modifier.clipToBounds()) { view ->
        val state = Triple(Triple(piste, fadedPistes, dayWays), items, focus)
        if (view.tag == state) return@AndroidView
        val previousFocus = (view.tag as? Triple<*, *, *>)?.third
        view.tag = state
        val t0 = System.nanoTime()
        piste?.faded = fadedPistes
        piste?.dayWays = dayWays
        piste?.areaNames = items.filterIsInstance<MapItem.Area>().map { it.at to it.name }
        val old = HashMap(made)
        made.clear()
        var created = 0
        val overlays = items.map { item ->
            val o = old[item]?.removeFirstOrNull() ?: run { created++; makeItem(view, item, { id -> friendTap.value(id) }, { id -> areaTap.value(id) }, { ids -> togetherTap.value(ids) }) }
            made.getOrPut(item) { ArrayDeque() }.addLast(o)
            o
        }
        view.overlays.clear()
        piste?.let { view.overlays += it }
        // Your track (the leading Paths items) over the slopes, then the run numbers and lift names over the track,
        // then friends, pins and the rest.
        val under = items.indexOfFirst { it !is MapItem.Paths }.let { if (it < 0) items.size else it }
        view.overlays.addAll(overlays.subList(0, under))
        piste?.let { view.overlays += it.labelsOverlay }
        view.overlays.addAll(overlays.subList(under, overlays.size))
        PerfLog.rebuilds++
        android.util.Log.i("PistioPerf", "update#${PerfLog.rebuilds}: ${items.size} items, $created new overlays, piste kept " +
            "(${PerfLog.pisteOverlays} built) in ${(System.nanoTime() - t0) / 1e6} ms")
        if (focus != null && focus != previousFocus) {
            view.post {
                if (focus.maxLatitude - focus.minLatitude < 1e-5) view.controller.animateTo(GeoPoint(focus.center.latitude, focus.center.longitude), 16.0, 600L)
                else view.zoomToBoundingBox(org.osmdroid.util.BoundingBox(focus.maxLatitude, focus.maxLongitude, focus.minLatitude, focus.minLongitude), true, 48)
            }
        }
        view.invalidate()
    }
}

private fun makeItem(view: MapView, item: MapItem, onFriendTap: (String) -> Unit = {}, onAreaTap: (String) -> Unit = {}, onTogetherTap: (List<String>) -> Unit = {}): Overlay =
    when (item) {
        is MapItem.Paths -> PathsOverlay(item.styles)
        is MapItem.Line -> Polyline(view).apply {
            setPoints(item.points.map { it.geo() })
            outlinePaint.color = item.color.toArgb()
            outlinePaint.strokeWidth = item.width
            outlinePaint.strokeCap = Paint.Cap.ROUND
            outlinePaint.strokeJoin = Paint.Join.ROUND
            // No empty osmdroid bubble on tap: let it through to the slope or lift underneath.
            infoWindow = null
            setOnClickListener { _, _, _ -> false }
        }
        is MapItem.Dot -> Polygon(view).apply {
            points = Polygon.pointsAsCircle(item.at.geo(), item.radius * 4)
            fillPaint.color = item.color.toArgb()
            outlinePaint.color = Color.White.toArgb()
            outlinePaint.strokeWidth = 4f
            title = item.title
        }
        is MapItem.Pin -> Marker(view).apply {
            position = item.at.geo()
            title = item.title
            val d = view.resources.displayMetrics.density
            icon = android.graphics.drawable.BitmapDrawable(view.resources, if (item.report) pin(d, "!", REPORT) else routePin(d, start = false))
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
        }
        is MapItem.Numbered -> Marker(view).apply {
            position = item.at.geo()
            title = item.title
            icon = android.graphics.drawable.BitmapDrawable(view.resources, numberPin(view.resources.displayMetrics.density, item.number))
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
        }
        is MapItem.Area -> Marker(view).apply {
            position = item.at.geo()
            title = item.name
            icon = android.graphics.drawable.BitmapDrawable(view.resources, areaPill(view.resources.displayMetrics.density, item.name))
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
            setOnMarkerClickListener { _, _ -> onAreaTap(item.id); true }
        }
        is MapItem.End -> Marker(view).apply {
            position = item.at.geo()
            title = item.title
            icon = android.graphics.drawable.BitmapDrawable(view.resources, routePin(view.resources.displayMetrics.density, item.start))
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
            setOnMarkerClickListener { _, _ -> true } // its name is on the panel, and the map mustn't move
        }
        is MapItem.Snap -> Marker(view).apply {
            position = item.at.geo()
            icon = android.graphics.drawable.BitmapDrawable(view.resources, snapDot(view.resources.displayMetrics.density))
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
            setOnMarkerClickListener { _, _ -> true }
        }
        is MapItem.Friend -> Marker(view).apply {
            position = item.at.geo()
            title = item.name
            icon = android.graphics.drawable.BitmapDrawable(view.resources, friendBubble(view.resources.displayMetrics.density, item))
            // Anchor at the tail's tip, which sits just above the name pill.
            setAnchor(Marker.ANCHOR_CENTER, FRIEND_TAIL_FRACTION)
            if (item.id.isNotEmpty()) setOnMarkerClickListener { _, _ -> onFriendTap(item.id); true }
        }
        is MapItem.Together -> Marker(view).apply {
            position = item.friends.first().at.geo()
            title = item.label
            icon = android.graphics.drawable.BitmapDrawable(view.resources,
                friendBubble(view.resources.displayMetrics.density, item.friends.first(), item.friends.drop(1).take(2), item.label))
            setAnchor(Marker.ANCHOR_CENTER, FRIEND_TAIL_FRACTION)
            setOnMarkerClickListener { _, _ -> onTogetherTap(item.friends.map { it.id }); true }
        }
    }

/** [items] with friends whose markers would cover each other at [zoom] as one [MapItem.Together], where the first of them was. */
private fun together(items: List<MapItem>, zoom: Double, density: Float): List<MapItem> {
    val friends = items.filterIsInstance<MapItem.Friend>().filter { it.id.isNotEmpty() }.associateBy { it.id }
    if (friends.size < 2) return items
    val sp = app.pistio.android.data.AppLanguage.speech
    // osmdroid's metres per pixel, for the tile size it draws on this screen.
    val scale = org.osmdroid.util.TileSystem.GroundResolution(friends.values.first().at.latitude, zoom) * density
    val bunches = app.pistio.core.social.FriendsTogether.of(friends.values.map {
        app.pistio.core.social.FriendsTogether.Someone(it.id, it.name, it.at, it.stale, it.minutesAgo, alone = it.highlight || it.concern)
    }, scale, sp).filter { it.size > 1 }
    if (bunches.isEmpty()) return items
    val taken = bunches.flatten().map { it.id }.toSet()
    val at = items.indexOfFirst { it is MapItem.Friend }
    return items.take(at) + bunches.map { b -> MapItem.Together(b.map { friends.getValue(it.id) }, app.pistio.core.social.FriendsTogether.label(b, sp)) } +
        items.drop(at).filterNot { it is MapItem.Friend && it.id in taken }
}

private const val FRIEND_TAIL_FRACTION = 50f / 74f

/** Blue numbered circle with a white ring and a small tail. */
private fun numberPin(d: Float, n: Int): android.graphics.Bitmap = pin(d, n.toString(), Brand.Blue)

/** The Report chip's colour. */
private val REPORT = Color(0xFFC2410C)

private fun pin(d: Float, text: String, fill: Color): android.graphics.Bitmap {
    val w = (36 * d).toInt(); val h = (44 * d).toInt()
    val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(bmp)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    val r = 16 * d; val cx = w / 2f; val cy = r + 2 * d
    p.color = android.graphics.Color.WHITE
    val tail = android.graphics.Path().apply { moveTo(cx - 6 * d, cy + r - 3 * d); lineTo(cx + 6 * d, cy + r - 3 * d); lineTo(cx, h.toFloat()); close() }
    p.setShadowLayer(3 * d, 0f, 1.5f * d, 0x55000000)
    c.drawPath(tail, p)
    c.drawCircle(cx, cy, r, p)
    p.clearShadowLayer()
    p.color = fill.toArgb()
    c.drawCircle(cx, cy, r - 3 * d, p)
    p.color = android.graphics.Color.WHITE
    p.textSize = 16 * d; p.isFakeBoldText = true; p.textAlign = Paint.Align.CENTER
    c.drawText(text, cx, cy - (p.descent() + p.ascent()) / 2, p)
    return bmp
}

/** The ends of a previewed route: teal with a dot where it starts, navy with a flag where it goes. The tail's tip is the spot. */
internal fun routePin(d: Float, start: Boolean): android.graphics.Bitmap {
    val w = (44 * d).toInt(); val h = (54 * d).toInt()
    val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(bmp)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    val r = 19 * d; val cx = w / 2f; val cy = r + 2 * d
    p.color = android.graphics.Color.WHITE
    val tail = android.graphics.Path().apply { moveTo(cx - 8 * d, cy + r - 4 * d); lineTo(cx + 8 * d, cy + r - 4 * d); lineTo(cx, h.toFloat()); close() }
    p.setShadowLayer(3 * d, 0f, 1.5f * d, 0x55000000)
    c.drawPath(tail, p)
    c.drawCircle(cx, cy, r, p)
    p.clearShadowLayer()
    p.color = (if (start) Brand.Teal else Brand.Navy).toArgb()
    c.drawCircle(cx, cy, r - 3 * d, p)
    p.color = (if (start) Brand.Navy else Color.White).toArgb()
    if (start) c.drawCircle(cx, cy, 6 * d, p)
    else {
        c.drawRect(cx - 5 * d, cy - 9 * d, cx - 3 * d, cy + 9 * d, p)
        c.drawPath(android.graphics.Path().apply { moveTo(cx - 3 * d, cy - 9 * d); lineTo(cx + 8 * d, cy - 4 * d); lineTo(cx - 3 * d, cy + d); close() }, p)
    }
    return bmp
}

private fun snapDot(d: Float): android.graphics.Bitmap {
    val s = (22 * d).toInt()
    val bmp = android.graphics.Bitmap.createBitmap(s, s, android.graphics.Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(bmp)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    p.color = Brand.Navy.toArgb(); c.drawCircle(s / 2f, s / 2f, 10 * d, p)
    p.color = android.graphics.Color.WHITE; c.drawCircle(s / 2f, s / 2f, 8 * d, p)
    p.color = Brand.Teal.toArgb(); c.drawCircle(s / 2f, s / 2f, 5.5f * d, p)
    return bmp
}

/** Navy pill with a white outline and the area's name (cut short past ~22 letters). */
private fun areaPill(d: Float, name: String): android.graphics.Bitmap {
    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 13 * d; isFakeBoldText = true; color = android.graphics.Color.WHITE }
    val text = if (name.length > 22) name.take(21).trimEnd() + "…" else name
    val w = (p.measureText("▲ $text") + 20 * d).toInt(); val h = (28 * d).toInt()
    val bmp = android.graphics.Bitmap.createBitmap(w + (4 * d).toInt(), h + (4 * d).toInt(), android.graphics.Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(bmp)
    val rect = android.graphics.RectF(2 * d, 2 * d, w + 2 * d, h + 2 * d)
    val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Brand.Navy.toArgb(); setShadowLayer(2 * d, 0f, d, 0x55000000) }
    c.drawRoundRect(rect, h / 2f, h / 2f, bg)
    val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.5f * d; color = android.graphics.Color.WHITE }
    c.drawRoundRect(rect, h / 2f, h / 2f, ring)
    c.drawText("▲ $text", rect.left + 10 * d, rect.centerY() - (p.descent() + p.ascent()) / 2, p)
    return bmp
}

private val friendPalette = intArrayOf(
    0xFFE84D3D.toInt(), 0xFF2980BA.toInt(), 0xFF8F45AD.toInt(), 0xFFD45400.toInt(),
    0xFF178C66.toInt(), 0xFFBF3878.toInt(), 0xFF3366D9.toInt(), 0xFF73731A.toInt(),
)

/** Same name → same colour as on iOS (djb2 hash). */
internal fun friendColor(name: String): Int {
    var h = 5381L
    for (c in name) h = (h * 33 + c.code) and 0xFFFFFFFFL
    return friendPalette[(h % friendPalette.size).toInt()]
}

/**
 * Draws the friend marker: 74 dp tall, avatar on top, tail tip at 50 dp, name pill below. [beside]: up to two more who
 * stand there too, half behind [f]; [shared]: the name pill's words for all of them.
 */
private fun friendBubble(density: Float, f: MapItem.Friend, beside: List<MapItem.Friend> = emptyList(), shared: String? = null): android.graphics.Bitmap {
    val clean = f.name.removeSuffix(" (demo)")
    val first = clean.split(" ").firstOrNull().orEmpty().ifEmpty { clean }
    val label = shared ?: if (f.stale) (if (f.minutesAgo < 60) "$first · " + texts.minAgo(maxOf(1, f.minutesAgo))
        else "$first · " + texts.hAgo(f.minutesAgo / 60)) else first
    val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 11f * density; typeface = android.graphics.Typeface.DEFAULT_BOLD; color = 0xFF0B1B3F.toInt() }
    val pillW = text.measureText(label) + 14f * density
    val w = maxOf((if (beside.isEmpty()) 56f else 112f) * density, pillW + 6f * density)
    val h = 74f * density
    val bmp = android.graphics.Bitmap.createBitmap(w.toInt(), h.toInt(), android.graphics.Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(bmp)
    val alpha = if (f.stale) 150 else 255
    val cx = w / 2; val cy = 24f * density; val r = 19f * density
    val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x55000000; maskFilter = android.graphics.BlurMaskFilter(3f * density, android.graphics.BlurMaskFilter.Blur.NORMAL) }
    beside.forEachIndexed { i, b ->
        val x = cx + (if (i == 0) -31f else 31f) * density; val small = 17f * density
        c.drawCircle(x, cy + 2f * density, small + 3f * density, shadow)
        face(c, density, b, x, cy, small)
    }
    c.drawCircle(cx, cy + 2f * density, r + 3f * density, shadow)
    // Tail
    val tail = android.graphics.Path().apply {
        moveTo(cx - 6f * density, cy + r); lineTo(cx + 6f * density, cy + r); lineTo(cx, 50f * density); close()
    }
    c.drawPath(tail, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; this.alpha = alpha })
    // Ring and avatar
    if (f.highlight) c.drawCircle(cx, cy, r + 6f * density, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Brand.Teal.toArgb() })
    face(c, density, f, cx, cy, r)
    // Status dot
    f.status?.let { s ->
        val sx = cx + r * 0.75f; val sy = cy - r * 0.75f
        val k = f.liftKind
        val outer = if (k != null) 9f else 7f
        c.drawCircle(sx, sy, outer * density, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; this.alpha = alpha })
        c.drawCircle(sx, sy, (outer - 2f) * density, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = s.toArgb(); this.alpha = alpha })
        // On a lift: the lift's own icon (gondola, chair…), white on the badge.
        if (k != null) {
            val size = 10f * density
            val save = c.save()
            c.translate(sx - size / 2, sy - size / 2); c.scale(size / 24f, size / 24f)
            c.drawPath(k.canvasPath(), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; this.alpha = alpha })
            c.restoreToCount(save)
        }
    }
    // Name pill
    val top = 54f * density; val bottom = h - 2f * density
    val rect = android.graphics.RectF(cx - pillW / 2, top, cx + pillW / 2, bottom)
    c.drawRoundRect(android.graphics.RectF(rect).apply { offset(0f, 1f * density) }, 10f * density, 10f * density, shadow)
    c.drawRoundRect(rect, 10f * density, 10f * density, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; this.alpha = alpha })
    text.alpha = alpha
    c.drawText(label, cx - text.measureText(label) / 2, (top + bottom) / 2 - (text.descent() + text.ascent()) / 2, text)
    return bmp
}

/** A white ring with someone's picture in it, or their initials on their colour. */
private fun face(c: android.graphics.Canvas, density: Float, f: MapItem.Friend, cx: Float, cy: Float, r: Float) {
    val clean = f.name.removeSuffix(" (demo)")
    val initials = clean.split(" ").filter { it.isNotEmpty() }.take(2).joinToString("") { it.first().uppercase() }.ifEmpty { "?" }
    val alpha = if (f.stale) 150 else 255
    c.drawCircle(cx, cy, r + 3f * density, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; this.alpha = alpha })
    c.drawCircle(cx, cy, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (f.concern) 0xFFC62828.toInt() else friendColor(clean); this.alpha = alpha })
    val photo = f.photo
    if (photo != null && !f.concern) {
        // Their picture, centre-cropped into the circle.
        val side = minOf(photo.width, photo.height)
        val src = android.graphics.Rect((photo.width - side) / 2, (photo.height - side) / 2, (photo.width + side) / 2, (photo.height + side) / 2)
        val save = c.save()
        c.clipPath(android.graphics.Path().apply { addCircle(cx, cy, r, android.graphics.Path.Direction.CW) })
        c.drawBitmap(photo, src, android.graphics.RectF(cx - r, cy - r, cx + r, cy + r), Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { this.alpha = alpha })
        c.restoreToCount(save)
    } else {
        val ini = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 15f * density; typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD); color = android.graphics.Color.WHITE; textAlign = Paint.Align.CENTER; this.alpha = alpha }
        c.drawText(initials, cx, cy - (ini.descent() + ini.ascent()) / 2, ini)
    }
}

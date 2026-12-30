package app.pistio.android.ui

import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Point
import android.graphics.RectF
import android.graphics.Typeface
import android.view.MotionEvent
import app.pistio.core.Coordinate
import app.pistio.core.map.LiftKind
import app.pistio.core.map.MapLabel
import app.pistio.core.map.MapWay
import app.pistio.core.map.MapSymbol
import app.pistio.core.map.PisteMapStyle
import app.pistio.core.map.PointOfInterest
import app.pistio.core.map.ResortMap
import app.pistio.core.map.ToiletLevel
import app.pistio.core.map.LayerLine
import app.pistio.core.map.PisteLayers
import app.pistio.core.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.Projection
import org.osmdroid.views.overlay.Overlay
import kotlin.math.floor
import kotlin.math.hypot

/**
 * Slopes, lifts and labels drawn in the printed piste-map style of [PisteMapStyle]: the same
 * colours, widths, label placement and decluttering as iOS and the preview renderer.
 *
 * Lines come from the pre-built [PisteLayers] ([layers], set once built off the main thread): ONE [Path]
 * per style (all slope edges, then one per slope colour, then lifts; what's closed today has its own, drawn dotted), simplified for the zoom and holding
 * only the lines near the view. The paths are in fixed Mercator units, so panning and zooming only move
 * the canvas; they're rebuilt when the view leaves the area they cover or the zoom changes level.
 * The overlay lives as long as the ski area: a GPS fix or a new marker never rebuilds it.
 */
class PisteMapOverlay(
    private val map: ResortMap,
    private val density: Float,
    private val onPoiTap: (PointOfInterest) -> Unit,
    private val onWayTap: (MapWay) -> Unit = {},
) : Overlay() {
    /** Your own track is on top: slopes and lifts step back (thinner, see-through). */
    var faded: Boolean = false

    /**
     * Run numbers, lift names, huts and WCs as an overlay of their own: [SkiMap] puts it above your track, so the
     * track never covers a piste number. This overlay then draws only the lines.
     */
    val labelsOverlay: Overlay = object : Overlay() {
        override fun draw(canvas: Canvas, mapView: MapView, shadow: Boolean) {
            if (!shadow) drawLabels(canvas, mapView)
        }
    }
    /** The area's pre-built lines; nothing but labels is drawn until they arrive. */
    var layers: PisteLayers? = null
        set(value) { if (field !== value) { field = value; built = null; local.clear() } }

    private val allLabels: List<MapLabel> = PisteMapStyle.labels(map)
    /** The slopes and lifts closed today: their numbers and names step back like their lines. */
    var closed: Set<String> = emptySet()
        set(value) { if (field != value) { field = value; relabel() } }
    private var labels: List<MapLabel> = allLabels
    /** A past day's runs and lifts (the Logbook): named from further out, see [PisteMapStyle.dayLabels]. */
    var dayWays: List<MapWay>? = null
        set(value) {
            if (field == value) return
            field = value
            relabel()
        }
    private fun relabel() {
        labels = PisteMapStyle.markClosed(dayWays?.let { PisteMapStyle.dayLabels(allLabels, it) } ?: allLabels, closed)
        cachedZoom = Double.NaN
    }
    /** Other ski areas named on the zoomed-out map, and where: a town gives way to them. */
    var areaNames: List<Pair<Coordinate, String>> = emptyList()
    private var cachedZoom = Double.NaN
    private var cachedVisible = emptyList<MapLabel>()
    private val pois = map.pointsOfInterest.associateBy { it.id }

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD }
    private val halo = Paint(text).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND; color = Color.WHITE }
    private val point = Point()
    private val path = Path()
    private val geo = GeoPoint(0.0, 0.0)
    private val matrix = android.graphics.Matrix()

    /** The paths for one level and area of the map, and (Android 10+) a GPU layer of them drawn at one zoom. */
    private class Built(val level: Int, val area: BoundingBox, val casing: Path, val closedCasing: Path, val fills: List<Pair<Int, Path>>, val closedFills: List<Pair<Int, Path>>,
                        val lifts: Path, val closedLifts: Path, val origin: GeoPoint) {
        var layer: Any? = null
    }
    private var built: Built? = null
        set(value) { (field?.layer as? PisteLayer)?.release(); field = value }
    private var lastScale = 0f
    private var scaleChangedAt = 0L
    /** Each line's points in local units, per level, converted once. */
    private val local = HashMap<Long, FloatArray>()
    private var ox = 0.0
    private var oy = 0.0
    private var origin: GeoPoint? = null

    private fun Long.c() = this.toInt()

    private fun visible(zoom: Double): List<MapLabel> {
        val z = floor(zoom * 4) / 4 // recompute only every quarter zoom level
        if (z != cachedZoom) { cachedZoom = z; cachedVisible = PisteMapStyle.visible(labels, z) }
        return cachedVisible
    }

    private fun project(p: Projection, lat: Double, lon: Double): Point {
        geo.setCoords(lat, lon)
        p.toPixels(geo, point)
        return point
    }

    private fun localOf(l: LayerLine, level: Int): FloatArray = local.getOrPut(l.index.toLong() * 8 + level) {
        val c = l.coordinates(level)
        FloatArray(c.size * 2).also { a ->
            c.forEachIndexed { i, p -> a[2 * i] = (MapGeometry.x(p.longitude) - ox).toFloat(); a[2 * i + 1] = (MapGeometry.y(p.latitude) - oy).toFloat() }
        }
    }

    private fun Path.addLine(a: FloatArray) {
        if (a.size < 4) return
        moveTo(a[0], a[1])
        var i = 2
        while (i < a.size) { lineTo(a[i], a[i + 1]); i += 2 }
    }

    private fun build(l: PisteLayers, level: Int, view: BoundingBox): Built {
        val t0 = System.nanoTime()
        if (origin == null) {
            val o = (l.pistes + l.lifts).firstOrNull()?.box?.center ?: Coordinate(view.center.latitude, view.center.longitude)
            origin = GeoPoint(o.latitude, o.longitude); ox = MapGeometry.x(o.longitude); oy = MapGeometry.y(o.latitude)
        }
        // Cover the view and a third of a view around it, so a pan doesn't rebuild at once.
        val dLat = (view.maxLatitude - view.minLatitude) * 0.3; val dLon = (view.maxLongitude - view.minLongitude) * 0.3
        val area = BoundingBox(view.minLatitude - dLat, view.minLongitude - dLon, view.maxLatitude + dLat, view.maxLongitude + dLon)
        fun near(b: BoundingBox) = b.maxLatitude >= area.minLatitude && b.minLatitude <= area.maxLatitude &&
            b.maxLongitude >= area.minLongitude && b.minLongitude <= area.maxLongitude
        val casing = Path()
        val closedCasing = Path()
        val fills = LinkedHashMap<Int, Path>()
        val closedFills = LinkedHashMap<Int, Path>()
        var lines = 0
        for (pl in l.pistes) {
            if (!near(pl.box)) continue
            val a = localOf(pl, level)
            (if (pl.closed) closedCasing else casing).addLine(a)
            (if (pl.closed) closedFills else fills).getOrPut(pl.color.c()) { Path() }.addLine(a)
            lines++
        }
        val lifts = Path()
        val closedLifts = Path()
        for (ll in l.lifts) if (near(ll.box)) { (if (ll.closed) closedLifts else lifts).addLine(localOf(ll, level)); lines++ }
        PerfLog.pathBuilds++
        android.util.Log.i("PistioPerf", "piste paths #${PerfLog.pathBuilds}: level $level, $lines/${l.lineCount} lines, ${fills.size} colours in ${(System.nanoTime() - t0) / 1e6} ms")
        return Built(level, area, casing, closedCasing, fills.toList(), closedFills.toList(), lifts, closedLifts, origin!!)
    }

    override fun draw(canvas: Canvas, mapView: MapView, shadow: Boolean) {
        if (shadow) return
        val t0 = System.nanoTime()
        try { drawAll(canvas, mapView) } finally {
            PerfLog.draws++; PerfLog.drawNs += System.nanoTime() - t0
            if (PerfLog.draws == 60) {
                android.util.Log.i("PistioPerf", "piste draw (UI thread) avg ${PerfLog.drawNs / PerfLog.draws / 1e6} ms over the last 60 frames")
                PerfLog.draws = 0; PerfLog.drawNs = 0
            }
        }
    }

    /** The slopes and lifts (the labels are [labelsOverlay]). */
    private fun drawAll(canvas: Canvas, mapView: MapView) {
        val zoom = mapView.zoomLevelDouble
        val p = mapView.projection
        val l = layers
        if (l != null) {
            val level = PisteLayers.level(zoom)
            val vb = p.boundingBox
            val view = BoundingBox(vb.latSouth, vb.lonWest, vb.latNorth, vb.lonEast)
            var b = built
            if (b == null || b.level != level || view.minLatitude < b.area.minLatitude || view.maxLatitude > b.area.maxLatitude ||
                view.minLongitude < b.area.minLongitude || view.maxLongitude > b.area.maxLongitude) {
                b = build(l, level, view); built = b
            }
            val sc = MapGeometry.scale(p)
            val now = android.os.SystemClock.uptimeMillis()
            if (sc != lastScale) { lastScale = sc; scaleChangedAt = now }
            val zooming = now - scaleChangedAt < 150
            val drawn = !zooming && android.os.Build.VERSION.SDK_INT >= 29 && canvas.isHardwareAccelerated && drawLayer(canvas, p, b, sc, zoom)
            if (!drawn) {
                // Pinching (or no GPU layer): the paths themselves, until the zoom settles.
                MapGeometry.toScreen(p, b.origin, point, matrix)
                drawLines(canvas, b, zoom, matrix)
                if (zooming) mapView.postInvalidateDelayed(160)
            }
        }
    }

    private fun drawLabels(canvas: Canvas, mapView: MapView) {
        val zoom = mapView.zoomLevelDouble
        val p = mapView.projection
        val d = density
        // Off-screen labels are skipped, with room for a long name whose middle is just outside.
        val margin = 160 * d
        for (l in visible(zoom)) {
            val pt = project(p, l.at.latitude, l.at.longitude)
            if (pt.x < -margin || pt.y < -margin || pt.x > mapView.width + margin || pt.y > mapView.height + margin) continue
            val x = pt.x.toFloat()
            val y = pt.y.toFloat() + PisteMapStyle.offsetY(l.symbol).toFloat() * d
            when (l.symbol) {
                MapSymbol.STATION -> {
                    fill.color = Color.WHITE; canvas.drawRect(x - 5 * d, y - 5 * d, x + 5 * d, y + 5 * d, fill)
                    fill.color = PisteMapStyle.LIFT.c(); canvas.drawRect(x - 3.5f * d, y - 3.5f * d, x + 3.5f * d, y + 3.5f * d, fill)
                }
                MapSymbol.PISTE_NUMBER -> {
                    fill.color = Color.WHITE; canvas.drawCircle(x, y, 11.5f * d, fill)
                    val color = PisteMapStyle.pisteColor(l.difficulty).c()
                    fill.color = if (l.closed) PisteMapStyle.closedColor(PisteMapStyle.pisteColor(l.difficulty)).c() else color
                    canvas.drawCircle(x, y, 10 * d, fill)
                    if (l.closed) { fill.color = Color.WHITE; canvas.drawCircle(x, y, 8.75f * d, fill) }
                    label(canvas, l.text, x, y, if (l.text.length > 2) 10f else 12f, if (l.closed) color else Color.WHITE, haloed = false)
                }
                MapSymbol.PISTE_NAME -> label(canvas, l.text, x, y, 11f, PisteMapStyle.pisteColor(l.difficulty).c(), italic = true)
                MapSymbol.LIFT -> {
                    canvas.save()
                    canvas.rotate(l.angle.toFloat(), x, y)
                    // The lift's icon ahead of its name, upright whatever the cable's angle.
                    text.typeface = Typeface.DEFAULT_BOLD; text.textSize = 11f * d
                    val tw = text.measureText(l.text)
                    val ink = (if (l.closed) PisteMapStyle.CLOSED_LIFT_TEXT else PisteMapStyle.LIFT).c()
                    val left = x - (LIFT_BADGE + LIFT_GAP) * d / 2 - tw / 2
                    liftBadge(canvas, LiftKind.of(l.liftType), left + LIFT_BADGE * d / 2, y - 8 * d, -l.angle.toFloat(), ink)
                    label(canvas, l.text, left + (LIFT_BADGE + LIFT_GAP) * d + tw / 2, y - 8 * d, 11f, ink)
                    canvas.restore()
                }
                MapSymbol.TOWN -> if (areaNames.none { (at, name) -> PisteMapStyle.underAreaName(l, at, name, zoom) })
                    label(canvas, l.text, x, y, PisteMapStyle.TOWN_SIZE.toFloat(), PisteMapStyle.AREA_TEXT.c())
                MapSymbol.AREA -> label(canvas, l.text, x, y, 19f, PisteMapStyle.AREA_TEXT.c(), serif = true)
                MapSymbol.RESTAURANT, MapSymbol.BAR -> {
                    badge(canvas, x, y, if (l.symbol == MapSymbol.BAR) PisteMapStyle.BAR.c() else PisteMapStyle.HUT.c())
                    if (l.symbol == MapSymbol.RESTAURANT) hut(canvas, x, y) else label(canvas, "B", x, y, 12f, Color.WHITE, haloed = false)
                    // No "WC" tag on huts and bars: too much on the map. Their sheet still says so, and they still answer "toilets".
                }
                MapSymbol.RENTAL -> { badge(canvas, x, y, PisteMapStyle.RENTAL.c()); skis(canvas, x, y) }
                MapSymbol.TOILETS -> wc(canvas, x, y, l.toilets ?: ToiletLevel.UNKNOWN, small = false)
            }
        }
    }

    /** The slopes and lifts of [b], mapped to the canvas by [m] (local units to pixels). */
    private fun drawLines(canvas: Canvas, b: Built, zoom: Double, m: Matrix) {
        val d = density
        val k = if (faded) 0.6f else 1f
        val pw = PisteMapStyle.pisteWidth(zoom).toFloat() * d * k
        val lw = PisteMapStyle.liftWidth(zoom).toFloat() * d * k
        val cw = PisteMapStyle.casingWidth(zoom).toFloat() * d * k
        val fade = { c: Int -> if (faded) (c and 0x00FFFFFF) or (((c ushr 24) * 0.4f).toInt() shl 24) else c }
        line.alpha = 255
        line.strokeCap = Paint.Cap.ROUND
        // Closed today: quiet dots, under everything that's open. All the edges first, so none cuts another line's dots.
        val sw = PisteMapStyle.closedWidth(zoom).toFloat() * d * k
        val dw = PisteMapStyle.closedLiftWidth(zoom).toFloat() * d * k
        val ew = PisteMapStyle.CLOSED_EDGE_WIDTH.toFloat() * d * k
        line.color = fade(PisteMapStyle.CLOSED_EDGE.c())
        for ((edge, w) in listOf(b.closedCasing to sw, b.closedLifts to dw)) {
            if (edge.isEmpty) continue
            line.strokeWidth = w + 2 * ew; edge.transform(m, path); canvas.drawPath(path, line)
        }
        line.pathEffect = dots(sw); line.strokeWidth = sw
        for ((color, fp) in b.closedFills) { line.color = fade(PisteMapStyle.closedColor(color.toLong()).c()); fp.transform(m, path); canvas.drawPath(path, line) }
        if (!b.closedLifts.isEmpty) {
            line.pathEffect = dots(dw); line.strokeWidth = dw; line.color = fade(PisteMapStyle.closedColor(PisteMapStyle.LIFT).c())
            b.closedLifts.transform(m, path); canvas.drawPath(path, line)
        }
        line.pathEffect = null
        line.strokeWidth = pw + 2 * cw; line.color = fade(PisteMapStyle.CASING.c())
        b.casing.transform(m, path); canvas.drawPath(path, line)
        line.strokeWidth = pw
        for ((color, fp) in b.fills) { line.color = fade(color); fp.transform(m, path); canvas.drawPath(path, line) }
        b.lifts.transform(m, path)
        line.strokeWidth = lw + 2 * cw; line.color = fade(PisteMapStyle.CASING.c())
        canvas.drawPath(path, line)
        line.strokeCap = Paint.Cap.BUTT
        line.strokeWidth = lw; line.color = fade(PisteMapStyle.LIFT.c())
        canvas.drawPath(path, line)
        line.strokeCap = Paint.Cap.ROUND
    }

    /** Round dots for a line [width] pixels wide ([PisteMapStyle.closedDots]). */
    private fun dots(width: Float) = DashPathEffect(PisteMapStyle.closedDots(width.toDouble() / density).map { it.toFloat() * density }.toFloatArray(), 0f)

    /**
     * Draws [b] from a GPU layer: rasterised once at this zoom, then only moved while panning (one textured
     * quad a frame instead of re-stroking every slope). Re-recorded when the zoom, area or fading changes, and when
     * Android has emptied it: it may do that after any frame that doesn't draw the layer (a pinch, a tiny camera
     * move), and an emptied one draws nothing at all.
     */
    @androidx.annotation.RequiresApi(29)
    private fun drawLayer(canvas: Canvas, p: Projection, b: Built, s: Float, zoom: Double): Boolean {
        var rec = b.layer as? PisteLayer
        if (rec == null || !rec.node.hasDisplayList() || rec.faded != faded || kotlin.math.abs(s / rec.scale - 1f) > 0.001f) {
            rec?.release()
            val t0 = System.nanoTime()
            val left = ((MapGeometry.x(b.area.minLongitude) - ox) * s).toFloat()
            val top = ((MapGeometry.y(b.area.maxLatitude) - oy) * s).toFloat()
            val w = ((MapGeometry.x(b.area.maxLongitude) - ox) * s - left).toInt() + 1
            val h = ((MapGeometry.y(b.area.minLatitude) - oy) * s - top).toInt() + 1
            if (w <= 0 || h <= 0 || w > 4096 || h > 4096) { b.layer = null; return false }
            val node = android.graphics.RenderNode("pistes")
            node.setPosition(0, 0, w, h)
            node.setUseCompositingLayer(true, null)
            val c = node.beginRecording(w, h)
            matrix.setScale(s, s)
            matrix.postTranslate(-left, -top)
            drawLines(c, b, zoom, matrix)
            node.endRecording()
            rec = PisteLayer(node, s, left, top, faded)
            b.layer = rec
            PerfLog.layers++
            android.util.Log.i("PistioPerf", "piste layer #${PerfLog.layers}: ${w}x$h px recorded in ${(System.nanoTime() - t0) / 1e6} ms")
        }
        p.toPixels(b.origin, point)
        canvas.save()
        canvas.translate(point.x.toFloat(), point.y.toFloat())
        val k = s / rec.scale
        canvas.scale(k, k)
        canvas.translate(rec.left, rec.top)
        canvas.drawRenderNode(rec.node)
        canvas.restore()
        return true
    }

    @androidx.annotation.RequiresApi(29)
    private class PisteLayer(val node: android.graphics.RenderNode, val scale: Float, val left: Float, val top: Float, val faded: Boolean) {
        fun release() = node.discardDisplayList()
    }

    override fun onDetach(mapView: MapView?) {
        built = null
        super.onDetach(mapView)
    }

    private fun label(canvas: Canvas, s: String, x: Float, y: Float, sizeSp: Float, color: Int,
                      haloed: Boolean = true, italic: Boolean = false, serif: Boolean = false) {
        val face = Typeface.create(if (serif) Typeface.SERIF else Typeface.DEFAULT,
            if (italic) Typeface.BOLD_ITALIC else Typeface.BOLD)
        text.typeface = face; text.textSize = sizeSp * density; text.color = color
        val baseline = y - (text.descent() + text.ascent()) / 2
        if (haloed) {
            halo.typeface = face; halo.textSize = text.textSize; halo.strokeWidth = 3 * density
            canvas.drawText(s, x, baseline, halo)
        }
        canvas.drawText(s, x, baseline, text)
    }

    /** A lift's icon on the map: white glyph on a near-black tile with a white rim, like the station blocks. */
    private fun liftBadge(canvas: Canvas, kind: LiftKind, cx: Float, cy: Float, upright: Float, tile: Int) {
        val d = density
        val h = LIFT_BADGE * d / 2
        canvas.save()
        canvas.rotate(upright, cx, cy)
        fill.color = Color.WHITE; canvas.drawRoundRect(RectF(cx - h - 1.5f * d, cy - h - 1.5f * d, cx + h + 1.5f * d, cy + h + 1.5f * d), 4.5f * d, 4.5f * d, fill)
        fill.color = tile; canvas.drawRoundRect(RectF(cx - h, cy - h, cx + h, cy + h), 3.5f * d, 3.5f * d, fill)
        val g = LIFT_BADGE * 0.78f * d
        matrix.setScale(g / 24f, g / 24f); matrix.postTranslate(cx - g / 2, cy - g / 2)
        kind.canvasPath().transform(matrix, path)
        fill.color = Color.WHITE; canvas.drawPath(path, fill)
        canvas.restore()
    }

    private fun badge(canvas: Canvas, x: Float, y: Float, color: Int) {
        val d = density
        fill.color = Color.WHITE; canvas.drawRoundRect(RectF(x - 11.5f * d, y - 11.5f * d, x + 11.5f * d, y + 11.5f * d), 4.5f * d, 4.5f * d, fill)
        fill.color = color; canvas.drawRoundRect(RectF(x - 10 * d, y - 10 * d, x + 10 * d, y + 10 * d), 3.5f * d, 3.5f * d, fill)
    }

    /** A pair of skis: a ski rental. */
    private fun skis(canvas: Canvas, x: Float, y: Float) {
        val g = 14f * density
        matrix.setScale(g / 24f, g / 24f); matrix.postTranslate(x - g / 2, y - g / 2)
        skisPath.transform(matrix, path)
        fill.color = Color.WHITE; canvas.drawPath(path, fill)
    }

    /** A little hut, as printed maps draw mountain restaurants. */
    private fun hut(canvas: Canvas, x: Float, y: Float) {
        val d = density
        fill.color = Color.WHITE
        path.reset(); path.moveTo(x - 6 * d, y - 0.5f * d); path.lineTo(x, y - 6.5f * d); path.lineTo(x + 6 * d, y - 0.5f * d); path.close()
        canvas.drawPath(path, fill)
        canvas.drawRect(x - 4 * d, y - 1 * d, x + 4 * d, y + 6 * d, fill)
    }

    /** "WC" tag, green when the toilets are at slope level (no stairs in ski boots). */
    private fun wc(canvas: Canvas, x: Float, y: Float, level: ToiletLevel, small: Boolean) {
        val d = density
        val w = (if (small) 18f else 22f) * d
        val h = (if (small) 12f else 15f) * d
        fill.color = Color.WHITE; canvas.drawRoundRect(RectF(x - w / 2 - d, y - h / 2 - d, x + w / 2 + d, y + h / 2 + d), 3 * d, 3 * d, fill)
        fill.color = (if (level == ToiletLevel.SLOPE_LEVEL) PisteMapStyle.WC_SLOPE_LEVEL else PisteMapStyle.WC).c()
        canvas.drawRoundRect(RectF(x - w / 2, y - h / 2, x + w / 2, y + h / 2), 2.5f * d, 2.5f * d, fill)
        label(canvas, "WC", x, y, if (small) 8f else 10f, Color.WHITE, haloed = false)
    }

    override fun onSingleTapConfirmed(e: MotionEvent, mapView: MapView): Boolean {
        val p = mapView.projection
        val hit = visible(mapView.zoomLevelDouble)
            .filter { it.poiId != null }
            .map { l -> l to project(p, l.at.latitude, l.at.longitude).let { hypot(it.x - e.x.toDouble(), it.y - e.y.toDouble()) } }
            .filter { it.second < 24 * density }
            .minByOrNull { it.second }?.first
        hit?.poiId?.let { pois[it] }?.let { onPoiTap(it); return true }
        // Otherwise the slope or lift under the finger (a finger is ~20 dp wide).
        val at = p.fromPixels(e.x.toInt(), e.y.toInt())
        val metresPerPixel = 1.0 / p.metersToPixels(1f)
        val way = map.nearestWay(Coordinate(at.latitude, at.longitude), 20 * density * metresPerPixel) ?: return false
        onWayTap(way)
        return true
    }
}

/** The lift icon tile beside a lift's name on the map, and the gap to the name (dp; the shared declutter counts them). */
private const val LIFT_BADGE = 15f
private const val LIFT_GAP = 3f

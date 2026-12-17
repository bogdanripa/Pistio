package app.pistio.android.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Point
import android.graphics.RectF
import android.graphics.Typeface
import android.view.MotionEvent
import app.pistio.core.Coordinate
import app.pistio.core.map.MapLabel
import app.pistio.core.map.MapWay
import app.pistio.core.map.MapSymbol
import app.pistio.core.map.PisteMapStyle
import app.pistio.core.map.PointOfInterest
import app.pistio.core.map.ResortMap
import app.pistio.core.map.ToiletLevel
import app.pistio.core.map.WayType
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.Projection
import org.osmdroid.views.overlay.Overlay
import kotlin.math.floor
import kotlin.math.hypot

/**
 * Slopes, lifts and labels drawn in the printed piste-map style of [PisteMapStyle]: the same
 * colours, widths, label placement and decluttering as iOS and the preview renderer.
 */
class PisteMapOverlay(
    private val map: ResortMap,
    private val density: Float,
    private val onPoiTap: (PointOfInterest) -> Unit,
    private val onWayTap: (MapWay) -> Unit = {},
    /** Your own track is on top: slopes and lifts step back (thinner, see-through). */
    private val faded: Boolean = false,
) : Overlay() {
    private val labels = PisteMapStyle.labels(map)
    private var cachedZoom = Double.NaN
    private var cachedVisible = emptyList<MapLabel>()
    private val pistes = map.ways.values.filter { it.type == WayType.PISTE && it.geometry.size >= 2 }
        .sortedBy { PisteMapStyle.drawOrder(it.difficulty) }
    private val lifts = map.ways.values.filter { it.isLift && it.geometry.size >= 2 }
    private val pois = map.pointsOfInterest.associateBy { it.id }

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD }
    private val halo = Paint(text).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND; color = Color.WHITE }
    private val point = Point()
    private val path = Path()

    private fun Long.c() = this.toInt()

    private fun visible(zoom: Double): List<MapLabel> {
        val z = floor(zoom * 4) / 4 // recompute only every quarter zoom level
        if (z != cachedZoom) { cachedZoom = z; cachedVisible = PisteMapStyle.visible(labels, z) }
        return cachedVisible
    }

    private fun project(p: Projection, lat: Double, lon: Double): Point {
        p.toPixels(GeoPoint(lat, lon), point)
        return point
    }

    private fun drawWays(canvas: Canvas, p: Projection, ways: List<app.pistio.core.map.MapWay>, width: Float, color: (app.pistio.core.map.MapWay) -> Int) {
        for (w in ways) {
            path.reset()
            w.geometry.forEachIndexed { i, c ->
                val pt = project(p, c.latitude, c.longitude)
                if (i == 0) path.moveTo(pt.x.toFloat(), pt.y.toFloat()) else path.lineTo(pt.x.toFloat(), pt.y.toFloat())
            }
            line.strokeWidth = width
            line.color = color(w)
            canvas.drawPath(path, line)
        }
    }

    override fun draw(canvas: Canvas, mapView: MapView, shadow: Boolean) {
        if (shadow) return
        val zoom = mapView.zoomLevelDouble
        val p = mapView.projection
        val d = density
        val k = if (faded) 0.6f else 1f
        val pw = PisteMapStyle.pisteWidth(zoom).toFloat() * d * k
        val lw = PisteMapStyle.liftWidth(zoom).toFloat() * d * k
        val cw = PisteMapStyle.casingWidth(zoom).toFloat() * d * k
        line.alpha = 255
        val fade = { c: Int -> if (faded) (c and 0x00FFFFFF) or (0x66 shl 24) else c }

        drawWays(canvas, p, pistes, pw + 2 * cw) { fade(PisteMapStyle.CASING.c()) }
        drawWays(canvas, p, pistes, pw) { fade(PisteMapStyle.pisteColor(it.difficulty).c()) }
        drawWays(canvas, p, lifts, lw + 2 * cw) { fade(PisteMapStyle.CASING.c()) }
        line.strokeCap = Paint.Cap.BUTT
        drawWays(canvas, p, lifts, lw) { fade(PisteMapStyle.LIFT.c()) }
        line.strokeCap = Paint.Cap.ROUND

        for (l in visible(zoom)) {
            val pt = project(p, l.at.latitude, l.at.longitude)
            val x = pt.x.toFloat()
            val y = pt.y.toFloat() + PisteMapStyle.offsetY(l.symbol).toFloat() * d
            when (l.symbol) {
                MapSymbol.STATION -> {
                    fill.color = Color.WHITE; canvas.drawRect(x - 5 * d, y - 5 * d, x + 5 * d, y + 5 * d, fill)
                    fill.color = PisteMapStyle.LIFT.c(); canvas.drawRect(x - 3.5f * d, y - 3.5f * d, x + 3.5f * d, y + 3.5f * d, fill)
                }
                MapSymbol.PISTE_NUMBER -> {
                    fill.color = Color.WHITE; canvas.drawCircle(x, y, 11.5f * d, fill)
                    fill.color = PisteMapStyle.pisteColor(l.difficulty).c(); canvas.drawCircle(x, y, 10 * d, fill)
                    label(canvas, l.text, x, y, if (l.text.length > 2) 10f else 12f, Color.WHITE, haloed = false)
                }
                MapSymbol.PISTE_NAME -> label(canvas, l.text, x, y, 11f, PisteMapStyle.pisteColor(l.difficulty).c(), italic = true)
                MapSymbol.LIFT -> {
                    canvas.save()
                    canvas.rotate(l.angle.toFloat(), x, y)
                    label(canvas, l.text, x, y - 8 * d, 11f, PisteMapStyle.LIFT.c())
                    canvas.restore()
                }
                MapSymbol.AREA -> label(canvas, l.text, x, y, 19f, PisteMapStyle.AREA_TEXT.c(), serif = true)
                MapSymbol.RESTAURANT, MapSymbol.BAR -> {
                    badge(canvas, x, y, if (l.symbol == MapSymbol.BAR) PisteMapStyle.BAR.c() else PisteMapStyle.HUT.c())
                    if (l.symbol == MapSymbol.RESTAURANT) hut(canvas, x, y) else label(canvas, "B", x, y, 12f, Color.WHITE, haloed = false)
                    // No "WC" tag on huts and bars: too much on the map. Their sheet still says so, and they still answer "toilets".
                }
                MapSymbol.TOILETS -> wc(canvas, x, y, l.toilets ?: ToiletLevel.UNKNOWN, small = false)
            }
        }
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

    private fun badge(canvas: Canvas, x: Float, y: Float, color: Int) {
        val d = density
        fill.color = Color.WHITE; canvas.drawRoundRect(RectF(x - 11.5f * d, y - 11.5f * d, x + 11.5f * d, y + 11.5f * d), 4.5f * d, 4.5f * d, fill)
        fill.color = color; canvas.drawRoundRect(RectF(x - 10 * d, y - 10 * d, x + 10 * d, y + 10 * d), 3.5f * d, 3.5f * d, fill)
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

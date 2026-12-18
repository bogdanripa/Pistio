package app.pistio.android.ui

import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Point
import app.pistio.core.Coordinate
import app.pistio.core.map.PisteLayers
import app.pistio.core.map.ResortMap
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.Projection
import org.osmdroid.views.overlay.Overlay
import kotlin.math.ln
import kotlin.math.sin

/**
 * Map lines drawn the cheap way: projected once to Web Mercator around a fixed origin and kept as
 * [Path]s, so a frame only moves and scales the canvas (no per-point projection, no per-line draw call).
 */
internal object MapGeometry {
    /** Local units: Web Mercator pixels at zoom 20 with 256-px tiles. */
    const val REF = 268_435_456.0

    fun x(lon: Double): Double = (lon + 180.0) / 360.0 * REF
    fun y(lat: Double): Double {
        val s = sin(Math.toRadians(lat.coerceIn(-85.05112878, 85.05112878)))
        return (0.5 - ln((1 + s) / (1 - s)) / (4 * Math.PI)) * REF
    }

    /** Screen pixels per local unit at the projection's zoom. */
    fun scale(p: Projection): Float = (p.worldMapSize / REF).toFloat()

    /** Appends [line] to [path], relative to the origin ([ox], [oy] in local units). */
    fun add(path: Path, line: List<Coordinate>, ox: Double, oy: Double) {
        if (line.size < 2) return
        line.forEachIndexed { i, c ->
            val x = (x(c.longitude) - ox).toFloat(); val y = (y(c.latitude) - oy).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
    }

    /**
     * Sets [m] to map local units to screen pixels for [p] and returns the scale (screen px per unit). Paths are
     * transformed into pixels rather than drawn on a scaled canvas: Skia mis-strokes wide lines under tiny scales.
     */
    fun toScreen(p: Projection, origin: GeoPoint, tmp: Point, m: Matrix): Float {
        p.toPixels(origin, tmp)
        val s = scale(p)
        m.setScale(s, s)
        m.postTranslate(tmp.x.toFloat(), tmp.y.toFloat())
        return s
    }
}

/** One style of [PathsOverlay]: every line in it becomes one [Path], drawn with one call. */
class PathStyle(
    val lines: List<List<Coordinate>>,
    /** ARGB. */
    val color: Int,
    /** Screen pixels. */
    val width: Float,
    val dash: FloatArray? = null,
    val round: Boolean = true,
)

/**
 * Several styles of lines (a white edge, then one colour per speed band, then lifts...) as one osmdroid overlay:
 * one [Path] per style, built once. A live track or a day's runs is a handful of draw calls, whatever its length.
 */
class PathsOverlay(private val styles: List<PathStyle>) : Overlay() {
    private val first = styles.firstNotNullOfOrNull { s -> s.lines.firstOrNull { it.isNotEmpty() }?.first() }
    private val origin = first?.let { GeoPoint(it.latitude, it.longitude) }
    private val paths: List<Path>
    private val screen = styles.map { Path() }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }
    private val dashes = styles.map { st -> st.dash?.let { DashPathEffect(it, 0f) } }
    private val tmp = Point()
    private val m = Matrix()

    init {
        val ox = first?.let { MapGeometry.x(it.longitude) } ?: 0.0
        val oy = first?.let { MapGeometry.y(it.latitude) } ?: 0.0
        paths = styles.map { s -> Path().apply { s.lines.forEach { MapGeometry.add(this, it, ox, oy) } } }
    }

    override fun draw(canvas: Canvas, mapView: MapView, shadow: Boolean) {
        if (shadow || origin == null) return
        MapGeometry.toScreen(mapView.projection, origin, tmp, m)
        styles.forEachIndexed { i, st ->
            if (st.lines.isEmpty()) return@forEachIndexed
            paths[i].transform(m, screen[i])
            paint.color = st.color
            paint.strokeWidth = st.width
            paint.strokeCap = if (st.round) Paint.Cap.ROUND else Paint.Cap.BUTT
            paint.pathEffect = dashes[i]
            canvas.drawPath(screen[i], paint)
        }
    }
}

/**
 * [PisteLayers] per ski area, built once off the main thread and shared by every map (Ski tab, Logbook):
 * the last two areas are kept.
 */
object PisteLayersCache {
    private val cache = LinkedHashMap<Pair<String, Int>, PisteLayers>()

    fun cached(map: ResortMap): PisteLayers? = synchronized(cache) { cache[map.id to map.ways.size] }

    /** Builds (on the calling thread, so call it off the main thread) or returns the cached layers. */
    fun build(map: ResortMap): PisteLayers {
        cached(map)?.let { return it }
        val t0 = System.nanoTime()
        val l = PisteLayers.build(map)
        android.util.Log.i("PistioPerf", "PisteLayers.build ${map.id}: ${map.ways.size} ways -> ${l.lineCount} lines in " +
            "${(System.nanoTime() - t0) / 1_000_000} ms; points per level ${(0 until PisteLayers.LEVEL_MAX_ZOOM.size).map { l.pointCount(it) }}")
        synchronized(cache) {
            cache[map.id to map.ways.size] = l
            while (cache.size > 2) cache.remove(cache.keys.first())
        }
        return l
    }
}

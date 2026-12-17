package app.pistio.android.ui

import android.graphics.DashPathEffect
import android.graphics.Paint
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import app.pistio.core.BoundingBox
import app.pistio.core.Coordinate
import app.pistio.core.map.ResortMap
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.views.overlay.Polygon
import org.osmdroid.views.overlay.Overlay

/** Something to draw on top of the resort: a route, a track, a person, a report. */
sealed interface MapItem {
    data class Line(val points: List<Coordinate>, val color: Color, val width: Float = 8f) : MapItem
    data class Dot(val at: Coordinate, val color: Color, val title: String, val radius: Double = 6.0) : MapItem
    data class Pin(val at: Coordinate, val title: String) : MapItem
}

private fun Coordinate.geo() = GeoPoint(latitude, longitude)

/**
 * OpenStreetMap-based map (osmdroid) showing slopes coloured by difficulty, lifts dashed, and
 * extra items. [focus] re-centres the camera whenever it changes.
 */
@Composable
fun SkiMap(
    resort: ResortMap?,
    items: List<MapItem>,
    focus: BoundingBox?,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val mapView = remember {
        MapView(context).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            zoomController.setVisibility(org.osmdroid.views.CustomZoomButtonsController.Visibility.NEVER)
            controller.setZoom(14.0)
        }
    }
    DisposableEffect(Unit) {
        mapView.onResume()
        onDispose { mapView.onPause(); mapView.onDetach() }
    }
    AndroidView(factory = { mapView }, modifier = modifier) { view ->
        val state = Triple(resort?.id to resort?.ways?.size, items, focus)
        if (view.tag == state) return@AndroidView
        val previousFocus = (view.tag as? Triple<*, *, *>)?.third
        view.tag = state
        view.overlays.clear()
        resort?.let { addResort(view, it) }
        items.forEach { addItem(view, it) }
        if (focus != null && focus != previousFocus) {
            view.post {
                if (focus.maxLatitude - focus.minLatitude < 1e-5) view.controller.animateTo(GeoPoint(focus.center.latitude, focus.center.longitude), 16.0, 600L)
                else view.zoomToBoundingBox(org.osmdroid.util.BoundingBox(focus.maxLatitude, focus.maxLongitude, focus.minLatitude, focus.minLongitude), true, 48)
            }
        }
        view.invalidate()
    }
}

private fun addResort(view: MapView, resort: ResortMap) {
    for (way in resort.catalog) {
        view.overlays += Polyline(view).apply {
            setPoints(way.geometry.map { it.geo() })
            outlinePaint.color = way.color.copy(alpha = if (way.isLift) 0.9f else 0.8f).toArgb()
            outlinePaint.strokeWidth = if (way.isLift) 4f else 7f
            outlinePaint.strokeCap = Paint.Cap.ROUND
            if (way.isLift) outlinePaint.pathEffect = DashPathEffect(floatArrayOf(14f, 10f), 0f)
            title = way.displayName
        }
    }
}

private fun addItem(view: MapView, item: MapItem) {
    val overlay: Overlay = when (item) {
        is MapItem.Line -> Polyline(view).apply {
            setPoints(item.points.map { it.geo() })
            outlinePaint.color = item.color.toArgb()
            outlinePaint.strokeWidth = item.width
            outlinePaint.strokeCap = Paint.Cap.ROUND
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
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
        }
    }
    view.overlays += overlay
}

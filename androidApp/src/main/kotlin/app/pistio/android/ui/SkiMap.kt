package app.pistio.android.ui

import androidx.compose.ui.draw.clipToBounds
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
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

/** Something to draw on top of the resort: a route, a track, a person, a report. */
sealed interface MapItem {
    data class Line(val points: List<Coordinate>, val color: Color, val width: Float = 8f) : MapItem
    data class Dot(val at: Coordinate, val color: Color, val title: String, val radius: Double = 6.0) : MapItem
    data class Pin(val at: Coordinate, val title: String) : MapItem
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
) {
    val context = LocalContext.current
    val tap = rememberUpdatedState(onPoiTap)
    val wayTap = rememberUpdatedState(onWayTap)
    val mapView = remember {
        MapView(context).apply {
            // Relief and contours, desaturated and washed towards white like a printed map.
            // OpenTopoMap's tile servers are for light use: production should serve its own tiles.
            setTileSource(TileSourceFactory.OpenTopo)
            overlayManager.tilesOverlay.setColorFilter(ColorMatrixColorFilter(ColorMatrix(PisteMapStyle.baseColorMatrix())))
            overlayManager.tilesOverlay.loadingBackgroundColor = PisteMapStyle.SNOW.toInt()
            setMultiTouchControls(true)
            isTilesScaledToDpi = true
            zoomController.setVisibility(org.osmdroid.views.CustomZoomButtonsController.Visibility.NEVER)
            controller.setZoom(14.0)
        }
    }
    DisposableEffect(Unit) {
        mapView.onResume()
        onDispose { mapView.onPause(); mapView.onDetach() }
    }
    AndroidView(factory = { mapView }, modifier = modifier.clipToBounds()) { view ->
        val state = Triple(resort?.id to resort?.ways?.size, items, focus)
        if (view.tag == state) return@AndroidView
        val previousFocus = (view.tag as? Triple<*, *, *>)?.third
        view.tag = state
        view.overlays.clear()
        resort?.let { view.overlays += PisteMapOverlay(it, view.resources.displayMetrics.density, { poi -> tap.value(poi) }, { w -> wayTap.value(w) }) }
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

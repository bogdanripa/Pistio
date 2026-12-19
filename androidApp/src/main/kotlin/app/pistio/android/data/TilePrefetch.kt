package app.pistio.android.data

import android.content.Context
import app.pistio.android.Diag
import org.osmdroid.tileprovider.cachemanager.CacheManager
import org.osmdroid.tileprovider.modules.SqlTileWriter
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox

/**
 * Saves a ski area's relief map (OpenTopoMap tiles, zoom 12–16, a few hundred tiles for a 7 × 7 km area) on the
 * phone, so the map under the slopes still shows with no signal. Battery and data first: only on Wi-Fi (unmetered),
 * only once per area and tile version, one area at a time, and never while offline. Deeper zooms are drawn from the
 * zoom-16 tiles when offline. The slopes, lifts and routing never need tiles: they come from the area's saved data.
 */
class TilePrefetch(private val context: Context) {
    private val prefs = context.getSharedPreferences("tiles", Context.MODE_PRIVATE)
    @Volatile private var running: String? = null

    /** Saved for this area already. */
    fun saved(id: String): Boolean = prefs.getInt(id, 0) >= VERSION

    fun maybeSave(id: String, b: app.pistio.core.BoundingBox) {
        if (saved(id) || running != null || !Connectivity.isOnline || !Connectivity.unmetered) return
        val box = BoundingBox(b.maxLatitude, b.maxLongitude, b.minLatitude, b.minLongitude)
        val t0 = System.currentTimeMillis()
        val cm = runCatching { CacheManager(TileSourceFactory.OpenTopo, SqlTileWriter(), MIN_ZOOM, MAX_ZOOM) }.getOrElse {
            Diag.error("tiles", "prefetch_unavailable", it, mapOf("id" to id)); return
        }
        val total = cm.possibleTilesInArea(box, MIN_ZOOM, MAX_ZOOM)
        if (total > MAX_TILES) { Diag.log("tiles", "prefetch_too_big", mapOf("id" to id, "tiles" to total), "warn"); return }
        running = id
        Diag.log("tiles", "prefetch_start", mapOf("id" to id, "tiles" to total))
        runCatching {
            cm.downloadAreaAsyncNoUI(context, box, MIN_ZOOM, MAX_ZOOM, object : CacheManager.CacheManagerCallback {
                override fun onTaskComplete() {
                    running = null
                    prefs.edit().putInt(id, VERSION).apply()
                    Diag.log("tiles", "prefetch_done", mapOf("id" to id, "tiles" to total, "ms" to System.currentTimeMillis() - t0))
                }
                override fun onTaskFailed(errors: Int) {
                    running = null
                    // Most tiles are saved anyway; the next Wi-Fi session tries the rest (cached tiles aren't fetched again).
                    Diag.log("tiles", "prefetch_failed", mapOf("id" to id, "errors" to errors), "warn")
                }
                override fun updateProgress(progress: Int, currentZoomLevel: Int, zoomMin: Int, zoomMax: Int) {}
                override fun downloadStarted() {}
                override fun setPossibleTilesInArea(total: Int) {}
            })
        }.onFailure { running = null; Diag.error("tiles", "prefetch_failed", it, mapOf("id" to id)) }
    }

    companion object {
        const val MIN_ZOOM = 12
        const val MAX_ZOOM = 16
        /** Bump to save every area again (a new tile source or zoom range). */
        const val VERSION = 1
        /** A linked area as big as Dolomiti Superski would be thousands: those are left to the normal cache. */
        const val MAX_TILES = 2500
    }
}

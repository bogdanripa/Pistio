package app.pistio.core.map

import app.pistio.core.BoundingBox
import app.pistio.core.Coordinate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Looking around the map: zoom out and the ski areas show up as names; zoom into one and its slopes
 * and lifts load. Areas come from OpenStreetMap (`landuse=winter_sports` with a name), fetched in
 * 1° × 1° tiles that the apps keep, so each part of the world is asked for once.
 */
object AreaBrowser {
    /** Zoomed in this far (latitude span on screen, degrees ≈ zoom 12) the area under the middle loads. */
    const val LOAD_SPAN = 0.15
    /** Zoomed out further than this, no names: too many areas, too much to fetch. */
    const val NAMES_MAX_SPAN = 3.0
    /** The server keeps areas up to this size; bigger polygons are whole regions, not one ski area. */
    private const val MAX_LAT = 0.4
    private const val MAX_LON = 0.5

    fun shouldLoad(view: BoundingBox) = view.maxLatitude - view.minLatitude <= LOAD_SPAN
    fun showsNames(view: BoundingBox) = view.maxLatitude - view.minLatitude <= NAMES_MAX_SPAN

    /** The 1° tiles ("46_10") a view touches, south-west corner first. */
    fun tiles(view: BoundingBox): List<String> {
        val out = ArrayList<String>()
        for (lat in floor(view.minLatitude).toInt()..floor(view.maxLatitude).toInt())
            for (lon in floor(view.minLongitude).toInt()..floor(view.maxLongitude).toInt()) out += "${lat}_$lon"
        return out
    }

    /** Overpass: the named ski areas in one tile, with their bounds. */
    fun tileQuery(tile: String): String {
        val (lat, lon) = tile.split("_").map { it.toInt() }
        return """
            [out:json][timeout:25];
            (way["landuse"="winter_sports"]["name"]($lat,$lon,${lat + 1},${lon + 1});relation["landuse"="winter_sports"]["name"]($lat,$lon,${lat + 1},${lon + 1}););
            out tags bb qt;
        """.trimIndent()
    }

    /**
     * Ski areas from [tileQuery]'s answer, as areas the apps can open: sledging hills (under 700 m
     * across) and whole regions are left out; several polygons of one area (one per sector is common)
     * are merged when they're close. Ids match [ResortFinder.parse], so a map downloaded either way is reused.
     */
    fun parse(json: String?): List<ResortInfo> {
        val elements = json?.let { runCatching { Json.parseToJsonElement(it).jsonObject["elements"]!!.jsonArray }.getOrNull() } ?: return emptyList()
        val found = mutableListOf<Pair<String, BoundingBox>>()
        for (e in elements) {
            val o = e.jsonObject
            val name = (o["tags"] as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull ?: continue
            val b = o["bounds"] as? JsonObject ?: continue
            fun d(k: String) = b[k]?.jsonPrimitive?.doubleOrNull
            val box = BoundingBox(d("minlat") ?: continue, d("minlon") ?: continue, d("maxlat") ?: continue, d("maxlon") ?: continue)
            if (Coordinate(box.minLatitude, box.minLongitude).distanceTo(Coordinate(box.maxLatitude, box.maxLongitude)) < 700) continue
            // Same name within 10 km: one area.
            val i = found.indexOfFirst { it.first == name && it.second.center.distanceTo(box.center) < 10_000 }
            if (i >= 0) found[i] = name to found[i].second.union(box) else found += name to box
        }
        return found.mapNotNull { (name, b) ->
            val box = b.expanded(max(1_000.0, ResortFinder.MARGIN))
            if (box.maxLatitude - box.minLatitude > MAX_LAT || box.maxLongitude - box.minLongitude > MAX_LON) return@mapNotNull null
            ResortInfo(id(name, box), name, box)
        }
    }

    /**
     * The area to open for a camera centred on [c]: one Pistio already knows (presets, downloaded)
     * before what OpenStreetMap lists; of several, the one whose middle is closest.
     */
    fun areaAt(c: Coordinate, known: List<ResortInfo>, listed: List<ResortInfo>): ResortInfo? =
        known.filter { it.box.contains(c) }.minByOrNull { it.box.center.distanceTo(c) }
            ?: listed.filter { it.box.contains(c) }.minByOrNull { it.box.center.distanceTo(c) }

    /**
     * Names to show zoomed out: every known area, and each listed one that isn't part of a known
     * area already (Pinzolo is inside the Campiglio preset); not the one that's open.
     */
    fun names(view: BoundingBox, known: List<ResortInfo>, listed: List<ResortInfo>, openId: String?): List<ResortInfo> {
        val inView = { a: ResortInfo -> view.contains(a.box.center) && a.id != openId }
        val k = known.filter { !it.id.startsWith("area-") }
        val all = (k + listed.filter { l -> k.none { it.box.contains(l.box.center) } }).distinctBy { it.id }.filter(inView)
        // No pile of names: known areas first, then the biggest; one name per patch of screen.
        val dLat = (view.maxLatitude - view.minLatitude) / 9
        val dLon = (view.maxLongitude - view.minLongitude) / 3
        val kept = ArrayList<ResortInfo>()
        for (a in all.sortedWith(compareBy<ResortInfo>({ it !in k }, { -it.box.areaDegrees }))) {
            val c = a.box.center
            if (kept.none { kotlin.math.abs(it.box.center.latitude - c.latitude) < dLat && kotlin.math.abs(it.box.center.longitude - c.longitude) < dLon }) kept += a
        }
        return all.filter { it in kept }
    }

    private val BoundingBox.areaDegrees: Double get() = (maxLatitude - minLatitude) * (maxLongitude - minLongitude)

    internal fun id(name: String, box: BoundingBox) =
        "osm-" + slug(name) + "-" + (box.center.latitude * 100).roundToInt() + "-" + (box.center.longitude * 100).roundToInt()

    private fun slug(s: String) = s.lowercase().map { if (it.isLetterOrDigit()) it else '-' }.joinToString("").trim('-').take(40)

    private fun BoundingBox.union(o: BoundingBox) = BoundingBox(minOf(minLatitude, o.minLatitude), minOf(minLongitude, o.minLongitude),
        maxOf(maxLatitude, o.maxLatitude), maxOf(maxLongitude, o.maxLongitude))
}
